package com.tagkit.kit;

import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.content.SharedPreferences;
import android.net.wifi.WifiManager;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import android.system.ErrnoException;
import android.system.Os;
import android.system.OsConstants;

import androidx.annotation.Nullable;
import androidx.core.app.NotificationCompat;
import androidx.core.content.ContextCompat;

import com.tagkit.R;
import com.tagkit.app.KitBridge;
import com.tagkit.app.TermuxService;
import com.tagkit.shared.logger.Logger;
import com.tagkit.shared.notification.NotificationUtils;
import com.tagkit.shared.termux.TermuxConstants;
import com.tagkit.shared.termux.shell.command.runner.terminal.TermuxSession;
import com.tagkit.terminal.TerminalSession;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Set;

/**
 * Keeps the agents reachable from the user's other devices: runs "claude remote-control",
 * "agy remote-control serve", and Codex remote control (through "codex app-server --stdio"),
 * whichever the user has switched on, in the phone project folder, starts them again when
 * they end, and comes back after the app was killed or the phone restarted.
 *
 * Each agent runs in an ordinary terminal session, as a sign-in does, so the terminal
 * shows it as it is. This service is the part that stays: it watches the sessions,
 * answers the one question "claude remote-control" asks about the folder this app made,
 * keeps adb connected to the phone as the port of wireless debugging changes, and holds
 * the phone awake enough to be reached while its screen is off.
 *
 * Everything here runs on the main thread, where a session's screen is updated.
 */
public final class AgentService extends Service {

    enum State {
        STARTING,
        RUNNING,
        /** It ended and will be started again shortly. */
        RESTARTING,
        /** It ended soon after starting, several times in a row. It is not started again by itself. */
        GAVE_UP
    }

    /** One agent, as the screen shows it. */
    static final class Status {
        final Agent agent;
        final State state;
        /** The end of what is on the agent's terminal. */
        final String said;
        /** Where the agent's sessions on this phone are reached from elsewhere, if it gave an address. */
        @Nullable final String link;
        /** Whether a manual pairing code has been requested and has not arrived yet. */
        final boolean pairingPending;
        /** The latest manual pairing code returned by the agent, if any. */
        @Nullable final String pairingCode;
        /** Why the latest pairing code request failed, if it did. */
        @Nullable final String pairingError;

        Status(Agent agent, State state, String said, @Nullable String link,
               boolean pairingPending, @Nullable String pairingCode, @Nullable String pairingError) {
            this.agent = agent;
            this.state = state;
            this.said = said;
            this.link = link;
            this.pairingPending = pairingPending;
            this.pairingCode = pairingCode;
            this.pairingError = pairingError;
        }
    }

    private static final String LOG_TAG = "AgentService";

    private static final String ACTION_START = "com.tagkit.kit.action.AGENTS_START";
    private static final String ACTION_STOP = "com.tagkit.kit.action.AGENTS_STOP";

    private static final String PREFERENCES = "tagkit_agents";
    /** Plus an agent's name: whether the user has turned its remote control on. A restart goes by these. */
    private static final String PREFERENCE_ENABLED = "enabled_";

    private static final String NOTIFICATION_CHANNEL_ID = "tagkit_agents";
    private static final int NOTIFICATION_ID = 1344;

    private static final long TICK_MS = 2_000;
    private static final long FAST_TICK_MS = 500;
    /** Time to let an agent exit cleanly after SIGTERM before falling back to SIGKILL. */
    private static final long GRACEFUL_STOP_MS = 3_000;
    private static final long PAIRING_TIMEOUT_MS = 35_000;
    private static final long ADB_CHECK_MS = 30_000;
    /** Wait after starting agy before checking its log, so it has time to connect. */
    private static final long AGY_STARTUP_GRACE_MS = 20_000;
    private static final long AGY_HEALTH_CHECK_MS = 10_000;
    /** Give agy's own reconnect loop a chance before restarting a wedged session. */
    private static final long AGY_UNHEALTHY_GRACE_MS = 20_000;
    private static final long AGY_HEALTH_RESTART_COOLDOWN_MS = 60_000;
    /** An agent that ends sooner than this after starting has probably not worked at all. */
    private static final long SOON_MS = 60_000;
    private static final int GIVE_UP_AFTER = 4;
    private static final int SAID_LINES = 6;
    private static final int COLUMNS = 160, ROWS = 48;

    /** The terminal shows these names in its list of sessions. */
    private static final String SESSION_PREFIX = "agent-";
    private static final String ADB_SERVER_PORT = "5038";

