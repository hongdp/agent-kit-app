package com.tagkit.kit;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;

import androidx.annotation.Nullable;

import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

/**
 * The adb connection from this phone to itself, which is how the agents operate it:
 * whether it is there, getting it back when the port has changed, and pairing the first
 * time.
 *
 * Pairing is done once: Settings shows six digits in a dialog, and adb has to be given
 * them and the dialog's port while the dialog is open. After that, connecting needs only
 * the connection port, which changes with every restart of wireless debugging. Both
 * ports are found with {@link AdbDiscovery}.
 *
 * There is one instance. Its state changes on the main thread; adb itself runs on a
 * worker thread.
 */
final class AdbLink {

    enum Phase {
        /** Nobody has looked yet. */
        UNKNOWN,
        /** The user has switched it off: no connection is kept, and none is made. */
        OFF,
        CHECKING,
        CONNECTED,
        /** Not connected, and connecting did not work: not paired, or wireless debugging is off. */
        DISCONNECTED,
        /** Pairing: waiting for the pairing dialog to be opened in Settings. */
        SEARCHING,
        /** Pairing: the dialog is open; its six digits are needed. */
        CODE_WANTED,
        PAIRING,
        CONNECTING
    }

    private static final String PREFERENCES = "tagkit_adb";
    private static final String PREFERENCE_ENABLED = "enabled";

    private static final long FIND_CONNECTION_MS = 10_000;
    /** After pairing, Android takes a moment to announce the connection service. */
    private static final long FIND_CONNECTION_AFTER_PAIRING_MS = 20_000;
    /** Wait briefly after a Wi-Fi switch for Android to restart wireless debugging. */
    private static final long NETWORK_SETTLE_MS = 1_500;
    /** Follow-up check if the new wireless debugging port was not announced yet right after a Wi-Fi switch. */
    private static final long NETWORK_RETRY_MS = 5_000;

    private static final AdbLink INSTANCE = new AdbLink();

    static AdbLink get() {
        return INSTANCE;
    }

    private final Handler mMain = new Handler(Looper.getMainLooper());
    private final ExecutorService mWorker = Executors.newSingleThreadExecutor(r -> new Thread(r, "adb-link"));

    private Phase mPhase = Phase.UNKNOWN;
    private boolean mChecking;
    private boolean mRecheckPending;
    private boolean mRetryOnDisconnect;
    private String mProblem;
    private long mVersion;
    private Runnable mObserver;
    @Nullable private Runnable mPendingNetworkCheck;
    private AdbDiscovery mPairingDiscovery;
    private int mPairingPort;

    private AdbLink() {}

