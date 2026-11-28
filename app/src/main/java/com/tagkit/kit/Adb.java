package com.tagkit.kit;

import android.content.Context;

import com.tagkit.shared.termux.TermuxConstants;
import com.tagkit.shared.termux.shell.command.environment.TermuxShellEnvironment;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

/**
 * Runs the adb that the setup installs (the android-tools package), to connect this phone
 * to itself through wireless debugging. That connection is how the agents operate the
 * phone.
 *
 * The calls block for as long as adb takes; make them off the main thread.
 */
final class Adb {

    /**
     * The adb server's port. Not the default, 5037: Termux's adb uses that one, and a
     * second server on the same port ends the first. The bootstrap sets the same port for
     * terminal sessions in etc/profile.d/tagkit.sh.
     */
    private static final String SERVER_PORT = "5038";
    private static final String HOST = "127.0.0.1";
    private static final long TIMEOUT_MS = 20_000;
    /** How long to keep reading after the command has ended. */
    private static final long DRAIN_MS = 500;

    private Adb() {}

    /** Whether the setup has installed adb. */
    static boolean installed() {
        return executable().canExecute();
    }

    private static File executable() {
        return new File(TermuxConstants.TERMUX_BIN_PREFIX_DIR_PATH, "adb");
    }

    /** "adb pair" with the port and the six digits of the phone's pairing dialog. */
    static String pair(Context context, int port, String code) {
        return run(context, "pair", HOST + ":" + port, code);
    }

    /** "adb connect" to the port wireless debugging listens on. */
    static String connect(Context context, int port) {
        return run(context, "connect", HOST + ":" + port);
    }

    static String devices(Context context) {
        return run(context, "devices");
    }

    /**
     * @return what the command printed; if it could not be run or did not end in time,
     * a line that says so
     */
    private static String run(Context context, String... arguments) {
        List<String> command = new ArrayList<>();
        command.add(executable().getPath());
        command.addAll(Arrays.asList(arguments));
        ProcessBuilder builder = new ProcessBuilder(command).redirectErrorStream(true)
            .directory(new File(TermuxConstants.TERMUX_HOME_DIR_PATH));
        Map<String, String> environment = builder.environment();
        environment.clear();
        environment.putAll(new TermuxShellEnvironment().getEnvironment(context, false));
        environment.put("ANDROID_ADB_SERVER_PORT", SERVER_PORT);

        final Process process;
        try {
            process = builder.start();
            process.getOutputStream().close();
        } catch (IOException e) {
            return "adb could not be started: " + e.getMessage();
        }

        ByteArrayOutputStream output = new ByteArrayOutputStream();
        Thread reader = new Thread(() -> {
            byte[] buffer = new byte[4096];
            try (InputStream in = process.getInputStream()) {
                int n;
                while ((n = in.read(buffer)) != -1) {
                    synchronized (output) {
                        output.write(buffer, 0, n);
                    }
                }
            } catch (IOException e) {
                // the process ended
            }
        }, "adb-output");
        reader.start();

        // Wait for the command, not for the end of its output: the first command starts
        // the adb server, which may hold the output open for as long as it lives.
        long deadline = System.currentTimeMillis() + TIMEOUT_MS;
        try {
            while (isAlive(process) && System.currentTimeMillis() < deadline) Thread.sleep(50);
            if (!isAlive(process)) reader.join(DRAIN_MS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        boolean ended = !isAlive(process);
        if (!ended) process.destroy();
        synchronized (output) {
            String text = output.toString();
            return ended ? text : text + "\nadb did not answer in time";
        }
    }

    private static boolean isAlive(Process process) {
        try {
            process.exitValue();
            return false;
        } catch (IllegalThreadStateException e) {
            return true;
        }
    }

}
