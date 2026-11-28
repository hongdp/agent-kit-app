package com.tagkit.kit;

import android.content.Context;
import android.net.nsd.NsdManager;
import android.net.nsd.NsdServiceInfo;
import android.os.Handler;
import android.os.Looper;

import com.tagkit.shared.logger.Logger;

import java.net.InetAddress;
import java.net.NetworkInterface;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Enumeration;
import java.util.List;

/**
 * Finds the port of this phone's wireless debugging, so that nobody has to read it off
 * Settings and type it.
 *
 * Android announces two services on the local network: the pairing service while the
 * pairing dialog is open, and the connection service while wireless debugging is on.
 * Both get a new port every time. Other devices on the same Wi-Fi announce theirs as
 * well, so a service only counts if its address is one of this phone's.
 */
final class AdbDiscovery {

    /** Announced while "Pair device with pairing code" is open in Settings. */
    static final String PAIRING = "_adb-tls-pairing._tcp";
    /** Announced while wireless debugging is on. */
    static final String CONNECTION = "_adb-tls-connect._tcp";

    interface Listener {
        /** The service is there, on this port. Called again if the port changes. */
        void found(int port);

        /** The service is gone. */
        void lost();
    }

    private static final String LOG_TAG = "AdbDiscovery";

    private final NsdManager mNsd;
    private final String mType;
    private final Listener mListener;
    private final Handler mMain = new Handler(Looper.getMainLooper());
    /** Android resolves one service at a time; the others wait here. */
    private final ArrayDeque<NsdServiceInfo> mToResolve = new ArrayDeque<>();
    private boolean mResolving;
    private boolean mStarted;
    private String mFoundName;

    private final NsdManager.DiscoveryListener mDiscovery = new NsdManager.DiscoveryListener() {
        @Override public void onDiscoveryStarted(String type) {}
        @Override public void onDiscoveryStopped(String type) {}

        @Override
        public void onStartDiscoveryFailed(String type, int error) {
            Logger.logError(LOG_TAG, "Discovery of " + type + " could not start: " + error);
        }

        @Override public void onStopDiscoveryFailed(String type, int error) {}

        @Override
        public void onServiceFound(NsdServiceInfo service) {
            mMain.post(() -> {
                mToResolve.add(service);
                resolveNext();
            });
        }

        @Override
        public void onServiceLost(NsdServiceInfo service) {
            mMain.post(() -> {
                if (service.getServiceName().equals(mFoundName)) {
                    mFoundName = null;
                    if (mStarted) mListener.lost();
                }
            });
        }
    };

    /** The listener is called on the main thread. */
    AdbDiscovery(Context context, String type, Listener listener) {
        mNsd = (NsdManager) context.getApplicationContext().getSystemService(Context.NSD_SERVICE);
        mType = type;
        mListener = listener;
    }

    void start() {
        if (mStarted) return;
        mStarted = true;
        mNsd.discoverServices(mType, NsdManager.PROTOCOL_DNS_SD, mDiscovery);
    }

    void stop() {
        if (!mStarted) return;
        mStarted = false;
        mToResolve.clear();
        try {
            mNsd.stopServiceDiscovery(mDiscovery);
        } catch (IllegalArgumentException e) {
            // it never started
        }
    }

    private void resolveNext() {
        if (mResolving || !mStarted) return;
        NsdServiceInfo next = mToResolve.poll();
        if (next == null) return;
        mResolving = true;
        mNsd.resolveService(next, new NsdManager.ResolveListener() {
            @Override
            public void onResolveFailed(NsdServiceInfo service, int error) {
                mMain.post(() -> {
                    mResolving = false;
                    resolveNext();
                });
            }

            @Override
            public void onServiceResolved(NsdServiceInfo service) {
                mMain.post(() -> {
                    mResolving = false;
                    if (mStarted && isOwn(service.getHost(), ownAddresses())) {
                        mFoundName = service.getServiceName();
                        mListener.found(service.getPort());
                    }
                    resolveNext();
                });
            }
        });
    }

    /** Whether a service at this address is this phone's own. */
    static boolean isOwn(InetAddress address, List<InetAddress> ownAddresses) {
        return address != null && (address.isLoopbackAddress() || ownAddresses.contains(address));
    }

    private static List<InetAddress> ownAddresses() {
        List<InetAddress> addresses = new ArrayList<>();
        try {
            Enumeration<NetworkInterface> interfaces = NetworkInterface.getNetworkInterfaces();
            if (interfaces == null) return addresses;
            for (NetworkInterface network : Collections.list(interfaces)) {
                addresses.addAll(Collections.list(network.getInetAddresses()));
            }
        } catch (Exception e) {
            Logger.logError(LOG_TAG, "Cannot list this phone's addresses: " + e);
        }
        return addresses;
    }

}
