package com.tagkit.kit;

import android.app.KeyguardManager;
import android.content.ActivityNotFoundException;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.ComponentName;
import android.content.Intent;
import android.content.ServiceConnection;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import android.provider.Settings;
import android.text.format.Formatter;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;
import androidx.core.app.NotificationManagerCompat;
import androidx.core.content.ContextCompat;

import com.tagkit.R;
import com.tagkit.app.KitBridge;
import com.tagkit.app.TermuxActivity;
import com.tagkit.app.TermuxService;
import com.tagkit.kit.SetupState.Phase;
import com.tagkit.kit.SetupState.Snapshot;
import com.tagkit.kit.SetupState.StepState;
import com.tagkit.kit.SetupState.StepView;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

/**
 * The first screen of the app: installs the agents, or imports an existing setup from
 * Termux, without the user touching a terminal.
 *
 * The work is done by {@link SetupService}; this screen starts it and draws
 * {@link SetupState}. Signing an agent in is {@link SignIn}; connecting adb to the phone
 * is {@link AdbLink}. One of five groups of views is visible at a time:
 * <ul>
 * <li>home: what is installed and signed in, what can be, and the way into the terminal</li>
 * <li>waiting: the command to paste into Termux, until its data has arrived</li>
 * <li>progress: the steps, and the error or the confirmation at the end</li>
 * <li>sign-in: waiting for the user to sign in on the page that was opened for them</li>
 * <li>adb: pairing wireless debugging with this app</li>
 * </ul>
 */
public final class KitActivity extends AppCompatActivity {

    private static final String TERMUX_PACKAGE = "com.termux";
    private static final int REFRESH_INTERVAL_MS = 200;
    private static final int MAX_CONTENT_WIDTH_DP = 560;
    /** How much of the sign-in command's output to show: after it failed, and after a code was sent. */
    private static final int FAILURE_LINES = 4, CODE_REPLY_LINES = 2;

    private static volatile boolean sVisible;

    /** Whether the user is looking at this screen, so the service need not notify. */
    static boolean isVisible() {
        return sVisible;
    }

    private final Handler mHandler = new Handler(Looper.getMainLooper());
    private final Runnable mRefresh = new Runnable() {
        @Override
        public void run() {
            // A sign-in has no change counter to wait for: its state is on a terminal's screen.
            refresh(SignIn.current() != null || AdbLink.get().version() != mDrawnAdbVersion
                || AgentService.version() != mDrawnAgentsVersion);
            mHandler.postDelayed(this, REFRESH_INTERVAL_MS);
        }
    };

    private boolean mBootstrapReady;
    private long mDrawnVersion = -1;
    private boolean mLogShown;
    /** Whether the page keeps the newest log line in view; off while the user has scrolled up to read. */
    private boolean mFollowLog;

