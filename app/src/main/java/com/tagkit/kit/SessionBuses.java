package com.tagkit.kit;

import android.system.ErrnoException;
import android.system.Os;
import android.system.OsConstants;

import com.tagkit.shared.logger.Logger;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * The D-Bus session buses that programs of this app have had started and left behind.
 *
 * A program that wants a session bus and finds none has "dbus-launch" start one. That bus
 * puts itself in the background and stays when the program ends. Antigravity CLI does
 * this on every start, so each start of it left one more process, and Android limits how
 * many processes apps may have running outside their own.
 *
 * Nothing tells which program a bus was started for. What can be told is which buses
 * were not there before a program was started: {@link #running} before, and
 * {@link #endStartedSince} when the program has ended.
 */
final class SessionBuses {

    private static final String LOG_TAG = "SessionBuses";

    private SessionBuses() {}

    /**
     * Whether a process with these arguments is a session bus that "dbus-launch" started:
     * one that went into the background by itself. A bus that somebody runs in the
     * foreground, as "dbus-run-session" does, ends with what it was run for.
     */
    static boolean isLaunched(List<String> arguments) {
        boolean bus = false;
        // With termux-exec the program's path can follow its name.
        for (int i = 0; i < Math.min(2, arguments.size()); i++) {
            bus |= new File(arguments.get(i)).getName().equals("dbus-daemon");
        }
        return bus && arguments.contains("--session") && arguments.contains("--fork")
            && arguments.contains("--print-address");
    }

    /** The arguments in the content of a process's "cmdline" file. */
    static List<String> arguments(byte[] cmdline) {
        List<String> arguments = new ArrayList<>();
        int start = 0;
        for (int i = 0; i < cmdline.length; i++) {
            if (cmdline[i] != 0) continue;
            arguments.add(new String(cmdline, start, i - start, StandardCharsets.UTF_8));
            start = i + 1;
        }
        if (start < cmdline.length) arguments.add(new String(cmdline, start, cmdline.length - start, StandardCharsets.UTF_8));
        return arguments;
    }

    /** The process ids of the launched session buses of this app. */
    static Set<Integer> running() {
        Set<Integer> buses = new HashSet<>();
        // An app sees its own processes there and nobody else's.
        String[] names = new File("/proc").list();
        if (names == null) return buses;
        for (String name : names) {
            int pid;
            try {
                pid = Integer.parseInt(name);
            } catch (NumberFormatException e) {
                continue;
            }
            try (InputStream in = new FileInputStream("/proc/" + pid + "/cmdline")) {
                ByteArrayOutputStream content = new ByteArrayOutputStream();
                byte[] buffer = new byte[1024];
                for (int read; (read = in.read(buffer)) > 0; ) content.write(buffer, 0, read);
                if (isLaunched(arguments(content.toByteArray()))) buses.add(pid);
            } catch (IOException e) {
                // Not this app's, or gone in the meantime.
            }
        }
        return buses;
    }

    /** Ends the launched session buses that are not in {@code before}. */
    static void endStartedSince(Set<Integer> before) {
        for (int pid : running()) {
            if (before.contains(pid)) continue;
            try {
                Os.kill(pid, OsConstants.SIGTERM);
            } catch (ErrnoException e) {
                Logger.logWarn(LOG_TAG, "Cannot end session bus " + pid + ": " + e.getMessage());
            }
        }
    }

}
