package com.tagkit.kit;

import androidx.annotation.Nullable;

import com.tagkit.shared.termux.TermuxConstants;

import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;

/**
 * Checks whether a running Antigravity CLI ({@code agy --remote-control --continue}) session still
 * has a working remote-control connection, by reading the tail of its log file.
 *
 * After a Wi-Fi switch on Android, {@code agy}'s process stays alive while its WebChannel
 * and signaling long-poll can remain permanently wedged on dead sockets ("Failed before
 * open" / repeated "context deadline exceeded") until the process is restarted.
 */
final class AgyHealth {

    enum Status {
        HEALTHY,
        UNHEALTHY
    }

    /** Bytes read from the end of {@code cli.log}; enough to cover recent connection events. */
    private static final int TAIL_BYTES = 64 * 1024;
    /** Consecutive transport-level signaling poll errors that indicate a wedged connection. */
    private static final int TRANSPORT_ERRORS_UNHEALTHY = 2;

    private AgyHealth() {}

    /** Symlink Antigravity CLI updates on every start to point at its current log file. */
    static File logFile() {
        return new File(TermuxConstants.TERMUX_HOME_DIR_PATH, ".gemini/antigravity-cli/cli.log");
    }

    @Nullable
    static String canonicalPath(File file) {
        if (!file.exists()) return null;
        try {
            return file.getCanonicalPath();
        } catch (IOException e) {
            return null;
        }
    }

    /**
     * Reads the tail of {@code file} if it belongs to the current {@code agy} run and
     * assesses whether its remote-control connection is healthy.
     *
     * @param previousCanonicalPath canonical path of {@code cli.log} before this run was
     *                              started (empty string if none existed), or {@code null}
     *                              when adopting an already-running session
     */
    static Status assessFile(File file, long startedAtMs, @Nullable String previousCanonicalPath) {
        if (!file.isFile()) return Status.HEALTHY;
        if (previousCanonicalPath != null) {
            String current = canonicalPath(file);
            if (current != null && current.equals(previousCanonicalPath) && file.lastModified() < startedAtMs) {
                // Still pointing at the previous run's log; the new process has not opened one yet.
                return Status.HEALTHY;
            }
        }
        String tail = readTail(file, TAIL_BYTES);
        return tail == null ? Status.HEALTHY : assess(tail);
    }

    /**
     * Pure assessment over the recent lines of {@code agy}'s log.
     *
     * Transient HTTP status responses from the signaling server (such as 503) and brief
     * disconnects followed by {@code Connection status: Connected} are treated as healthy.
     */
    static Status assess(String logTail) {
        boolean disconnected = false;
        int pollTransportErrors = 0;

        for (String line : logTail.split("\n")) {
            if (line.contains("Connection status: Connected")) {
                disconnected = false;
                pollTransportErrors = 0;
            } else if (line.contains("Pinned server-vouched")) {
                // Signaling poll received a live message from jetski-webchannel.
                pollTransportErrors = 0;
            } else if (line.contains("Connection status: Failed before open")
                || line.contains("Connection loop exited:")
                || line.contains("Connection ended with error:")) {
                disconnected = true;
            } else if (line.contains("Signaling poll failed:") && !line.contains("returned status ")) {
                pollTransportErrors++;
            }
        }
        return (disconnected || pollTransportErrors >= TRANSPORT_ERRORS_UNHEALTHY)
            ? Status.UNHEALTHY
            : Status.HEALTHY;
    }

    @Nullable
    static String readTail(File file, int maxBytes) {
        try (RandomAccessFile raf = new RandomAccessFile(file, "r")) {
            long length = raf.length();
            if (length <= 0) return "";
            long start = Math.max(0, length - maxBytes);
            raf.seek(start);
            int toRead = (int) (length - start);
            byte[] buffer = new byte[toRead];
            raf.readFully(buffer);
            return new String(buffer, StandardCharsets.UTF_8);
        } catch (IOException e) {
            return null;
        }
    }

}