    private static AgentService sInstance;
    private static List<Status> sStatuses = new ArrayList<>();
    private static long sVersion;
    private static boolean sRunning;

    /** Whether the user has turned this agent's remote control on. */
    static boolean enabled(Context context, Agent agent) {
        return preferences(context).getBoolean(PREFERENCE_ENABLED + agent.name(), false);
    }

    static boolean anyEnabled(Context context) {
        for (Agent agent : Agent.values()) {
            if (enabled(context, agent)) return true;
        }
        return false;
    }

    /**
     * Turns an agent's remote control on or off, now and after every restart. The service
     * runs while any agent's is on, and looks after exactly those.
     */
    static void setEnabled(Context context, Agent agent, boolean on) {
        preferences(context).edit().putBoolean(PREFERENCE_ENABLED + agent.name(), on).apply();
        if (anyEnabled(context)) {
            // Started while it runs, the service makes its agents match the switches.
            ContextCompat.startForegroundService(context, new Intent(context, AgentService.class).setAction(ACTION_START));
        } else if (sRunning) {
            context.startService(new Intent(context, AgentService.class).setAction(ACTION_STOP));
        }
    }

    /**
     * Starts the service if a remote control is on and the service is not there: after a
     * boot, after an update of the app, and whenever the screen finds it missing.
     */
    static void resume(Context context) {
        if (anyEnabled(context) && !sRunning) ContextCompat.startForegroundService(context, new Intent(context, AgentService.class).setAction(ACTION_START));
    }

    /** Whether the service is alive in this process. Main thread. */
    static boolean running() {
        return sRunning;
    }

    /** The agents it is looking after. Main thread. */
    static List<Status> statuses() {
        return sStatuses;
    }

    /** Changes whenever {@link #running} or {@link #statuses} does. */
    static long version() {
        return sVersion;
    }

    /** Asks a running agent (Codex CLI) to generate a manual pairing code. Main thread. */
    static void requestPairing(Agent agent) {
        if (sInstance != null) sInstance.requestPairingFor(agent);
    }

    private static SharedPreferences preferences(Context context) {
        return context.getSharedPreferences(PREFERENCES, MODE_PRIVATE);
    }


    /** One agent being kept running. */
    private final class Run {
        final Agent agent;
        TerminalSession session;
        State state = State.STARTING;
        /** Whether this run should stay running; false while waiting for a disabled agent to exit. */
        boolean wanted = true;
        long startedAt, restartAt, stoppingSince;
        int failures;
        boolean trustAnswered;
        String said = "";
        String link;
        int pairingRequestId;
        boolean pairingPending;
        long pairingRequestedAt;
        String pairingCode;
        String pairingError;
        /** The session buses there were before this agent was started, if it leaves one behind. */
        @Nullable Set<Integer> busesBefore;
        /** Canonical path of agy's cli.log before this run started ("" if none), or null if adopted. */
        @Nullable String agyLogBeforeStart;
        long healthCheckedAt, unhealthySince, lastHealthRestartAt;

        Run(Agent agent) {
            this.agent = agent;
        }

