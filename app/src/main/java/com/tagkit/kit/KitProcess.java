package com.tagkit.kit;

import android.content.Context;

import com.tagkit.shared.termux.TermuxConstants;
import com.tagkit.shared.termux.shell.command.environment.TermuxShellEnvironment;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.util.List;
import java.util.Map;

/** Runs a program of the terminal's world from the app and gives back what it printed. */
final class KitProcess {

    /** How long to keep reading after the program has ended. */
    private static final long DRAIN_MS = 500;

    private KitProcess() {}

    /**
     * Runs the command with the environment a terminal session gets from the app, plus
     * {@code extraEnvironment}, and no input. Blocks; not for the main thread.
     *
     * @return what the command printed; if it could not be started or did not end in
     * time, a last line that says so
     */
    static String run(Context context, long timeoutMs, Map<String, String> extraEnvironment, List<String> command) {
        ProcessBuilder builder = new ProcessBuilder(command).redirectErrorStream(true)
            .directory(new File(TermuxConstants.TERMUX_HOME_DIR_PATH));
        Map<String, String> environment = builder.environment();
        environment.clear();
        environment.putAll(new TermuxShellEnvironment().getEnvironment(context, false));
        environment.putAll(extraEnvironment);

        final Process process;
        try {
            process = builder.start();
            process.getOutputStream().close();
        } catch (IOException e) {
            return command.get(0) + " could not be started: " + e.getMessage();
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
        }, "kit-process-output");
        reader.start();

        // Wait for the program, not for the end of its output: a program that leaves a
        // server behind, as adb does, may hold the output open for as long as that lives.
        long deadline = System.currentTimeMillis() + timeoutMs;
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
            return ended ? text : text + "\n" + new File(command.get(0)).getName() + " did not answer in time";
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
