package com.tagkit.kit;

import java.util.ArrayList;
import java.util.List;

/** Reads what the adb command prints. Its exit status alone does not say whether it worked. */
final class AdbOutput {

    private AdbOutput() {}

    /** Whether "adb pair" succeeded: "Successfully paired to 127.0.0.1:37145 [guid=adb-…]". */
    static boolean paired(String output) {
        return output.contains("Successfully paired");
    }

    /**
     * Whether "adb connect" left a connection: "connected to 127.0.0.1:41235" or "already
     * connected to …". A failure reads "failed to connect to …", with exit status 0.
     */
    static boolean connected(String output) {
        for (String line : output.split("\n")) {
            line = line.trim();
            if (line.startsWith("connected to ") || line.startsWith("already connected to ")) return true;
        }
        return false;
    }

    /**
     * Whether "adb devices" lists a device that can be used. A line is a serial, a tab and
     * a state; "offline" and "unauthorized" devices are listed too and are of no use.
     */
    static boolean hasDevice(String output) {
        for (String line : output.split("\n")) {
            String[] fields = line.trim().split("\\s+");
            if (fields.length == 2 && fields[1].equals("device")) return true;
        }
        return false;
    }

    /**
     * Serials listed by "adb devices" that are not usable (such as "offline" or
     * "unauthorized" entries left behind after wireless debugging changed port).
     */
    static List<String> staleSerials(String output) {
        List<String> stale = new ArrayList<>();
        for (String line : output.split("\n")) {
            String trimmed = line.trim();
            if (trimmed.isEmpty() || trimmed.startsWith("List of devices") || trimmed.startsWith("* daemon")) continue;
            String[] fields = trimmed.split("\\s+");
            if (fields.length == 2 && !fields[1].equals("device")) stale.add(fields[0]);
        }
        return stale;
    }

    /** The last line that says something, for showing why a command failed. */
    static String lastLine(String output) {
        String last = "";
        for (String line : output.split("\n")) {
            line = line.trim();
            // the server announcing itself is not a reason
            if (!line.isEmpty() && !line.startsWith("* daemon")) last = line;
        }
        return last;
    }

}