        void tick(long now) {
            if (stoppingSince != 0) {
                if (session != null && session.isRunning()) {
                    if (now - stoppingSince < GRACEFUL_STOP_MS) return;
                    session.finishIfRunning();
                    // Give the killed process a moment to be reaped before starting a new one.
                    restartAt = Math.max(restartAt, now + TICK_MS);
                }
                session = null;
                stoppingSince = 0;
                unhealthySince = 0;
                endBuses();
                if (wanted) {
                    state = State.RESTARTING;
                    if (restartAt == 0) restartAt = now;
                }
                return;
            }
            if (!wanted) return;
            if (session == null) {
                if (state != State.GAVE_UP && now >= restartAt) start(now);
                return;
            }
            if (session.getEmulator() != null) {
                String screen = session.getEmulator().getScreen().getTranscriptTextWithFullLinesJoined();
                // The folder is this app's own, with this app's instruction file in it,
                // and the user turned remote control on for it on this app's screen.
                if (!trustAnswered && AgentOutput.asksToTrust(screen, AgentProject.folder().getPath())) {
                    session.write("y\r");
                    trustAnswered = true;
                } else if (!trustAnswered && AgentOutput.asksToTrustWithMenu(screen)) {
                    session.write("\r");
                    trustAnswered = true;
                }
                said = AgentOutput.lastLines(screen, SAID_LINES);
                link = agent.remoteLink == null ? null : AgentOutput.remoteLink(screen, agent.remoteLink);
                if (pairingPending) {
                    String code = AgentOutput.pairingCode(screen, pairingRequestId);
                    String error = code == null ? AgentOutput.pairingError(screen, pairingRequestId) : null;
                    if (code != null) {
                        pairingCode = code;
                        pairingError = null;
                        pairingPending = false;
                    } else if (error != null) {
                        pairingError = error;
                        pairingPending = false;
                    } else if (now - pairingRequestedAt >= PAIRING_TIMEOUT_MS) {
                        pairingError = "Timed out waiting for a pairing code.";
                        pairingPending = false;
                    }
                }
            }
            if (session.isRunning()) {
                state = State.RUNNING;
                if (agent == Agent.AGY) checkAgyHealth(now);
                return;
            }
            failures = now - startedAt < SOON_MS ? failures + 1 : 1;
            session = null;
            unhealthySince = 0;
            endBuses();
            pairingPending = false;
            pairingCode = null;
            if (failures >= GIVE_UP_AFTER) {
                state = State.GAVE_UP;
            } else {
                state = State.RESTARTING;
                restartAt = now + AgentOutput.restartDelayMs(failures);
            }
        }

        void start(long now) {
            String name = SESSION_PREFIX + agent.name().toLowerCase();
            // After this service was killed and brought back, the session may still be there.
            TermuxSession existing = mTerminal.getTermuxSessionForShellName(name);
            if (existing != null && existing.getTerminalSession().isRunning()) {
                session = existing.getTerminalSession();
                // Whichever bus it had started is not known any more; that one stays.
                busesBefore = null;
                agyLogBeforeStart = null;
            } else {
                busesBefore = agent.leavesSessionBus() ? SessionBuses.running() : null;
                if (agent == Agent.AGY) {
                    AgyConfig.ensureHostname(Build.MODEL);
                    String prev = AgyHealth.canonicalPath(AgyHealth.logFile());
                    agyLogBeforeStart = prev == null ? "" : prev;
                } else {
                    agyLogBeforeStart = null;
                }
                TermuxSession created = mTerminal.createTermuxSession(TermuxConstants.TERMUX_BIN_PREFIX_DIR_PATH + "/env",
                    command(agent), null, AgentProject.folder().getPath(), false, name);
                if (created == null) {
                    busesBefore = null;
                    agyLogBeforeStart = null;
                    failures++;
                    state = failures >= GIVE_UP_AFTER ? State.GAVE_UP : State.RESTARTING;
                    restartAt = now + AgentOutput.restartDelayMs(failures);
                    return;
                }
                session = created.getTerminalSession();
                // A session starts its program when it first learns its size.
                session.updateSize(COLUMNS, ROWS, 10, 20);
                trustAnswered = false;
            }
            startedAt = now;
            healthCheckedAt = 0;
            unhealthySince = 0;
            state = State.STARTING;
            said = "";
            link = null;
            pairingPending = false;
            pairingCode = null;
            pairingError = null;
        }

        boolean isStopping() {
            return stoppingSince != 0;
        }

        /**
         * Asks the agent to exit cleanly with SIGTERM so it can close remote tunnels and lock
         * files. {@link #tick} falls back to SIGKILL after {@link #GRACEFUL_STOP_MS}.
         */
        void beginStop(long now) {
            if (session == null || !session.isRunning()) {
                session = null;
                stoppingSince = 0;
                unhealthySince = 0;
                endBuses();
                return;
            }
            if (stoppingSince != 0) return;
            unhealthySince = 0;
            pairingPending = false;
            pairingCode = null;
            int pid = session.getPid();
            if (pid > 0) {
                try {
                    Os.kill(pid, OsConstants.SIGTERM);
                    stoppingSince = now;
                    return;
                } catch (ErrnoException e) {
                    if (e.errno == OsConstants.ESRCH) {
                        session = null;
                        stoppingSince = 0;
                        endBuses();
                        return;
                    }
                    Logger.logWarn(LOG_TAG, "Cannot send SIGTERM to " + agent + " (" + pid + "): " + e.getMessage());
                }
            }
            session.finishIfRunning();
            session = null;
            stoppingSince = 0;
            endBuses();
        }

