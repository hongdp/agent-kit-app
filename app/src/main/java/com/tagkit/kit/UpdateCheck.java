package com.tagkit.kit;

import android.content.Context;
import android.content.SharedPreferences;

import androidx.annotation.Nullable;

import com.tagkit.BuildConfig;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;

/**
 * Finds out whether a newer Agent Kit has been released.
 *
 * The app is installed from GitHub releases, which do not update by themselves. Once a
 * day, when the first screen is open, this asks GitHub for the latest release and keeps
 * the answer; the screen then offers the release's page. Nothing is downloaded or
 * installed here. Nothing about the user is sent: it is a plain request for a public page.
 * While the repository is private the request fails, and no update is offered.
 */
final class UpdateCheck {

    private static final String LATEST = "https://api.github.com/repos/hongdp/agent-kit-app/releases/latest";
    private static final long INTERVAL_MS = 24 * 60 * 60 * 1000L;

    private static final String PREFERENCES = "tagkit_update";
    private static final String PREFERENCE_CHECKED = "checked";
    private static final String PREFERENCE_VERSION = "version";
    private static final String PREFERENCE_PAGE = "page";

    private UpdateCheck() {}

    /** The newer version that is known of, or null. Does not ask the network. */
    @Nullable
    static String newerVersion(Context context) {
        String version = preferences(context).getString(PREFERENCE_VERSION, null);
        return KitVersion.isNewer(version, BuildConfig.KIT_VERSION) ? version : null;
    }

    /** The page of the release {@link #newerVersion} speaks of. */
    @Nullable
    static String page(Context context) {
        return preferences(context).getString(PREFERENCE_PAGE, null);
    }

    /**
     * Asks GitHub if the last time is a day ago or more. Blocks; not for the main thread.
     *
     * @return whether what {@link #newerVersion} returns may have changed
     */
    static boolean refresh(Context context) {
        SharedPreferences preferences = preferences(context);
        long now = System.currentTimeMillis();
        long checked = preferences.getLong(PREFERENCE_CHECKED, 0);
        if (now - checked < INTERVAL_MS && checked <= now) return false;
        // Remembered whether it works or not: a failure is not a reason to ask again at once.
        preferences.edit().putLong(PREFERENCE_CHECKED, now).apply();

        HttpURLConnection connection = null;
        try {
            connection = (HttpURLConnection) new URL(LATEST).openConnection();
            connection.setConnectTimeout(10_000);
            connection.setReadTimeout(10_000);
            connection.setRequestProperty("Accept", "application/vnd.github+json");
            connection.setRequestProperty("User-Agent", "agent-kit-app");
            if (connection.getResponseCode() != 200) return false;
            ByteArrayOutputStream body = new ByteArrayOutputStream();
            try (InputStream in = connection.getInputStream()) {
                byte[] buffer = new byte[8192];
                int n;
                while ((n = in.read(buffer)) != -1 && body.size() < (1 << 20)) body.write(buffer, 0, n);
            }
            JSONObject release = new JSONObject(new String(body.toByteArray(), StandardCharsets.UTF_8));
            String tag = release.optString("tag_name");
            String page = release.optString("html_url");
            // Only what looks like a release of this app is kept.
            if (KitVersion.parse(tag) == null || !page.startsWith("https://github.com/")) return false;
            preferences.edit().putString(PREFERENCE_VERSION, tag.startsWith("v") ? tag.substring(1) : tag)
                .putString(PREFERENCE_PAGE, page).apply();
            return true;
        } catch (Exception e) {
            return false;
        } finally {
            if (connection != null) connection.disconnect();
        }
    }

    private static SharedPreferences preferences(Context context) {
        return context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE);
    }

}
