package com.tagkit.kit;

import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.res.AssetManager;
import android.os.Build;
import android.os.IBinder;
import android.os.PowerManager;
import android.text.TextUtils;
import android.text.format.Formatter;

import androidx.annotation.Nullable;
import androidx.core.app.NotificationCompat;
import androidx.core.content.ContextCompat;

import com.tagkit.R;
import com.tagkit.shared.logger.Logger;
import com.tagkit.shared.notification.NotificationUtils;
import com.tagkit.shared.termux.TermuxConstants;
import com.tagkit.shared.termux.shell.command.environment.TermuxShellEnvironment;

import java.io.BufferedWriter;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.FileWriter;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;

/**
 * Carries out the first-run setup: runs the scripts from fork/assets/tagkit one step at a
 * time and, for an import, receives the data from Termux first.
 *
 * It is a foreground service so that a setup of several minutes goes on when the user
 * leaves the screen. Progress goes to {@link SetupState}; the screen is {@link KitActivity}.
 *
 * Nothing here can be cancelled once packages are being installed, because stopping apt
 * half way leaves more to repair than letting it finish. If the process is killed anyway,
 * what was running is remembered and the screen offers to continue; every step can be run
 * again.
 */
public final class SetupService extends Service {

    private static final String LOG_TAG = "SetupService";

    private static final String ACTION_INSTALL = "com.tagkit.kit.action.INSTALL";
    private static final String ACTION_IMPORT = "com.tagkit.kit.action.IMPORT";
    private static final String ACTION_RETRY = "com.tagkit.kit.action.RETRY";
    private static final String EXTRA_AGENTS = "agents";

    private static final String NOTIFICATION_CHANNEL_ID = "tagkit_setup";
    private static final int NOTIFICATION_ID_RUNNING = 1340;
    private static final int NOTIFICATION_ID_RESULT = 1341;

    /** Remembers an unfinished setup across a process death: "import" or "install:CLAUDE,AGY". */
    private static final String PREFERENCES = "tagkit_setup";
    private static final String PREFERENCE_PENDING = "pending";
    private static final String PENDING_IMPORT = "import";
    private static final String PENDING_INSTALL = "install:";

    /** Error codes that come from here and not from a script's "@@error" line. */
    static final String ERROR_STEP = "step";
    static final String ERROR_SPACE = "space";
    static final String ERROR_TRANSFER = "transfer";
    static final String ERROR_INTERRUPTED = "interrupted";
    static final String ERROR_INTERNAL = "internal";

    /** Free storage to ask for when no agent is being installed. */
    private static final long BASE_BYTES_NEEDED = 300L << 20;
    private static final long WAKE_LOCK_TIMEOUT_MS = 60 * 60_000L;
    private static final String CANCELLED = "\u0000cancelled";

    private static volatile boolean sWorking;
    private static volatile boolean sCancelled;
    private static volatile ImportReceiver sReceiver;

    /** Installs the packages the agents need, then the given agents. */
    static void install(Context context, Collection<Agent> agents) {
        ArrayList<String> names = new ArrayList<>();
        for (Agent agent : agents) names.add(agent.name());
        ContextCompat.startForegroundService(context, new Intent(context, SetupService.class)
            .setAction(ACTION_INSTALL).putStringArrayListExtra(EXTRA_AGENTS, names));
    }

    static void importFromTermux(Context context) {
        ContextCompat.startForegroundService(context, new Intent(context, SetupService.class).setAction(ACTION_IMPORT));
    }

    /** Continues a failed or interrupted setup from the first step that has not succeeded. */
    static void retry(Context context) {
        ContextCompat.startForegroundService(context, new Intent(context, SetupService.class).setAction(ACTION_RETRY));
    }

    /** Stops waiting for Termux. Has no effect once the data has started to arrive. */
    static void cancelImport() {
        sCancelled = true;
        ImportReceiver receiver = sReceiver;
        if (receiver != null) receiver.close();
    }

    /** The user is done looking at a finished or failed setup. */
    static void dismiss(Context context) {
        if (sWorking) return;
        setPending(context, null);
        SetupState.get().reset();
        NotificationUtils.getNotificationManager(context).cancel(NOTIFICATION_ID_RESULT);
    }