        /**
         * Restarts {@code agy remote-control serve} if its WebChannel / signaling loop stays
         * wedged after a network switch while the phone already has validated internet.
         */
        private void checkAgyHealth(long now) {
            if (now - startedAt < AGY_STARTUP_GRACE_MS) return;
            if (now - lastHealthRestartAt < AGY_HEALTH_RESTART_COOLDOWN_MS) return;
            if (now - healthCheckedAt < AGY_HEALTH_CHECK_MS) return;
            healthCheckedAt = now;

            AgyHealth.Status status = AgyHealth.assessFile(AgyHealth.logFile(), startedAt, agyLogBeforeStart);
            if (status == AgyHealth.Status.HEALTHY) {
                unhealthySince = 0;
                return;
            }
            if (unhealthySince == 0) {
                unhealthySince = now;
                return;
            }
            if (now - unhealthySince < AGY_UNHEALTHY_GRACE_MS) return;
            if (mNetworkMonitor != null && !mNetworkMonitor.hasValidatedNetwork()) return;

            Logger.logWarn(LOG_TAG, "Restarting Antigravity remote control after stalled connection");
            lastHealthRestartAt = now;
            state = State.RESTARTING;
            restartAt = now + TICK_MS;
            beginStop(now);
        }

        /** Wakes an agent that gave up or backed off while the phone was offline. */
        void wakeAfterNetworkRecovery(long now) {
            if (!wanted || isStopping()) return;
            healthCheckedAt = 0;
            if (session == null && (state == State.GAVE_UP || (state == State.RESTARTING && restartAt > now))) {
                if (now - lastHealthRestartAt < TICK_MS) return;
                failures = 0;
                state = State.RESTARTING;
                restartAt = now;
            }
        }

        private void endBuses() {
            if (busesBefore != null) SessionBuses.endStartedSince(busesBefore);
            busesBefore = null;
        }
    }

    /**
     * The arguments for "env": what a terminal's login adds to the environment and an
     * agent needs, then the agent's command.
     */
    private String[] command(Agent agent) {
        String prefix = TermuxConstants.TERMUX_PREFIX_DIR_PATH;
        List<String> arguments = new ArrayList<>();
        // The same adb server as the terminal and this app use, not Termux's.
        arguments.add("ANDROID_ADB_SERVER_PORT=" + ADB_SERVER_PORT);
        // The built-in API's commands first, then what a login puts on the path.
        arguments.add("PATH=" + KitApi.bin().getPath() + ":" + TermuxConstants.TERMUX_HOME_DIR_PATH + "/.local/bin:"
            + TermuxConstants.TERMUX_BIN_PREFIX_DIR_PATH);
        // termux-exec, so that scripts the agent runs find their interpreters.
        File preload = new File(prefix, "lib/libtermux-exec-ld-preload.so");
        if (preload.exists()) arguments.add("LD_PRELOAD=" + preload.getPath());
        arguments.addAll(Arrays.asList(agent.remoteControlCommand(Build.MODEL)));
        return arguments.toArray(new String[0]);
    }


    private final Handler mHandler = new Handler(Looper.getMainLooper());
    private final List<Run> mRuns = new ArrayList<>();
    private TermuxService mTerminal;
    private ServiceConnection mTerminalConnection;
    private PowerManager.WakeLock mWakeLock;
    private WifiManager.WifiLock mWifiLock;
    private NetworkMonitor mNetworkMonitor;
    private boolean mStarted;
    private boolean mShuttingDown;
    private long mAdbCheckedAt;
    private int mPairingSeq;

    private final Runnable mTick = new Runnable() {
        @Override
        public void run() {
            tick();
            if (!mStarted) return;
            boolean fast = mShuttingDown;
            for (Run run : mRuns) fast |= run.pairingPending || run.isStopping();
            mHandler.postDelayed(this, fast ? FAST_TICK_MS : TICK_MS);
        }
    };

    @Override
    public void onCreate() {
        super.onCreate();
        sInstance = this;
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        // A null intent is the system bringing the service back after killing the app.
        String action = intent == null ? ACTION_START : intent.getAction();

        NotificationUtils.setupNotificationChannel(this, NOTIFICATION_CHANNEL_ID,
            getString(R.string.kit_agents_notification_channel), NotificationManager.IMPORTANCE_LOW);
        startForeground(NOTIFICATION_ID, buildNotification());

        if (ACTION_STOP.equals(action) || !anyEnabled(this)) {
            shutDown();
            return START_NOT_STICKY;
        }
        mShuttingDown = false;
        if (!mStarted) startUp();
        else {
            syncRuns();
            scheduleTickNow();
        }
        return START_STICKY;
    }

