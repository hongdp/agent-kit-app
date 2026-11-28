package com.tagkit.kit;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.format.Formatter;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.CheckBox;
import android.widget.FrameLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;

import com.tagkit.R;
import com.tagkit.app.KitBootstrap;
import com.tagkit.app.TermuxActivity;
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
 * {@link SetupState}, in one of three groups of views:
 * <ul>
 * <li>home: what is installed, what can be installed, and the way into the terminal</li>
 * <li>waiting: the command to paste into Termux, until its data has arrived</li>
 * <li>progress: the steps, and the error or the confirmation at the end</li>
 * </ul>
 */
public final class KitActivity extends AppCompatActivity {

    private static final String TERMUX_PACKAGE = "com.termux";
    private static final int REFRESH_INTERVAL_MS = 200;
    private static final int MAX_CONTENT_WIDTH_DP = 560;

    private static volatile boolean sVisible;

    /** Whether the user is looking at this screen, so the service need not notify. */
    static boolean isVisible() {
        return sVisible;
    }

    private final Handler mHandler = new Handler(Looper.getMainLooper());
    private final Runnable mRefresh = new Runnable() {
        @Override
        public void run() {
            refresh(false);
            mHandler.postDelayed(this, REFRESH_INTERVAL_MS);
        }
    };

    private boolean mBootstrapReady;
    private long mDrawnVersion = -1;
    private boolean mLogShown;
    /** Whether the page keeps the newest log line in view; off while the user has scrolled up to read. */
    private boolean mFollowLog;

    private View mHome, mWaiting, mProgress;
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
        limitContentWidth();

        ViewGroup agents = findViewById(R.id.kit_agents);
        for (Agent agent : Agent.values()) {
            View row = LayoutInflater.from(this).inflate(R.layout.item_kit_agent, agents, false);
            CheckBox check = row.findViewById(R.id.kit_agent_check);
            check.setText(agent.title);
            // Claude Code is the one the Claude app can drive remotely, so it is the suggestion.
            check.setChecked(agent == Agent.CLAUDE && agent.supported() && !agent.installed());
            check.setOnClickListener(v -> drawHome());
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

        // Nothing can run before the bootstrap packages are unpacked. This shows its own
        // progress, and its own dialog if it fails.
        KitBootstrap.ensureInstalled(this, () -> {
            mBootstrapReady = true;
            SetupService.restoreInterrupted(this);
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
    protected void onStop() {
        super.onStop();
        sVisible = false;
        mHandler.removeCallbacks(mRefresh);
    }

    /** Draws the current state, unless nothing has changed since the last time. */
    private void refresh(boolean force) {
        SetupState state = SetupState.get();
        if (!force && state.version() == mDrawnVersion) return;
        Snapshot s = state.snapshot();
        mDrawnVersion = s.version;

        boolean waiting = s.phase == Phase.WAITING || s.phase == Phase.RECEIVING;
        boolean home = s.phase == Phase.IDLE;
        mHome.setVisibility(home ? View.VISIBLE : View.GONE);
        mWaiting.setVisibility(waiting ? View.VISIBLE : View.GONE);
        mProgress.setVisibility(!home && !waiting ? View.VISIBLE : View.GONE);

        if (home) drawHome();
        else if (waiting) drawWaiting(s);
        else drawProgress(s);
    }

    private void drawHome() {
        boolean anyInstalled = false;
        for (Agent agent : Agent.values()) {
            View row = mAgentRows.get(agent);
            CheckBox check = row.findViewById(R.id.kit_agent_check);
            TextView status = row.findViewById(R.id.kit_agent_status);
            if (agent.installed()) {
                anyInstalled = true;
                String version = agent.version();
                status.setText(version == null ? getString(R.string.kit_agent_installed)
                    : getString(R.string.kit_agent_installed_version, version));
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
        findViewById(R.id.kit_next).setVisibility(anyInstalled ? View.VISIBLE : View.GONE);

        boolean anyInstallable = false;
        for (Agent agent : Agent.values()) anyInstallable |= agent.supported() && !agent.installed();
        View install = findViewById(R.id.kit_install);
        install.setVisibility(anyInstallable ? View.VISIBLE : View.GONE);
        install.setEnabled(mBootstrapReady && !chosenAgents().isEmpty());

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
