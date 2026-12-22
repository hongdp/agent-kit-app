package com.tagkit.kit;

import androidx.annotation.Nullable;

import com.tagkit.shared.logger.Logger;
import com.tagkit.shared.termux.TermuxConstants;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;

/**
 * Manages Antigravity CLI's shared config ({@code ~/.gemini/config/config.json}).
 *
 * {@code agy remote-control serve} reads {@code userSettings.cliRemoteControlHostname} as the
 * persistent device name shown in the Remote Control dashboard and mobile apps. Setting it once
 * before the first start gives the phone its model name instead of a random generated hostname,
 * without overwriting a name the user has already chosen.
 */
final class AgyConfig {

    private static final String LOG_TAG = "AgyConfig";
    private static final String USER_SETTINGS_KEY = "userSettings";
    private static final String HOSTNAME_KEY = "cliRemoteControlHostname";

    private AgyConfig() {}

    static File configFile() {
        return new File(TermuxConstants.TERMUX_HOME_DIR_PATH, ".gemini/config/config.json");
    }

    /** Ensures {@code cliRemoteControlHostname} is populated, logging and ignoring I/O errors. */
    static void ensureHostname(@Nullable String hostname) {
        try {
            ensureHostname(configFile(), hostname);
        } catch (IOException | JSONException e) {
            Logger.logWarn(LOG_TAG, "Cannot set Antigravity hostname: " + e.getMessage());
        }
    }

    /**
     * Sets {@code userSettings.cliRemoteControlHostname} in {@code file} to {@code hostname}
     * if it is not already set to a non-empty value.
     *
     * @return {@code true} if the file was written
     */
    static boolean ensureHostname(File file, @Nullable String hostname) throws IOException, JSONException {
        String trimmed = hostname == null ? "" : hostname.trim();
        if (trimmed.isEmpty()) return false;

        JSONObject root;
        if (file.isFile() && file.length() > 0) {
            String content = readUtf8(file).trim();
            root = content.isEmpty() ? new JSONObject() : new JSONObject(content);
        } else {
            root = new JSONObject();
        }

        JSONObject userSettings = root.optJSONObject(USER_SETTINGS_KEY);
        if (userSettings == null) {
            if (root.has(USER_SETTINGS_KEY) && !root.isNull(USER_SETTINGS_KEY)) {
                // Unexpected non-object value: do not clobber existing config.
                return false;
            }
            userSettings = new JSONObject();
            root.put(USER_SETTINGS_KEY, userSettings);
        }

        if (!userSettings.optString(HOSTNAME_KEY, "").trim().isEmpty()) {
            return false;
        }

        userSettings.put(HOSTNAME_KEY, trimmed);

        File parent = file.getParentFile();
        if (parent != null && !parent.isDirectory() && !parent.mkdirs()) {
            throw new IOException("cannot create " + parent);
        }
        File temp = new File(parent, file.getName() + ".tmp");
        try (FileOutputStream out = new FileOutputStream(temp)) {
            out.write((root.toString(2) + "\n").getBytes(StandardCharsets.UTF_8));
        }
        if (!temp.renameTo(file)) {
            temp.delete();
            throw new IOException("cannot replace " + file);
        }
        return true;
    }

    private static String readUtf8(File file) throws IOException {
        try (FileInputStream in = new FileInputStream(file)) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buffer = new byte[4096];
            for (int n; (n = in.read(buffer)) != -1; ) out.write(buffer, 0, n);
            return new String(out.toByteArray(), StandardCharsets.UTF_8);
        }
    }

}
