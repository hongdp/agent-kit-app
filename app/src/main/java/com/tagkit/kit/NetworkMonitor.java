package com.tagkit.kit;

import android.content.Context;
import android.net.ConnectivityManager;
import android.net.LinkAddress;
import android.net.LinkProperties;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.NetworkRequest;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.tagkit.shared.logger.Logger;

import java.net.InetAddress;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Watches the phone's active network so that {@link AgentService} can reconnect adb and
 * recover stalled remote-control sessions right after a Wi-Fi switch instead of waiting
 * for a slow poll or staying stuck.
 *
 * Callbacks are delivered on the main thread.
 */
final class NetworkMonitor {

    interface Listener {
        /**
         * The active network switched or its addresses changed (for example, switching
         * from one Wi-Fi to another, or between Wi-Fi and cellular).
         */
        void onNetworkChanged(boolean wifi, boolean validated);

        /** The active network became validated (reachable internet) after being unvalidated or absent. */
        void onNetworkValidated(boolean wifi);
    }

    /** Snapshot of the active network used to ignore noisy capability updates (such as signal strength). */
    static final class Signature {
        final String networkId;
        final boolean wifi;
        final List<String> addresses;

        Signature(String networkId, boolean wifi, List<String> addresses) {
            this.networkId = networkId;
            this.wifi = wifi;
            List<String> sorted = new ArrayList<>(addresses);
            Collections.sort(sorted);
            this.addresses = Collections.unmodifiableList(sorted);
        }

        boolean sameRoute(@Nullable Signature other) {
            if (other == null) return false;
            return networkId.equals(other.networkId)
                && wifi == other.wifi
                && addresses.equals(other.addresses);
        }
    }

    private static final String LOG_TAG = "NetworkMonitor";

    private final ConnectivityManager mConnectivity;
    private final Listener mListener;
    private final Handler mMain = new Handler(Looper.getMainLooper());

    private boolean mStarted;
    @Nullable private Network mCurrentNetwork;
    @Nullable private Signature mLastSignature;
    private boolean mLastValidated;

    private final ConnectivityManager.NetworkCallback mCallback = new ConnectivityManager.NetworkCallback() {
        @Override
        public void onAvailable(@NonNull Network network) {
            mMain.post(() -> handleUpdate(network, null, null));
        }

        @Override
        public void onCapabilitiesChanged(@NonNull Network network, @NonNull NetworkCapabilities capabilities) {
            mMain.post(() -> handleUpdate(network, capabilities, null));
        }

        @Override
        public void onLinkPropertiesChanged(@NonNull Network network, @NonNull LinkProperties linkProperties) {
            mMain.post(() -> handleUpdate(network, null, linkProperties));
        }

        @Override
        public void onLost(@NonNull Network network) {
            mMain.post(() -> {
                if (!mStarted) return;
                if (network.equals(mCurrentNetwork)) {
                    mCurrentNetwork = null;
                    mLastValidated = false;
                }
            });
        }
    };

    NetworkMonitor(Context context, Listener listener) {
        mConnectivity = (ConnectivityManager) context.getApplicationContext().getSystemService(Context.CONNECTIVITY_SERVICE);
        mListener = listener;
    }

    void start() {
        if (mStarted || mConnectivity == null) return;
        mStarted = true;
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                mConnectivity.registerDefaultNetworkCallback(mCallback);
            } else {
                NetworkRequest request = new NetworkRequest.Builder()
                    .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                    .build();
                mConnectivity.registerNetworkCallback(request, mCallback);
            }
        } catch (Exception e) {
            mStarted = false;
            Logger.logError(LOG_TAG, "Cannot watch network changes: " + e.getMessage());
        }
    }

    void stop() {
        if (!mStarted || mConnectivity == null) return;
        mStarted = false;
        mCurrentNetwork = null;
        mLastSignature = null;
        mLastValidated = false;
        try {
            mConnectivity.unregisterNetworkCallback(mCallback);
        } catch (Exception e) {
            // already unregistered
        }
    }

    /** Whether the phone currently has an internet-capable network that Android has validated. */
    boolean hasValidatedNetwork() {
        if (mConnectivity == null) return true;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            Network active = mConnectivity.getActiveNetwork();
            if (active == null) return false;
            NetworkCapabilities caps = mConnectivity.getNetworkCapabilities(active);
            return isValidated(caps);
        }
        return mLastValidated;
    }

    private void handleUpdate(Network network, @Nullable NetworkCapabilities caps, @Nullable LinkProperties props) {
        if (!mStarted || mConnectivity == null) return;
        if (caps == null) {
            try {
                caps = mConnectivity.getNetworkCapabilities(network);
            } catch (Exception e) {
                return;
            }
        }
        if (props == null) {
            try {
                props = mConnectivity.getLinkProperties(network);
            } catch (Exception e) {
                return;
            }
        }
        boolean wifi = caps != null && caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI);
        boolean validated = isValidated(caps);
        Signature signature = signatureFor(network.toString(), wifi, extractAddresses(props));

        boolean firstObservation = mLastSignature == null;
        boolean routeChanged = !firstObservation && !signature.sameRoute(mLastSignature);
        boolean becameValidated = validated && !mLastValidated;

        mCurrentNetwork = network;
        mLastSignature = signature;
        mLastValidated = validated;

        if (routeChanged) {
            mListener.onNetworkChanged(wifi, validated);
        } else if (becameValidated && !firstObservation) {
            mListener.onNetworkValidated(wifi);
        }
    }

    private static boolean isValidated(@Nullable NetworkCapabilities caps) {
        if (caps == null || !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)) return false;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED);
        }
        return true;
    }

    private static List<String> extractAddresses(@Nullable LinkProperties props) {
        List<String> result = new ArrayList<>();
        if (props == null) return result;
        for (LinkAddress linkAddress : props.getLinkAddresses()) {
            InetAddress addr = linkAddress.getAddress();
            if (addr != null && !addr.isLinkLocalAddress() && !addr.isLoopbackAddress()) {
                result.add(addr.getHostAddress());
            }
        }
        return result;
    }

    /** Pure helper for building a route signature, exposed for unit tests. */
    static Signature signatureFor(String networkId, boolean wifi, List<String> addresses) {
        return new Signature(networkId, wifi, addresses);
    }

}
