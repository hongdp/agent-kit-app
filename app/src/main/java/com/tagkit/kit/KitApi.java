package com.tagkit.kit;

import android.content.Context;

import com.tagkit.shared.logger.Logger;
import com.tagkit.shared.termux.TermuxConstants;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;

/**
 * Puts the commands of the built-in API where programs find them.
 *
 * They go into their own folder, libexec/tagkit/bin, which is put first on the path, and
 * not into bin: the termux-api package has commands of the same names, which need the
 * separate Termux:API app, and installing or upgrading it must neither be blocked by
 * these files nor replace them.
 */
final class KitApi {

    private static final String LOG_TAG = "KitApi";

    private KitApi() {}

    /** The folder with the commands. */
    static File bin() {
        return new File(TermuxConstants.TERMUX_PREFIX_DIR_PATH, "libexec/tagkit/bin");
    }

    /** Copies the commands from the APK, replacing older ones. Does file work; not for the main thread. */
    static void install(Context context) {
        File prefix = new File(TermuxConstants.TERMUX_PREFIX_DIR_PATH);
        if (!prefix.isDirectory()) return;
        try {
            KitAssets.copy(context.getAssets(), "tagkit/api", new File(prefix, "libexec/tagkit"));
            File[] commands = bin().listFiles();
            if (commands != null) {
                for (File command : commands) {
                    if (!command.setExecutable(true)) throw new IOException("cannot make " + command + " executable");
                }
            }
            // Terminal sessions get the folder on their path at login. The agent service
            // gives it to its sessions itself.
            File profile = new File(prefix, "etc/profile.d/tagkit-api.sh");
            String line = "case \":$PATH:\" in *\":" + bin().getPath() + ":\"*) ;; *) export PATH=\"" + bin().getPath() + ":$PATH\" ;; esac\n";
            try (OutputStream out = new FileOutputStream(profile)) {
                out.write(line.getBytes(StandardCharsets.UTF_8));
            }
        } catch (IOException e) {
            Logger.logStackTraceWithMessage(LOG_TAG, "Cannot install the API commands", e);
        }
    }

}
