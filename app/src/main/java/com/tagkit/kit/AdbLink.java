package com.tagkit.kit;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;

import androidx.annotation.Nullable;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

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

    private static final AdbLink INSTANCE = new AdbLink();

    static AdbLink get() {
        return INSTANCE;
    }

    private final Handler mMain = new Handler(Looper.getMainLooper());
    private final ExecutorService mWorker = Executors.newSingleThreadExecutor(r -> new Thread(r, "adb-link"));

    private Phase mPhase = Phase.UNKNOWN;
    private boolean mChecking;
    private String mProblem;
    private long mVersion;
    private Runnable mObserver;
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
        if (pairing() || mChecking || !Adb.installed()) return;
        Context app = context.getApplicationContext();
        mChecking = true;
        // A connection that was there a moment ago is shown as there until it is known
        // to be gone; the agent service checks every half minute.
        if (mPhase != Phase.CONNECTED) set(Phase.CHECKING, null);
        mWorker.execute(() -> {
            String problem = connect(app, FIND_CONNECTION_MS);
            mMain.post(() -> {
                mChecking = false;
                if (pairing() || mPhase == Phase.OFF) return;
                Phase phase = problem == null ? Phase.CONNECTED : Phase.DISCONNECTED;
                if (phase != mPhase || phase == Phase.DISCONNECTED) set(phase, problem);
            });
        });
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
        if (AdbOutput.hasDevice(Adb.devices(context))) return null;
        int port = findPort(context, AdbDiscovery.CONNECTION, findMs);
        if (port < 0) return "";
        String connected = Adb.connect(context, port);
        if (AdbOutput.connected(connected) && AdbOutput.hasDevice(Adb.devices(context))) return null;
        return AdbOutput.lastLine(connected);
    }

    /**
     * Waits for a service of this phone to be announced. Blocks; not for the main thread.
     *
     * @return its port, or -1 if none was announced in time
     */
    private int findPort(Context context, String type, long timeoutMs) {
        AtomicInteger port = new AtomicInteger(-1);
        CountDownLatch found = new CountDownLatch(1);
        AdbDiscovery[] discovery = new AdbDiscovery[1];
        mMain.post(() -> {
            discovery[0] = new AdbDiscovery(context, type, new AdbDiscovery.Listener() {
                @Override
                public void found(int p) {
                    port.set(p);
                    found.countDown();
                }

                @Override public void lost() {}
            });
            discovery[0].start();
        });
        try {
            found.await(timeoutMs, TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        mMain.post(() -> {
            if (discovery[0] != null) discovery[0].stop();
        });
        return port.get();
    }

}