    /**
     * If the process died during a setup, puts the setup back on screen as failed, with
     * the steps that are known to be done marked so, for the user to continue.
     */
    static void restoreInterrupted(Context context) {
        SetupState state = SetupState.get();
        if (sWorking || state.phase() != SetupState.Phase.IDLE) return;
        String pending = context.getSharedPreferences(PREFERENCES, MODE_PRIVATE).getString(PREFERENCE_PENDING, null);
        if (pending == null) return;

        if (pending.equals(PENDING_IMPORT)) {
            if (!receivedImportData()) {
                // the data never arrived, so there is nothing to continue
                setPending(context, null);
                return;
            }
            state.begin(importSteps(), true);
            state.markDone(SetupStep.RECEIVE);
        } else if (pending.startsWith(PENDING_INSTALL)) {
            state.begin(installSteps(parseAgents(Arrays.asList(pending.substring(PENDING_INSTALL.length()).split(",")))), false);
        } else {
            setPending(context, null);
            return;
        }
        state.fail(ERROR_INTERRUPTED, "");
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent == null ? null : intent.getAction();
        SetupState state = SetupState.get();

        // A service started with startForegroundService must go to the foreground even if
        // it turns out there is nothing to do.
        NotificationUtils.setupNotificationChannel(this, NOTIFICATION_CHANNEL_ID,
            getString(R.string.kit_notification_channel), NotificationManager.IMPORTANCE_LOW);
        startForeground(NOTIFICATION_ID_RUNNING, buildNotification(getString(R.string.kit_notification_running), true).build());

        boolean start = false;
        synchronized (SetupService.class) {
            if (!sWorking && action != null) {
                switch (action) {
                    case ACTION_INSTALL:
                        List<Agent> agents = parseAgents(intent.getStringArrayListExtra(EXTRA_AGENTS));
                        state.begin(installSteps(agents), false);
                        ArrayList<String> names = new ArrayList<>();
                        for (Agent agent : agents) names.add(agent.name());
                        setPending(this, PENDING_INSTALL + TextUtils.join(",", names));
                        start = true;
                        break;
                    case ACTION_IMPORT:
                        state.begin(importSteps(), true);
                        setPending(this, PENDING_IMPORT);
                        start = true;
                        break;
                    case ACTION_RETRY:
                        start = state.phase() == SetupState.Phase.FAILED;
                        break;
                }
                if (start) sWorking = true;
            }
        }

        if (start) {
            sCancelled = false;
            NotificationUtils.getNotificationManager(this).cancel(NOTIFICATION_ID_RESULT);
            boolean continuing = ACTION_RETRY.equals(action);
            new Thread(() -> work(continuing), "tagkit-setup").start();
        } else if (!sWorking) {
            stopForeground(true);
            stopSelf();
        }
        return START_NOT_STICKY;
    }

    @Nullable
    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    private static List<SetupStep> installSteps(List<Agent> agents) {
        ArrayList<SetupStep> steps = new ArrayList<>(Arrays.asList(SetupStep.BASE, SetupStep.TOOLS));
        for (Agent agent : agents) steps.add(agent.step);
        return steps;
    }

    private static List<SetupStep> importSteps() {
        // BASE comes after the transfer so that the user deals with Termux first and can
        // then leave the rest alone.
        return Arrays.asList(SetupStep.RECEIVE, SetupStep.BASE, SetupStep.IMPORT);
    }

    private static List<Agent> parseAgents(@Nullable List<String> names) {
        ArrayList<Agent> agents = new ArrayList<>();
        if (names != null) {
            for (Agent agent : Agent.values()) {
                if (names.contains(agent.name())) agents.add(agent);
            }
        }
        return agents;
    }

    private static void setPending(Context context, @Nullable String value) {
        SharedPreferences.Editor editor = context.getSharedPreferences(PREFERENCES, MODE_PRIVATE).edit();
        if (value == null) editor.remove(PREFERENCE_PENDING); else editor.putString(PREFERENCE_PENDING, value);
        editor.apply();
    }

    /** The export script sends this folder first; import.sh removes it when it is done. */
    private static boolean receivedImportData() {
        return new File(TermuxConstants.TERMUX_HOME_DIR_PATH, ".tagkit-migrate/info.txt").exists();
    }