    @Nullable
    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public void onDestroy() {
        // Destroyed without being stopped: the sessions stay, for the next start to find.
        if (sInstance == this) sInstance = null;
        mHandler.removeCallbacks(mTick);
        stopNetworkMonitor();
        releaseLocks();
        if (mTerminalConnection != null) unbindService(mTerminalConnection);
        mStarted = false;
        mShuttingDown = false;
        sRunning = false;
        sStatuses = new ArrayList<>();
        sVersion++;
        super.onDestroy();
    }

    private void startUp() {
        mStarted = true;
        sRunning = true;
        sVersion++;
        try {
            AgentProject.ensure(this);
        } catch (IOException e) {
            Logger.logStackTraceWithMessage(LOG_TAG, "Cannot prepare the project folder", e);
        }
        // A few small files, and the agents need them from their first command on.
        KitApi.install(this);
        try {
            KitAssets.copy(getAssets(), "tagkit/codex", new File(getFilesDir(), "tagkit/codex"));
        } catch (IOException e) {
            Logger.logStackTraceWithMessage(LOG_TAG, "Cannot copy Codex helper scripts", e);
        }

        // Reachable while the screen is off: without these the phone sleeps and the
        // connection to the user's other devices stalls.
        mWakeLock = ((PowerManager) getSystemService(POWER_SERVICE)).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "tagkit:agents");
        mWakeLock.acquire();
        WifiManager wifi = (WifiManager) getApplicationContext().getSystemService(WIFI_SERVICE);
        if (wifi != null) {
            mWifiLock = wifi.createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "tagkit:agents");
            mWifiLock.acquire();
        }

        mNetworkMonitor = new NetworkMonitor(this, new NetworkMonitor.Listener() {
            @Override
            public void onNetworkChanged(boolean isWifi, boolean validated) {
                handleNetworkRecovery(isWifi, validated);
            }

            @Override
            public void onNetworkValidated(boolean isWifi) {
                handleNetworkRecovery(isWifi, true);
            }
        });
        mNetworkMonitor.start();

        Intent terminal = new Intent(this, TermuxService.class);
        startService(terminal);
        mTerminalConnection = new ServiceConnection() {
            @Override
            public void onServiceConnected(ComponentName name, IBinder binder) {
                mTerminal = KitBridge.serviceFrom(binder);
                if (mShuttingDown) {
                    finishShutDown();
                    return;
                }
                syncRuns();
                mHandler.post(mTick);
            }

            @Override
            public void onServiceDisconnected(ComponentName name) {
                mTerminal = null;
            }
        };
        bindService(terminal, mTerminalConnection, BIND_AUTO_CREATE);
    }

    /**
     * Makes the agents that are kept running match the switches; an agent only if it is
     * installed and signed in.
     */
    private void syncRuns() {
        if (mTerminal == null) return;
        long now = System.currentTimeMillis();
        for (Agent agent : Agent.values()) {
            boolean wanted = enabled(this, agent) && agent.installed() && agent.signedIn();
            Run existing = null;
            for (Run run : mRuns) {
                if (run.agent == agent) existing = run;
            }
            if (wanted) {
                if (existing == null) {
                    mRuns.add(new Run(agent));
                } else if (!existing.wanted) {
                    existing.wanted = true;
                    existing.failures = 0;
                    if (!existing.isStopping()) existing.restartAt = now;
                }
            } else if (existing != null && existing.wanted) {
                existing.wanted = false;
                existing.beginStop(now);
            }
        }
        pruneStoppedUnwantedRuns();
    }

    private void shutDown() {
        mShuttingDown = true;
        long now = System.currentTimeMillis();
        for (Run run : mRuns) {
            run.wanted = false;
            run.beginStop(now);
        }
        pruneStoppedUnwantedRuns();
        if (mRuns.isEmpty() || !mStarted) {
            finishShutDown();
        } else {
            publishStatuses();
            mHandler.removeCallbacks(mTick);
            mHandler.postDelayed(mTick, FAST_TICK_MS);
        }
    }

    private void finishShutDown() {
        mHandler.removeCallbacks(mTick);
        stopNetworkMonitor();
        mRuns.clear();
        releaseLocks();
        mStarted = false;
        mShuttingDown = false;
        sRunning = false;
        sStatuses = new ArrayList<>();
        sVersion++;
        stopForeground(true);
        stopSelf();
    }

    private void pruneStoppedUnwantedRuns() {
        for (int i = mRuns.size() - 1; i >= 0; i--) {
            Run run = mRuns.get(i);
            if (!run.wanted && !run.isStopping()) mRuns.remove(i);
        }
    }

    private void scheduleTickNow() {
        if (mTerminal != null) {
            mHandler.removeCallbacks(mTick);
            mHandler.post(mTick);
        }
    }

    private void stopNetworkMonitor() {
        if (mNetworkMonitor != null) {
            mNetworkMonitor.stop();
            mNetworkMonitor = null;
        }
    }

    private void handleNetworkRecovery(boolean isWifi, boolean validated) {
        long now = System.currentTimeMillis();
        if (isWifi) {
            mAdbCheckedAt = now;
            AdbLink.get().onNetworkChanged(this);
        }
        if (validated) {
            for (Run run : mRuns) run.wakeAfterNetworkRecovery(now);
            if (mTerminal != null) {
                mHandler.removeCallbacks(mTick);
                mHandler.post(mTick);
            }
        }
    }

    private void releaseLocks() {
        if (mWakeLock != null && mWakeLock.isHeld()) mWakeLock.release();
        if (mWifiLock != null && mWifiLock.isHeld()) mWifiLock.release();
    }

    private void requestPairingFor(Agent agent) {
        if (!agent.supportsPairing()) return;
        for (Run run : mRuns) {
            if (run.agent == agent && run.wanted && !run.isStopping()
                && run.session != null && run.session.isRunning()) {
                run.pairingRequestId = ++mPairingSeq;
                run.pairingPending = true;
                run.pairingRequestedAt = System.currentTimeMillis();
                run.pairingCode = null;
                run.pairingError = null;
                run.session.write("pair " + run.pairingRequestId + "\r");
                publishStatuses();
                mHandler.removeCallbacks(mTick);
                mHandler.postDelayed(mTick, FAST_TICK_MS);
                return;
            }
        }
    }

    private void tick() {
        if (mTerminal == null) return;
        long now = System.currentTimeMillis();
        for (Run run : mRuns) run.tick(now);
        pruneStoppedUnwantedRuns();
        if (mShuttingDown) {
            publishStatuses();
            if (mRuns.isEmpty()) finishShutDown();
            return;
        }
        publishStatuses();

        // This service is in the foreground, so unlike the screen it may use the network
        // at any time; here is where a changed port is followed while nobody looks.
        if (now - mAdbCheckedAt >= ADB_CHECK_MS) {
            mAdbCheckedAt = now;
            AdbLink.get().check(this);
        }
    }

    private void publishStatuses() {
        List<Status> statuses = new ArrayList<>();
        for (Run run : mRuns) {
            if (!run.wanted) continue;
            statuses.add(new Status(run.agent, run.state, run.said, run.link,
                run.pairingPending, run.pairingCode, run.pairingError));
        }
        boolean changed = statuses.size() != sStatuses.size();
        for (int i = 0; !changed && i < statuses.size(); i++) {
            Status a = statuses.get(i), b = sStatuses.get(i);
            changed = a.state != b.state
                || !a.said.equals(b.said)
                || !equalsNullable(a.link, b.link)
                || a.pairingPending != b.pairingPending
                || !equalsNullable(a.pairingCode, b.pairingCode)
                || !equalsNullable(a.pairingError, b.pairingError);
        }
        if (changed) {
            sStatuses = statuses;
            sVersion++;
        }
    }

    private static boolean equalsNullable(@Nullable String a, @Nullable String b) {
        return a == null ? b == null : a.equals(b);
    }

    private android.app.Notification buildNotification() {
        int immutable = PendingIntent.FLAG_UPDATE_CURRENT | (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M ? PendingIntent.FLAG_IMMUTABLE : 0);
        PendingIntent open = PendingIntent.getActivity(this, 0, new Intent(this, KitActivity.class), immutable);
        PendingIntent stop = PendingIntent.getService(this, 2, new Intent(this, AgentService.class).setAction(ACTION_STOP), immutable);
        return new NotificationCompat.Builder(this, NOTIFICATION_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_service_notification)
            .setContentTitle(getString(R.string.kit_agents_notification_title))
            .setContentText(getString(R.string.kit_agents_notification_text))
            .setContentIntent(open)
            .setOngoing(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .addAction(0, getString(R.string.kit_action_agents_stop), stop)
            .build();
    }

}
