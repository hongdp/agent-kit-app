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

/**
 * Keeps the agents reachable from the user's other devices: runs "claude remote-control"
 * (and, if the user wants, "agy --remote-control") in the phone project folder, starts
 * them again when they end, and comes back after the app was killed or the phone
 * restarted.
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
        /** Where a browser can drive the agent, if it gave an address. */
        @Nullable final String link;

        Status(Agent agent, State state, String said, @Nullable String link) {
            this.agent = agent;
            this.state = state;
            this.said = said;
            this.link = link;
        }
    }

    private static final String LOG_TAG = "AgentService";

    private static final String ACTION_START = "com.tagkit.kit.action.AGENTS_START";
    private static final String ACTION_STOP = "com.tagkit.kit.action.AGENTS_STOP";

    private static final String PREFERENCES = "tagkit_agents";
    /** Whether the user has turned remote control on. It is what a restart goes by. */
    private static final String PREFERENCE_ENABLED = "enabled";
    private static final String PREFERENCE_AGY = "agy";

    private static final String NOTIFICATION_CHANNEL_ID = "tagkit_agents";
    private static final int NOTIFICATION_ID = 1344;

    private static final long TICK_MS = 2_000;
    private static final long ADB_CHECK_MS = 30_000;
    /** An agent that ends sooner than this after starting has probably not worked at all. */
    private static final long SOON_MS = 60_000;
    private static final int GIVE_UP_AFTER = 4;
    private static final int SAID_LINES = 6;
    private static final int COLUMNS = 160, ROWS = 48;

    /** The terminal shows these names in its list of sessions. */
    private static final String SESSION_PREFIX = "agent-";
    private static final String ADB_SERVER_PORT = "5038";

    private static List<Status> sStatuses = new ArrayList<>();
    private static long sVersion;
    private static boolean sRunning;

    static boolean enabled(Context context) {
        return preferences(context).getBoolean(PREFERENCE_ENABLED, false);
    }

    /** Whether Antigravity CLI is to be kept running as well as Claude Code. */
    static boolean includesAgy(Context context) {
        return preferences(context).getBoolean(PREFERENCE_AGY, false);
    }

    static void setIncludesAgy(Context context, boolean include) {
        preferences(context).edit().putBoolean(PREFERENCE_AGY, include).apply();
    }

    /**
     * Turns remote control on, now and after every restart, until {@link #stop}. Called
     * while it is on, it makes the agents that run match what is wanted now.
     */
    static void start(Context context) {
        preferences(context).edit().putBoolean(PREFERENCE_ENABLED, true).apply();
        ContextCompat.startForegroundService(context, new Intent(context, AgentService.class).setAction(ACTION_START));
    }

    static void stop(Context context) {
        preferences(context).edit().putBoolean(PREFERENCE_ENABLED, false).apply();
        if (sRunning) context.startService(new Intent(context, AgentService.class).setAction(ACTION_STOP));
    }

    /**
     * Starts the service if remote control is on and the service is not there: after a
     * boot, after an update of the app, and whenever the screen finds it missing.
     */
    static void resume(Context context) {
        if (enabled(context) && !sRunning) ContextCompat.startForegroundService(context, new Intent(context, AgentService.class).setAction(ACTION_START));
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

    private static SharedPreferences preferences(Context context) {
        return context.getSharedPreferences(PREFERENCES, MODE_PRIVATE);
    }


    /** One agent being kept running. */
    private final class Run {
        final Agent agent;
        TerminalSession session;
        State state = State.STARTING;
        long startedAt, restartAt;
        int failures;
        boolean trustAnswered;
        String said = "";
        String link;

        Run(Agent agent) {
            this.agent = agent;
        }

        void tick(long now) {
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
                link = AgentOutput.browserLink(screen);
            }
            if (session.isRunning()) {
                state = State.RUNNING;
                return;
            }
            failures = now - startedAt < SOON_MS ? failures + 1 : 1;
            session = null;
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
            } else {
                TermuxSession created = mTerminal.createTermuxSession(TermuxConstants.TERMUX_BIN_PREFIX_DIR_PATH + "/env",
                    command(agent), null, AgentProject.folder().getPath(), false, name);
                if (created == null) {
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
            state = State.STARTING;
            said = "";
            link = null;
        }

        void end() {
            if (session != null) session.finishIfRunning();
            session = null;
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
    private boolean mStarted;
    private long mAdbCheckedAt;

    private final Runnable mTick = new Runnable() {
        @Override
        public void run() {
            tick();
            mHandler.postDelayed(this, TICK_MS);
        }
    };

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        // A null intent is the system bringing the service back after killing the app.
        String action = intent == null ? ACTION_START : intent.getAction();

        NotificationUtils.setupNotificationChannel(this, NOTIFICATION_CHANNEL_ID,
            getString(R.string.kit_agents_notification_channel), NotificationManager.IMPORTANCE_LOW);
        startForeground(NOTIFICATION_ID, buildNotification());

        if (ACTION_STOP.equals(action) || !enabled(this)) {
            shutDown();
            return START_NOT_STICKY;
        }
        if (!mStarted) startUp();
        else syncRuns();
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
        mHandler.removeCallbacks(mTick);
        releaseLocks();
        if (mTerminalConnection != null) unbindService(mTerminalConnection);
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

        // Reachable while the screen is off: without these the phone sleeps and the
        // connection to the user's other devices stalls.
        mWakeLock = ((PowerManager) getSystemService(POWER_SERVICE)).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "tagkit:agents");
        mWakeLock.acquire();
        WifiManager wifi = (WifiManager) getApplicationContext().getSystemService(WIFI_SERVICE);
        if (wifi != null) {
            mWifiLock = wifi.createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "tagkit:agents");
            mWifiLock.acquire();
        }

        Intent terminal = new Intent(this, TermuxService.class);
        startService(terminal);
        mTerminalConnection = new ServiceConnection() {
            @Override
            public void onServiceConnected(ComponentName name, IBinder binder) {
                mTerminal = KitBridge.serviceFrom(binder);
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
     * Makes the agents that are kept running match what is wanted now: Claude Code, and
     * Antigravity CLI if the user ticked it; each only if it is installed and signed in.
     */
    private void syncRuns() {
        if (mTerminal == null) return;
        for (Agent agent : Agent.values()) {
            boolean wanted = (agent == Agent.CLAUDE || includesAgy(this)) && agent.installed() && agent.signedIn();
            Run existing = null;
            for (Run run : mRuns) {
                if (run.agent == agent) existing = run;
            }
            if (wanted && existing == null) {
                mRuns.add(new Run(agent));
            } else if (!wanted && existing != null) {
                existing.end();
                mRuns.remove(existing);
            }
        }
    }

    private void shutDown() {
        mHandler.removeCallbacks(mTick);
        for (Run run : mRuns) run.end();
        mRuns.clear();
        releaseLocks();
        mStarted = false;
        sRunning = false;
        sStatuses = new ArrayList<>();
        sVersion++;
        stopForeground(true);
        stopSelf();
    }

    private void releaseLocks() {
        if (mWakeLock != null && mWakeLock.isHeld()) mWakeLock.release();
        if (mWifiLock != null && mWifiLock.isHeld()) mWifiLock.release();
    }

    private void tick() {
        if (mTerminal == null) return;
        long now = System.currentTimeMillis();
        List<Status> statuses = new ArrayList<>();
        for (Run run : mRuns) {
            run.tick(now);
            statuses.add(new Status(run.agent, run.state, run.said, run.link));
        }
        boolean changed = statuses.size() != sStatuses.size();
        for (int i = 0; !changed && i < statuses.size(); i++) {
            Status a = statuses.get(i), b = sStatuses.get(i);
            changed = a.state != b.state || !a.said.equals(b.said) || (a.link == null ? b.link != null : !a.link.equals(b.link));
        }
        if (changed) {
            sStatuses = statuses;
            sVersion++;
        }

        // This service is in the foreground, so unlike the screen it may use the network
        // at any time; here is where a changed port is followed while nobody looks.
        if (now - mAdbCheckedAt >= ADB_CHECK_MS) {
            mAdbCheckedAt = now;
            AdbLink.get().check(this);
        }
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