    private File kitDirectory() {
        return new File(getFilesDir(), "tagkit");
    }


    /** Runs on the worker thread until the setup is done, has failed or was cancelled. */
    private void work(boolean continuing) {
        SetupState state = SetupState.get();
        PowerManager.WakeLock wakeLock = ((PowerManager) getSystemService(POWER_SERVICE))
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "tagkit:setup");
        wakeLock.acquire(WAKE_LOCK_TIMEOUT_MS);
        BufferedWriter logFile = null;
        try {
            copyAssets("tagkit", kitDirectory());
            new File(TermuxConstants.TERMUX_HOME_DIR_PATH).mkdirs();
            new File(TermuxConstants.TERMUX_TMP_PREFIX_DIR_PATH).mkdirs();
            // The whole output, for looking into a failure afterwards; the screen keeps only the end.
            logFile = new BufferedWriter(new FileWriter(new File(kitDirectory(), "setup.log"), continuing));

            SetupState.Snapshot plan = state.snapshot();
            long needed = BASE_BYTES_NEEDED;
            for (Agent agent : Agent.values()) {
                for (SetupState.StepView view : plan.steps) {
                    if (view.step == agent.step && view.state != SetupState.StepState.DONE && !agent.installed())
                        needed += agent.bytesNeeded;
                }
            }
            long free = getFilesDir().getUsableSpace();
            if (free < needed) {
                state.fail(ERROR_SPACE, getString(R.string.kit_error_space_details,
                    Formatter.formatShortFileSize(this, free), Formatter.formatShortFileSize(this, needed)));
                return;
            }

            SetupStep step;
            while ((step = state.startNextStep()) != null) {
                notifyRunning(getString(step.title));
                String error = step == SetupStep.RECEIVE ? receive(logFile) : runScript(step, logFile);
                logFile.flush();
                if (CANCELLED.equals(error)) {
                    setPending(this, null);
                    state.reset();
                    return;
                }
                if (error != null) {
                    state.fail(error, null);
                    return;
                }
                state.stepDone();
            }
            setPending(this, null);
            state.done();
        } catch (Exception e) {
            Logger.logStackTraceWithMessage(LOG_TAG, "Setup failed unexpectedly", e);
            state.fail(ERROR_INTERNAL, e.toString());
        } finally {
            try {
                if (logFile != null) logFile.close();
            } catch (IOException e) {
                // the log is a convenience
            }
            if (wakeLock.isHeld()) wakeLock.release();
            sWorking = false;
            stopForeground(true);
            notifyResult(state.phase());
            stopSelf();
        }
    }

    /**
     * @return null on success, else an error code
     */
    private String runScript(SetupStep step, BufferedWriter logFile) throws IOException, InterruptedException {
        SetupState state = SetupState.get();
        ArrayList<String> command = new ArrayList<>();
        command.add(TermuxConstants.TERMUX_BIN_PREFIX_DIR_PATH + "/bash");
        command.add(new File(kitDirectory(), step.command[0]).getPath());
        command.addAll(Arrays.asList(step.command).subList(1, step.command.length));

        ProcessBuilder builder = new ProcessBuilder(command).redirectErrorStream(true)
            .directory(new File(TermuxConstants.TERMUX_HOME_DIR_PATH));
        builder.environment().clear();
        builder.environment().putAll(shellEnvironment());
        Process process = builder.start();
        // Nothing may wait for input: a question nobody can answer must fail, not hang.
        process.getOutputStream().close();

        OutputParser parser = new OutputParser(new OutputParser.Sink() {
            @Override public void headline(String text) { state.headline(text); }
            @Override public void line(String text) { log(logFile, text); }
            @Override public void progress(String text) {}
            @Override public void percent(int percent) { state.percent(percent); }
        });
        byte[] buffer = new byte[8192];
        try (InputStream in = process.getInputStream()) {
            int n;
            while ((n = in.read(buffer)) != -1) parser.feed(buffer, 0, n);
        }
        parser.finish();
        int status = process.waitFor();
        if (status == 0) return null;
        log(logFile, getString(step.title) + ": exit status " + status);
        return parser.errorCode() != null ? parser.errorCode() : ERROR_STEP;
    }

    /**
     * Waits for Termux and unpacks what it sends into the home directory.
     *
     * @return null on success, {@link #CANCELLED}, or an error code
     */
    private String receive(BufferedWriter logFile) throws IOException, InterruptedException {
        SetupState state = SetupState.get();
        List<String> unpack = Arrays.asList(TermuxConstants.TERMUX_BIN_PREFIX_DIR_PATH + "/tar",
            "-xpf", "-", "-C", TermuxConstants.TERMUX_HOME_DIR_PATH, "--no-same-owner");
        ImportReceiver receiver = new ImportReceiver(readAsset("tagkit/export-from-termux.sh"), unpack,
            shellEnvironment(), new File(TermuxConstants.TERMUX_HOME_DIR_PATH));
        receiver.open();
        sReceiver = receiver;
        try {
            if (sCancelled) return CANCELLED;
            state.waitingForImport(receiver.command());
            notifyRunning(getString(R.string.kit_import_waiting));
            boolean complete = receiver.receive(new ImportReceiver.Listener() {
                @Override public void receiving() {
                    state.receiving(0);
                    notifyRunning(getString(SetupStep.RECEIVE.title));
                }
                @Override public void progress(long bytes) { state.receiving(bytes); }
                @Override public void output(String line) { log(logFile, line); }
            });
            return complete && receivedImportData() ? null : ERROR_TRANSFER;
        } catch (IOException e) {
            if (sCancelled) return CANCELLED;
            log(logFile, e.toString());
            return ERROR_TRANSFER;
        } finally {
            sReceiver = null;
            receiver.close();
        }
    }

    private static void log(BufferedWriter logFile, String line) {
        SetupState.get().log(line);
        try {
            logFile.write(line);
            logFile.newLine();
        } catch (IOException e) {
            // the log is a convenience
        }
    }

    /** What a terminal session gets from the app; lib.sh adds what the login script would. */
    private HashMap<String, String> shellEnvironment() {
        HashMap<String, String> environment = new TermuxShellEnvironment().getEnvironment(this, false);
        environment.put("TERM", "dumb");
        return environment;
    }

    private byte[] readAsset(String path) throws IOException {
        try (InputStream in = getAssets().open(path)) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buffer = new byte[8192];
            int n;
            while ((n = in.read(buffer)) != -1) out.write(buffer, 0, n);
            return out.toByteArray();
        }
    }

    /** Copies an asset folder to storage, replacing older copies, so the scripts always match the app. */
    private void copyAssets(String path, File target) throws IOException {
        AssetManager assets = getAssets();
        String[] children = assets.list(path);
        if (children == null || children.length == 0) {
            try (OutputStream out = new FileOutputStream(target)) {
                out.write(readAsset(path));
            }
            return;
        }
        if (!target.isDirectory() && !target.mkdirs()) throw new IOException("cannot create " + target);
        for (String child : children) copyAssets(path + "/" + child, new File(target, child));
    }


    private void notifyRunning(String text) {
        NotificationUtils.getNotificationManager(this).notify(NOTIFICATION_ID_RUNNING, buildNotification(text, true).build());
    }

    /** Tells a user who has left the screen how it ended. */
    private void notifyResult(SetupState.Phase phase) {
        if (KitActivity.isVisible()) return;
        int text;
        if (phase == SetupState.Phase.DONE) text = R.string.kit_notification_done;
        else if (phase == SetupState.Phase.FAILED) text = R.string.kit_notification_failed;
        else return;
        NotificationUtils.getNotificationManager(this).notify(NOTIFICATION_ID_RESULT,
            buildNotification(getString(text), false).setAutoCancel(true).build());
    }

    private NotificationCompat.Builder buildNotification(String text, boolean ongoing) {
        int flags = PendingIntent.FLAG_UPDATE_CURRENT | (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M ? PendingIntent.FLAG_IMMUTABLE : 0);
        PendingIntent open = PendingIntent.getActivity(this, 0, new Intent(this, KitActivity.class), flags);
        return new NotificationCompat.Builder(this, NOTIFICATION_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_service_notification)
            .setContentTitle(getString(R.string.kit_notification_title))
            .setContentText(text)
            .setContentIntent(open)
            .setOngoing(ongoing)
            .setOnlyAlertOnce(true)
            .setPriority(NotificationCompat.PRIORITY_LOW);
    }

}
