package com.tagkit.kit;

import android.content.Context;

import com.tagkit.shared.termux.TermuxConstants;

import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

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

    /** Drops one connection, such as an offline entry left behind after a Wi-Fi switch. */
    static String disconnect(Context context, String serial) {
        return run(context, "disconnect", serial);
    }

    static String devices(Context context) {
        return run(context, "devices");
    }

    /** Drops every connection and ends the adb server, so that nothing here can operate the phone. */
    static void shutDown(Context context) {
        run(context, "disconnect");
        run(context, "kill-server");
    }

    /**
     * @return what the command printed; if it could not be run or did not end in time,
     * a line that says so
     */
    private static String run(Context context, String... arguments) {
        List<String> command = new ArrayList<>();
        command.add(executable().getPath());
        command.addAll(Arrays.asList(arguments));
        return KitProcess.run(context, TIMEOUT_MS, Collections.singletonMap("ANDROID_ADB_SERVER_PORT", SERVER_PORT), command);
    }

}