    private View mHome, mWaiting, mProgress, mSignIn, mAdb;
    /** Whether the user has opened the pairing page, and whether it has started a pairing since. */
    private boolean mAdbPageOpen, mAdbPairingStarted;
    private long mDrawnAdbVersion = -1, mDrawnAgentsVersion = -1;
    private boolean mResumed;
    /** The terminal service, bound when the first sign-in is started. */
    private TermuxService mTerminalService;
    private ServiceConnection mTerminalConnection;
    /** What the sign-in group last showed as the agent's words, to leave the text alone while it is the same. */
    private String mDrawnSaid;
    private final Map<Agent, View> mAgentRows = new EnumMap<>(Agent.class);
    private final List<View> mStepRows = new ArrayList<>();
    private List<StepView> mDrawnSteps;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_kit);

        mHome = findViewById(R.id.kit_home);
        mWaiting = findViewById(R.id.kit_waiting);
        mProgress = findViewById(R.id.kit_progress);
        mSignIn = findViewById(R.id.kit_sign_in);
        mAdb = findViewById(R.id.kit_adb);
        limitContentWidth();

        ViewGroup agents = findViewById(R.id.kit_agents);
        for (Agent agent : Agent.values()) {
            View row = LayoutInflater.from(this).inflate(R.layout.item_kit_agent, agents, false);
            CheckBox check = row.findViewById(R.id.kit_agent_check);
            check.setText(agent.title);
            // Claude Code is the one the Claude app can drive remotely, so it is the suggestion.
            check.setChecked(agent == Agent.CLAUDE && agent.supported() && !agent.installed());
            check.setOnClickListener(v -> drawHome());
            row.findViewById(R.id.kit_agent_sign_in).setOnClickListener(v -> startSignIn(agent));
            agents.addView(row);
            mAgentRows.put(agent, row);
        }

        findViewById(R.id.kit_install).setOnClickListener(v -> {
            List<Agent> chosen = chosenAgents();
            if (!chosen.isEmpty()) SetupService.install(this, chosen);
        });
        findViewById(R.id.kit_import).setOnClickListener(v -> SetupService.importFromTermux(this));
        findViewById(R.id.kit_terminal).setOnClickListener(v -> startActivity(new Intent(this, TermuxActivity.class)));

        findViewById(R.id.kit_copy).setOnClickListener(v -> {
            CharSequence command = ((TextView) findViewById(R.id.kit_command)).getText();
            ContextCompat.getSystemService(this, ClipboardManager.class).setPrimaryClip(ClipData.newPlainText("command", command));
            Toast.makeText(this, R.string.kit_copied, Toast.LENGTH_SHORT).show();
        });
        findViewById(R.id.kit_open_termux).setOnClickListener(v -> {
            Intent termux = getPackageManager().getLaunchIntentForPackage(TERMUX_PACKAGE);
            if (termux != null) startActivity(termux);
        });
        findViewById(R.id.kit_cancel).setOnClickListener(v -> SetupService.cancelImport());

        findViewById(R.id.kit_retry).setOnClickListener(v -> SetupService.retry(this));
        View.OnClickListener leave = v -> {
            SetupService.dismiss(this);
            refresh(true);
        };
        findViewById(R.id.kit_back).setOnClickListener(leave);
        findViewById(R.id.kit_continue).setOnClickListener(leave);
        findViewById(R.id.kit_log_toggle).setOnClickListener(v -> {
            mLogShown = !mLogShown;
            mFollowLog = mLogShown;
            refresh(true);
        });
        followLog();

        findViewById(R.id.kit_agents_toggle).setOnClickListener(v -> {
            if (AgentService.enabled(this)) AgentService.stop(this); else AgentService.start(this);
            refresh(true);
        });
        CheckBox agy = findViewById(R.id.kit_agents_agy);
        agy.setChecked(AgentService.includesAgy(this));
        agy.setOnClickListener(v -> {
            AgentService.setIncludesAgy(this, agy.isChecked());
            // Started while it is on, the service adds or ends the agent.
            if (AgentService.enabled(this)) AgentService.start(this);
            refresh(true);
        });
        findViewById(R.id.kit_agents_link).setOnClickListener(v -> {
            for (AgentService.Status status : AgentService.statuses()) {
                if (status.link != null) openPage(status.link);
            }
        });
        findViewById(R.id.kit_agents_battery_allow).setOnClickListener(v -> openSettings(
            new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:" + getPackageName()))));

        View.OnClickListener checkAdb = v -> {
            mAdbPageOpen = true;
            mAdbPairingStarted = false;
            // Pairing is only needed if connecting with what is already paired fails;
            // the page starts it when the check comes back without a connection.
            AdbLink.get().check(this);
            refresh(true);
        };
        findViewById(R.id.kit_adb_row_set_up).setOnClickListener(checkAdb);
        findViewById(R.id.kit_adb_retry).setOnClickListener(checkAdb);
        findViewById(R.id.kit_adb_open_about).setOnClickListener(v -> openSettings(new Intent(Settings.ACTION_DEVICE_INFO_SETTINGS)));
        findViewById(R.id.kit_adb_open_developer).setOnClickListener(v ->
            // The extra makes Settings scroll to the entry, where it understands it.
            openSettings(new Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS)
                .putExtra(":settings:fragment_args_key", "toggle_adb_wireless")));
        findViewById(R.id.kit_adb_allow_notifications).setOnClickListener(v -> openSettings(
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                ? new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, getPackageName())
                : new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + getPackageName()))));
        findViewById(R.id.kit_adb_pair).setOnClickListener(v -> {
            EditText code = findViewById(R.id.kit_adb_code);
            if (code.getText().length() > 0) {
                AdbLink.get().submitCode(this, code.getText().toString());
                code.setText("");
            }
        });
        findViewById(R.id.kit_adb_close).setOnClickListener(v -> {
            mAdbPageOpen = false;
            if (AdbLink.get().pairing()) PairingService.stop(this);
            refresh(true);
        });

        findViewById(R.id.kit_sign_in_open).setOnClickListener(v -> {
            SignIn signIn = SignIn.current();
            if (signIn != null && signIn.page() != null) openPage(signIn.page());
        });
        findViewById(R.id.kit_sign_in_submit).setOnClickListener(v -> {
            EditText code = findViewById(R.id.kit_sign_in_code);
            SignIn signIn = SignIn.current();
            if (signIn != null && code.getText().length() > 0) {
                signIn.submitCode(code.getText().toString());
                code.setText("");
            }
        });
        // The sign-in runs in a terminal session, so the terminal shows it as it is.
        findViewById(R.id.kit_sign_in_terminal).setOnClickListener(v -> startActivity(new Intent(this, TermuxActivity.class)));
        View.OnClickListener leaveSignIn = v -> {
            SignIn signIn = SignIn.current();
            if (signIn != null) signIn.end();
            refresh(true);
        };
        findViewById(R.id.kit_sign_in_cancel).setOnClickListener(leaveSignIn);
        findViewById(R.id.kit_sign_in_done).setOnClickListener(leaveSignIn);
        findViewById(R.id.kit_sign_in_retry).setOnClickListener(v -> {
            SignIn signIn = SignIn.current();
            if (signIn != null) startSignIn(signIn.agent);
        });

        // Nothing can run before the bootstrap packages are unpacked. This shows its own
        // progress, and its own dialog if it fails.
        KitBridge.ensureBootstrapInstalled(this, () -> {
            mBootstrapReady = true;
            SetupService.restoreInterrupted(this);
            new Thread(() -> KitApi.install(getApplicationContext()), "kit-api-install").start();
            if (inFront()) AdbLink.get().check(this);
            refresh(true);
        });
    }

    @Override
    protected void onStart() {
        super.onStart();
        sVisible = true;
        refresh(true);
        mHandler.postDelayed(mRefresh, REFRESH_INTERVAL_MS);
    }

    @Override
    protected void onResume() {
        super.onResume();
        mResumed = true;
        // The port of wireless debugging changes; looking again gets the connection back.
        // Only while this screen is really in front, which it is not behind the lock
        // screen: Android gives an app in the background no network, not even to
        // itself, and adb would hang.
        if (mBootstrapReady && inFront()) {
            AdbLink.get().check(this);
            // "On" without the service: it was lost somehow. This screen being in front
            // is a moment when starting it is allowed.
            AgentService.resume(this);
        }
    }

    @Override
    protected void onPause() {
        super.onPause();
        mResumed = false;
    }

    @Override
    protected void onStop() {
        super.onStop();
        sVisible = false;
        mHandler.removeCallbacks(mRefresh);
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        if (mTerminalConnection != null) unbindService(mTerminalConnection);
    }

    private boolean inFront() {
        KeyguardManager keyguard = (KeyguardManager) getSystemService(KEYGUARD_SERVICE);
        return mResumed && !keyguard.isKeyguardLocked();
    }

    /** Draws the current state, unless nothing has changed since the last time. */
    private void refresh(boolean force) {
        SetupState state = SetupState.get();
        if (!force && state.version() == mDrawnVersion) return;
        Snapshot s = state.snapshot();
        mDrawnVersion = s.version;
        mDrawnAdbVersion = AdbLink.get().version();
        mDrawnAgentsVersion = AgentService.version();

        boolean waiting = s.phase == Phase.WAITING || s.phase == Phase.RECEIVING;
        // A sign-in can only be started from home, so it is what home gives way to.
        SignIn signIn = s.phase == Phase.IDLE ? SignIn.current() : null;
        boolean adb = s.phase == Phase.IDLE && signIn == null && mAdbPageOpen;
        boolean home = s.phase == Phase.IDLE && signIn == null && !adb;
        mHome.setVisibility(home ? View.VISIBLE : View.GONE);
        mWaiting.setVisibility(waiting ? View.VISIBLE : View.GONE);
        mSignIn.setVisibility(signIn != null ? View.VISIBLE : View.GONE);
        mAdb.setVisibility(adb ? View.VISIBLE : View.GONE);
        mProgress.setVisibility(s.phase != Phase.IDLE && !waiting ? View.VISIBLE : View.GONE);

        if (signIn != null) drawSignIn(signIn);
        else if (adb) drawAdb();
        else if (home) drawHome();
        else if (waiting) drawWaiting(s);
        else drawProgress(s);
    }

    private void drawHome() {
        boolean anyInstalled = false;
        for (Agent agent : Agent.values()) {
            View row = mAgentRows.get(agent);
            CheckBox check = row.findViewById(R.id.kit_agent_check);
            TextView status = row.findViewById(R.id.kit_agent_status);
            TextView signIn = row.findViewById(R.id.kit_agent_sign_in);
            // An agent that is signed in gets the button only if its command can sign in
            // again; the other kind would start straight into its normal screen.
            boolean signedIn = agent.installed() && agent.signedIn();
            signIn.setVisibility(agent.installed() && (!signedIn || agent.signInCommandEnds()) ? View.VISIBLE : View.GONE);
            signIn.setText(signedIn ? R.string.kit_action_sign_in_again : R.string.kit_action_sign_in);
            signIn.setEnabled(mBootstrapReady);
            if (agent.installed()) {
                anyInstalled = true;
                String version = agent.version();
                status.setText(getString(R.string.kit_agent_status,
                    version == null ? getString(R.string.kit_agent_installed) : getString(R.string.kit_agent_installed_version, version),
                    getString(signedIn ? R.string.kit_agent_signed_in : R.string.kit_agent_not_signed_in)));
                check.setChecked(true);
                check.setEnabled(false);
            } else if (!agent.supported()) {
                status.setText(R.string.kit_agent_unsupported);
                check.setChecked(false);
                check.setEnabled(false);
            } else {
                status.setText(agent.about);
                check.setEnabled(true);
            }
        }

        ((TextView) findViewById(R.id.kit_intro)).setText(!mBootstrapReady ? R.string.kit_preparing
            : anyInstalled ? R.string.kit_intro_installed : R.string.kit_intro);
        boolean anyInstallable = false;
        for (Agent agent : Agent.values()) anyInstallable |= agent.supported() && !agent.installed();
        View install = findViewById(R.id.kit_install);
        install.setVisibility(anyInstallable ? View.VISIBLE : View.GONE);
        install.setEnabled(mBootstrapReady && !chosenAgents().isEmpty());

        // The connection row: once adb is there, which the setup's tools step installs.
        AdbLink.Phase link = AdbLink.get().phase();
        findViewById(R.id.kit_adb_row).setVisibility(mBootstrapReady && Adb.installed() ? View.VISIBLE : View.GONE);
        ((TextView) findViewById(R.id.kit_adb_row_text)).setText(
            link == AdbLink.Phase.CONNECTED ? R.string.kit_adb_row_connected
                : link == AdbLink.Phase.CHECKING || link == AdbLink.Phase.UNKNOWN ? R.string.kit_adb_row_checking
                : R.string.kit_adb_row_disconnected);
        findViewById(R.id.kit_adb_row_set_up).setVisibility(
            link == AdbLink.Phase.CONNECTED || link == AdbLink.Phase.CHECKING || link == AdbLink.Phase.UNKNOWN ? View.GONE : View.VISIBLE);

        drawAgents();

        // There is something to import only if Termux is on this phone.
        boolean hasTermux = getPackageManager().getLaunchIntentForPackage(TERMUX_PACKAGE) != null;
        findViewById(R.id.kit_import_offer).setVisibility(hasTermux ? View.VISIBLE : View.GONE);
        findViewById(R.id.kit_import).setEnabled(mBootstrapReady);
        findViewById(R.id.kit_terminal).setEnabled(mBootstrapReady);
    }

    /** The agents that are ticked and not installed yet. */
    private List<Agent> chosenAgents() {
        List<Agent> chosen = new ArrayList<>();
        for (Agent agent : Agent.values()) {
            CheckBox check = mAgentRows.get(agent).findViewById(R.id.kit_agent_check);
            if (check.isChecked() && agent.supported() && !agent.installed()) chosen.add(agent);
        }
        return chosen;
    }

    /**
     * Starts the agent's sign-in command and shows the sign-in group. The command runs in
     * a session of the terminal service, which is bound on the first use.
     */
    private void startSignIn(Agent agent) {
        if (mTerminalService == null) {
            Intent service = new Intent(this, TermuxService.class);
            // Started as well as bound, as the terminal does it, so that the command goes
            // on while this screen is behind the browser.
            startService(service);
            mTerminalConnection = new ServiceConnection() {
                @Override
                public void onServiceConnected(ComponentName name, IBinder binder) {
                    mTerminalService = KitBridge.serviceFrom(binder);
                    startSignIn(agent);
                }

                @Override
                public void onServiceDisconnected(ComponentName name) {
                    mTerminalService = null;
                }
            };
            if (!bindService(service, mTerminalConnection, 0)) {
                mTerminalConnection = null;
                Toast.makeText(this, R.string.kit_sign_in_no_start, Toast.LENGTH_LONG).show();
            }
            return;
        }
        if (SignIn.start(mTerminalService, agent) == null) {
            Toast.makeText(this, R.string.kit_sign_in_no_start, Toast.LENGTH_LONG).show();
        }
        mDrawnSaid = null;
        ((EditText) findViewById(R.id.kit_sign_in_code)).setText("");
        refresh(true);
    }

    private void drawSignIn(SignIn signIn) {
        signIn.update();
        SignIn.State state = signIn.state();
        boolean going = state == SignIn.State.STARTING || state == SignIn.State.WAITING;
        String agent = getString(signIn.agent.title);

        ((TextView) findViewById(R.id.kit_sign_in_title)).setText(getString(R.string.kit_sign_in_title, agent));
        findViewById(R.id.kit_sign_in_going).setVisibility(going ? View.VISIBLE : View.GONE);
        ((TextView) findViewById(R.id.kit_sign_in_status)).setText(
            state == SignIn.State.STARTING ? R.string.kit_sign_in_starting : R.string.kit_sign_in_waiting);
        findViewById(R.id.kit_sign_in_open).setEnabled(signIn.page() != null);
        // Opened once, as soon as the address is known; the button is for opening it again.
        if (going && sVisible && signIn.takePageToOpen()) openPage(signIn.page());

        TextView result = findViewById(R.id.kit_sign_in_result);
        result.setVisibility(going ? View.GONE : View.VISIBLE);
        result.setText(state == SignIn.State.SUCCEEDED ? getString(R.string.kit_sign_in_succeeded, agent)
            : getString(R.string.kit_sign_in_failed));

        // The command's own words, where they tell the user something this screen does
        // not: why it gave up, or what it made of a code. While it merely waits, they
        // would only repeat the steps above.
        String said = !signIn.agent.signInOutputIsLines() ? ""
            : state == SignIn.State.FAILED ? signIn.lastLines(FAILURE_LINES)
            : going && signIn.codeSubmitted() ? signIn.lastLines(CODE_REPLY_LINES) : "";
        TextView saidView = findViewById(R.id.kit_sign_in_said);
        saidView.setVisibility(said.isEmpty() ? View.GONE : View.VISIBLE);
        if (!said.equals(mDrawnSaid)) {
            saidView.setText(said);
            mDrawnSaid = said;
        }

        findViewById(R.id.kit_sign_in_done).setVisibility(state == SignIn.State.SUCCEEDED ? View.VISIBLE : View.GONE);
        findViewById(R.id.kit_sign_in_retry).setVisibility(state == SignIn.State.FAILED ? View.VISIBLE : View.GONE);
        findViewById(R.id.kit_sign_in_terminal).setVisibility(going ? View.VISIBLE : View.GONE);
        findViewById(R.id.kit_sign_in_cancel).setVisibility(state == SignIn.State.SUCCEEDED ? View.GONE : View.VISIBLE);
    }

    /** The remote-control block on the first screen: the switch, and how the agents are doing. */
    private void drawAgents() {
        boolean possible = mBootstrapReady && Agent.CLAUDE.installed();
        findViewById(R.id.kit_agents_block).setVisibility(possible ? View.VISIBLE : View.GONE);
        if (!possible) return;

        boolean on = AgentService.enabled(this);
        boolean signedIn = Agent.CLAUDE.signedIn();
        ((TextView) findViewById(R.id.kit_agents_text)).setText(
            on ? R.string.kit_agents_on : signedIn ? R.string.kit_agents_off : R.string.kit_agents_need_sign_in);
        TextView toggle = findViewById(R.id.kit_agents_toggle);
        toggle.setText(on ? R.string.kit_action_agents_stop : R.string.kit_action_agents_start);
        toggle.setVisibility(on || signedIn ? View.VISIBLE : View.GONE);
        findViewById(R.id.kit_agents_agy).setVisibility(Agent.AGY.installed() && Agent.AGY.signedIn() ? View.VISIBLE : View.GONE);

        StringBuilder lines = new StringBuilder(), said = new StringBuilder();
        Agent linked = null;
        if (on) {
            for (AgentService.Status status : AgentService.statuses()) {
                int state;
                switch (status.state) {
                    case RUNNING: state = R.string.kit_agents_running; break;
                    case RESTARTING: state = R.string.kit_agents_restarting; break;
                    case GAVE_UP: state = R.string.kit_agents_gave_up; break;
                    default: state = R.string.kit_agents_starting; break;
                }
                if (lines.length() > 0) lines.append('\n');
                lines.append(getString(R.string.kit_agents_line, getString(status.agent.title), getString(state)));
                if (!status.said.isEmpty()) {
                    if (said.length() > 0) said.append("\n\n");
                    said.append(status.said);
                }
                if (status.link != null) linked = status.agent;
            }
        }
        TextView statusView = findViewById(R.id.kit_agents_status);
        statusView.setVisibility(lines.length() > 0 ? View.VISIBLE : View.GONE);
        statusView.setText(lines);
        // What is on the agents' terminals: who is connected, or why one keeps ending.
        TextView saidView = findViewById(R.id.kit_agents_said);
        saidView.setVisibility(said.length() > 0 ? View.VISIBLE : View.GONE);
        if (!said.toString().contentEquals(saidView.getText())) saidView.setText(said);
        TextView link = findViewById(R.id.kit_agents_link);
        link.setVisibility(linked != null ? View.VISIBLE : View.GONE);
        if (linked != null) link.setText(getString(R.string.kit_action_agents_link, getString(linked.title)));

        // Android stops apps in the background unless they are exempt from battery
        // restrictions; a service that is meant to stay needs the exemption.
        boolean exempt = Build.VERSION.SDK_INT < Build.VERSION_CODES.M
            || ((PowerManager) getSystemService(POWER_SERVICE)).isIgnoringBatteryOptimizations(getPackageName());
        findViewById(R.id.kit_agents_battery).setVisibility(on && !exempt ? View.VISIBLE : View.GONE);
    }

    /**
     * The pairing page. It opens with a check; if that leaves no connection, the pairing
     * starts by itself, and the page follows it until the phone is connected.
     */
    private void drawAdb() {
        AdbLink link = AdbLink.get();
        AdbLink.Phase phase = link.phase();
        if (phase == AdbLink.Phase.DISCONNECTED && !mAdbPairingStarted) {
            // Once per visit: a pairing that ends without a connection is not begun again
            // behind the user's back; the page then says why and offers to try again.
            mAdbPairingStarted = true;
            link.startPairing(this);
            PairingService.start(this);
            phase = link.phase();
        }
        boolean connected = phase == AdbLink.Phase.CONNECTED;
        boolean stopped = phase == AdbLink.Phase.DISCONNECTED;
        boolean busy = !connected && !stopped;

        findViewById(R.id.kit_adb_steps).setVisibility(connected || phase == AdbLink.Phase.CHECKING ? View.GONE : View.VISIBLE);
        boolean developer = Settings.Global.getInt(getContentResolver(), Settings.Global.DEVELOPMENT_SETTINGS_ENABLED, 0) != 0;
        findViewById(R.id.kit_adb_developer).setVisibility(developer ? View.GONE : View.VISIBLE);
        findViewById(R.id.kit_adb_notifications).setVisibility(
            NotificationManagerCompat.from(this).areNotificationsEnabled() ? View.GONE : View.VISIBLE);

        findViewById(R.id.kit_adb_spinner).setVisibility(busy ? View.VISIBLE : View.GONE);
        int status;
        switch (phase) {
            case CONNECTED: status = R.string.kit_adb_connected; break;
            case DISCONNECTED: status = R.string.kit_adb_disconnected; break;
            case CHECKING: status = R.string.kit_adb_checking; break;
            case CODE_WANTED: status = R.string.kit_adb_code_wanted; break;
            case PAIRING: status = R.string.kit_adb_pairing; break;
            case CONNECTING: status = R.string.kit_adb_connecting; break;
            default: status = R.string.kit_adb_searching; break;
        }
        ((TextView) findViewById(R.id.kit_adb_status)).setText(status);

        // What adb said about the last attempt. An empty problem means that wireless
        // debugging was not found at all.
        String problem = link.problem();
        TextView problemView = findViewById(R.id.kit_adb_problem);
        problemView.setVisibility(problem == null || connected ? View.GONE : View.VISIBLE);
        if (problem != null) problemView.setText(problem.isEmpty() ? getString(R.string.kit_adb_not_found) : problem);

        findViewById(R.id.kit_adb_code_group).setVisibility(
            phase == AdbLink.Phase.SEARCHING || phase == AdbLink.Phase.CODE_WANTED ? View.VISIBLE : View.GONE);
        findViewById(R.id.kit_adb_pair).setEnabled(phase == AdbLink.Phase.CODE_WANTED);
        findViewById(R.id.kit_adb_retry).setVisibility(stopped ? View.VISIBLE : View.GONE);
        ((TextView) findViewById(R.id.kit_adb_close)).setText(connected ? R.string.kit_action_done : R.string.kit_action_cancel);
    }

    private void openSettings(Intent intent) {
        try {
            startActivity(intent);
        } catch (ActivityNotFoundException e) {
            startActivity(new Intent(Settings.ACTION_SETTINGS));
        }
    }

    private void openPage(String address) {
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(address)));
        } catch (ActivityNotFoundException e) {
            Toast.makeText(this, R.string.kit_sign_in_no_browser, Toast.LENGTH_LONG).show();
        }
    }

    private void drawWaiting(Snapshot s) {
        boolean receiving = s.phase == Phase.RECEIVING;
        ((TextView) findViewById(R.id.kit_command)).setText(s.importCommand);
        ((TextView) findViewById(R.id.kit_waiting_status)).setText(!receiving ? getString(R.string.kit_import_waiting)
            : getString(R.string.kit_import_receiving, Formatter.formatShortFileSize(this, s.receivedBytes)));
        // Once the data is arriving, the command has done its job and stopping would
        // leave half a copy behind.
        findViewById(R.id.kit_command_actions).setVisibility(receiving ? View.GONE : View.VISIBLE);
        findViewById(R.id.kit_cancel).setVisibility(receiving ? View.GONE : View.VISIBLE);
    }

    private void drawProgress(Snapshot s) {
        boolean failed = s.phase == Phase.FAILED;
        boolean done = s.phase == Phase.DONE;

        ((TextView) findViewById(R.id.kit_progress_title)).setText(
            failed ? R.string.kit_progress_title_failed
                : done ? R.string.kit_progress_title_done
                : s.isImport ? R.string.kit_progress_title_import : R.string.kit_progress_title_install);
        findViewById(R.id.kit_progress_note).setVisibility(failed || done ? View.GONE : View.VISIBLE);

        drawSteps(s.steps);

        findViewById(R.id.kit_error).setVisibility(failed ? View.VISIBLE : View.GONE);
        if (failed) {
            ((TextView) findViewById(R.id.kit_error_message)).setText(errorMessage(s.errorCode));
            TextView details = findViewById(R.id.kit_error_details);
            boolean hasDetails = s.errorDetails != null && !s.errorDetails.isEmpty();
            details.setVisibility(hasDetails ? View.VISIBLE : View.GONE);
            details.setText(s.errorDetails);
        }
        findViewById(R.id.kit_continue).setVisibility(done ? View.VISIBLE : View.GONE);

        boolean hasLog = !s.log.isEmpty();
        TextView toggle = findViewById(R.id.kit_log_toggle);
        toggle.setVisibility(hasLog ? View.VISIBLE : View.GONE);
        toggle.setText(mLogShown ? R.string.kit_action_hide_log : R.string.kit_action_show_log);
        TextView log = findViewById(R.id.kit_log);
        log.setVisibility(hasLog && mLogShown ? View.VISIBLE : View.GONE);
        if (mLogShown) log.setText(s.log);
    }

    private void drawSteps(List<StepView> steps) {
        ViewGroup container = findViewById(R.id.kit_steps);
        boolean sameSteps = mDrawnSteps != null && mDrawnSteps.size() == steps.size();
        for (int i = 0; sameSteps && i < steps.size(); i++) sameSteps = mDrawnSteps.get(i).step == steps.get(i).step;
        if (!sameSteps) {
            container.removeAllViews();
            mStepRows.clear();
            for (StepView step : steps) {
                View row = LayoutInflater.from(this).inflate(R.layout.item_kit_step, container, false);
                ((TextView) row.findViewById(R.id.kit_step_title)).setText(step.step.title);
                container.addView(row);
                mStepRows.add(row);
            }
        }
        mDrawnSteps = steps;

        for (int i = 0; i < steps.size(); i++) {
            StepView step = steps.get(i);
            View row = mStepRows.get(i);
            boolean running = step.state == StepState.RUNNING;

            row.findViewById(R.id.kit_step_spinner).setVisibility(running ? View.VISIBLE : View.INVISIBLE);
            TextView mark = row.findViewById(R.id.kit_step_mark);
            mark.setVisibility(running ? View.INVISIBLE : View.VISIBLE);
            switch (step.state) {
                case DONE:
                    mark.setText("✓");
                    mark.setTextColor(ContextCompat.getColor(this, R.color.kit_ok));
                    break;
                case FAILED:
                    mark.setText("✕");
                    mark.setTextColor(ContextCompat.getColor(this, R.color.kit_error));
                    break;
                default:
                    mark.setText("·");
                    mark.setTextColor(((TextView) row.findViewById(R.id.kit_step_headline)).getCurrentTextColor());
                    break;
            }
            row.findViewById(R.id.kit_step_title).setAlpha(step.state == StepState.PENDING ? 0.6f : 1f);

            TextView headline = row.findViewById(R.id.kit_step_headline);
            boolean hasHeadline = running && !step.headline.isEmpty();
            headline.setVisibility(hasHeadline ? View.VISIBLE : View.GONE);
            headline.setText(step.headline);

            ProgressBar percent = row.findViewById(R.id.kit_step_percent);
            percent.setVisibility(running && step.percent >= 0 ? View.VISIBLE : View.GONE);
            if (step.percent >= 0) percent.setProgress(step.percent);
        }
    }

    /** The sentence for an error code; see the kit_error_ strings. */
    private String errorMessage(String code) {
        int id = code == null ? 0 : getResources().getIdentifier("kit_error_" + code, "string", getPackageName());
        return getString(id != 0 ? id : R.string.kit_error_step);
    }

    /**
     * The log grows at the bottom of the page, so without this the visible part stops
     * changing as soon as it fills the screen and the setup looks stuck. While the user is
     * at the end of the page, stay there as new lines arrive; once they scroll up to read,
     * leave the page alone until they come back down.
     */
    private void followLog() {
        ScrollView scroll = findViewById(R.id.kit_scroll);
        View page = scroll.getChildAt(0);
        int slop = Math.round(24 * getResources().getDisplayMetrics().density);
        page.addOnLayoutChangeListener((v, left, top, right, bottom, ol, ot, or, ob) -> {
            if (mLogShown && mFollowLog) scroll.scrollTo(0, Math.max(0, page.getHeight() - scroll.getHeight()));
        });
        scroll.getViewTreeObserver().addOnScrollChangedListener(() -> {
            if (mLogShown) mFollowLog = page.getHeight() - scroll.getHeight() - scroll.getScrollY() <= slop;
        });
    }

    /** Keeps the column readable on a tablet or an unfolded phone. */
    private void limitContentWidth() {
        View content = findViewById(R.id.kit_content);
        int max = Math.round(MAX_CONTENT_WIDTH_DP * getResources().getDisplayMetrics().density);
        ((View) content.getParent()).addOnLayoutChangeListener((v, left, top, right, bottom, ol, ot, or, ob) -> {
            int width = right - left > max ? max : FrameLayout.LayoutParams.MATCH_PARENT;
            ViewGroup.LayoutParams params = content.getLayoutParams();
            if (params.width != width) {
                params.width = width;
                content.post(() -> content.setLayoutParams(params));
            }
        });
    }

}