    /** Whether the user wants adb connected to the phone. It is, until they switch it off. */
    static boolean enabled(Context context) {
        return context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE).getBoolean(PREFERENCE_ENABLED, true);
    }

    /**
     * Switches the connection on or off. Off drops it and ends the adb server; nothing
     * here connects again until it is switched on. Wireless debugging itself, which is a
     * setting of the phone, is not touched.
     */
    void setEnabled(Context context, boolean on) {
        Context app = context.getApplicationContext();
        app.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE).edit().putBoolean(PREFERENCE_ENABLED, on).apply();
        if (on) {
            if (mPhase == Phase.OFF) set(Phase.UNKNOWN, null);
            check(app);
        } else {
            cancelScheduledNetworkCheck();
            mRecheckPending = false;
            mRetryOnDisconnect = false;
            stopDiscovery();
            set(Phase.OFF, null);
            if (Adb.installed()) mWorker.execute(() -> Adb.shutDown(app));
        }
    }

    Phase phase() {
        return mPhase;
    }

    /** What adb said when the last attempt failed, or null. */
    @Nullable
    String problem() {
        return mProblem;
    }

    /** Changes whenever the phase or the problem does. */
    long version() {
        return mVersion;
    }

    boolean pairing() {
        return mPhase == Phase.SEARCHING || mPhase == Phase.CODE_WANTED || mPhase == Phase.PAIRING || mPhase == Phase.CONNECTING;
    }

    /** Called on the main thread after every change. One observer: the pairing service. */
    void setObserver(@Nullable Runnable observer) {
        mObserver = observer;
    }

    private void set(Phase phase, @Nullable String problem) {
        mPhase = phase;
        mProblem = problem;
        mVersion++;
        if (mObserver != null) mObserver.run();
    }

    /**
     * Finds out whether the connection is there and, if it is not, tries to get it back
     * with the port wireless debugging uses now. Does nothing while a pairing is going on.
     */
    void check(Context context) {
        if (!enabled(context)) {
            if (mPhase != Phase.OFF) set(Phase.OFF, null);
            return;
        }
        if (pairing() || !Adb.installed()) return;
        if (mChecking) {
            mRecheckPending = true;
            return;
        }
        Context app = context.getApplicationContext();
        mChecking = true;
        // A connection that was there a moment ago is shown as there until it is known
        // to be gone; the agent service checks every half minute and on Wi-Fi changes.
        if (mPhase != Phase.CONNECTED) set(Phase.CHECKING, null);
        mWorker.execute(() -> {
            String problem = connect(app, FIND_CONNECTION_MS);
            mMain.post(() -> {
                mChecking = false;
                if (pairing() || mPhase == Phase.OFF) return;
                Phase phase = problem == null ? Phase.CONNECTED : Phase.DISCONNECTED;
                if (phase != mPhase || phase == Phase.DISCONNECTED) set(phase, problem);
                if (mRecheckPending) {
                    mRecheckPending = false;
                    check(app);
                } else if (phase == Phase.CONNECTED) {
                    mRetryOnDisconnect = false;
                } else if (mRetryOnDisconnect) {
                    mRetryOnDisconnect = false;
                    scheduleNetworkCheck(app, NETWORK_RETRY_MS);
                }
            });
        });
    }

    /**
     * Called when the phone switches Wi-Fi or gets a new Wi-Fi address: wireless debugging
     * picks a new TLS port, so reconnect right away instead of waiting for the periodic tick.
     */
    void onNetworkChanged(Context context) {
        if (!enabled(context) || pairing() || !Adb.installed()) return;
        Context app = context.getApplicationContext();
        mRetryOnDisconnect = true;
        scheduleNetworkCheck(app, NETWORK_SETTLE_MS);
    }

    private void scheduleNetworkCheck(Context app, long delayMs) {
        cancelScheduledNetworkCheck();
        mPendingNetworkCheck = () -> {
            mPendingNetworkCheck = null;
            check(app);
        };
        mMain.postDelayed(mPendingNetworkCheck, delayMs);
    }

    private void cancelScheduledNetworkCheck() {
        if (mPendingNetworkCheck != null) {
            mMain.removeCallbacks(mPendingNetworkCheck);
            mPendingNetworkCheck = null;
        }
    }

    /** Starts waiting for the pairing dialog. The digits come through {@link #submitCode}. */
    void startPairing(Context context) {
        if (pairing()) return;
        Context app = context.getApplicationContext();
        set(Phase.SEARCHING, null);
        mPairingDiscovery = new AdbDiscovery(app, AdbDiscovery.PAIRING, new AdbDiscovery.Listener() {
            @Override
            public void found(int port) {
                mPairingPort = port;
                if (mPhase == Phase.SEARCHING) set(Phase.CODE_WANTED, null);
            }

            @Override
            public void lost() {
                // The dialog was closed; its digits are no good any more.
                if (mPhase == Phase.CODE_WANTED) set(Phase.SEARCHING, mProblem);
            }
        });
        mPairingDiscovery.start();
    }

    /** Pairs with the digits of the dialog that is open, then connects. */
    void submitCode(Context context, String code) {
        if (mPhase != Phase.CODE_WANTED) return;
        Context app = context.getApplicationContext();
        int port = mPairingPort;
        String digits = code.replaceAll("\\D", "");
        set(Phase.PAIRING, null);
        mWorker.execute(() -> {
            String paired = Adb.pair(app, port, digits);
            if (!AdbOutput.paired(paired)) {
                String problem = AdbOutput.lastLine(paired);
                // The dialog stays open after a wrong code, so the user can try again.
                mMain.post(() -> {
                    if (mPhase == Phase.PAIRING) set(Phase.CODE_WANTED, problem);
                });
                return;
            }
            mMain.post(() -> {
                if (mPhase == Phase.PAIRING) set(Phase.CONNECTING, null);
            });
            String problem = connect(app, FIND_CONNECTION_AFTER_PAIRING_MS);
            mMain.post(() -> {
                if (mPhase != Phase.CONNECTING) return;
                stopDiscovery();
                set(problem == null ? Phase.CONNECTED : Phase.DISCONNECTED, problem);
            });
        });
    }

    /** Gives up on a pairing that has not got as far as pairing. */
    void stopPairing() {
        if (mPhase != Phase.SEARCHING && mPhase != Phase.CODE_WANTED) return;
        stopDiscovery();
        set(Phase.DISCONNECTED, null);
    }

    private void stopDiscovery() {
        if (mPairingDiscovery != null) mPairingDiscovery.stop();
        mPairingDiscovery = null;
    }

    /**
     * Makes sure adb is connected to this phone. Blocks; not for the main thread.
     *
     * @return null if it is connected, else why it is not
     */
    @Nullable
    private String connect(Context context, long findMs) {
        String devices = Adb.devices(context);
        disconnectStale(context, devices);
        if (AdbOutput.hasDevice(devices)) return null;
        return connectViaDiscovery(context, findMs);
    }

    private static void disconnectStale(Context context, String devicesOutput) {
        for (String serial : AdbOutput.staleSerials(devicesOutput)) {
            Adb.disconnect(context, serial);
        }
    }

    /**
     * Listens for this phone's wireless debugging connection service and tries every
     * announced port until one connects or the timeout expires. Keeping discovery open
     * across a failed attempt lets us skip a stale cached port right after a Wi-Fi switch.
     */
    @Nullable
    private String connectViaDiscovery(Context context, long timeoutMs) {
        BlockingQueue<Integer> ports = new LinkedBlockingQueue<>();
        AdbDiscovery[] discovery = new AdbDiscovery[1];
        mMain.post(() -> {
            discovery[0] = new AdbDiscovery(context, AdbDiscovery.CONNECTION, new AdbDiscovery.Listener() {
                @Override
                public void found(int port) {
                    ports.offer(port);
                }

                @Override public void lost() {}
            });
            discovery[0].start();
        });

        Set<Integer> tried = new HashSet<>();
        String lastProblem = "";
        long deadline = System.currentTimeMillis() + timeoutMs;
        try {
            while (true) {
                long remaining = deadline - System.currentTimeMillis();
                if (remaining <= 0) break;
                Integer port;
                try {
                    port = ports.poll(remaining, TimeUnit.MILLISECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    break;
                }
                if (port == null) break;
                if (!tried.add(port)) continue;

                String connected = Adb.connect(context, port);
                String devices = Adb.devices(context);
                disconnectStale(context, devices);
                if (AdbOutput.connected(connected) && AdbOutput.hasDevice(devices)) {
                    return null;
                }
                Adb.disconnect(context, "127.0.0.1:" + port);
                lastProblem = AdbOutput.lastLine(connected);
            }
        } finally {
            mMain.post(() -> {
                if (discovery[0] != null) discovery[0].stop();
            });
        }
        return lastProblem;
    }

}
