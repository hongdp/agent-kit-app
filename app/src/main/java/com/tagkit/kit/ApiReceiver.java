package com.tagkit.kit;

import android.app.NotificationManager;
import android.content.BroadcastReceiver;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.BatteryManager;
import android.os.Build;
import android.system.ErrnoException;
import android.system.Os;
import android.system.OsConstants;

import androidx.core.app.NotificationCompat;
import androidx.core.app.NotificationManagerCompat;

import com.tagkit.R;
import com.tagkit.shared.logger.Logger;
import com.tagkit.shared.notification.NotificationUtils;
import com.tagkit.shared.termux.TermuxConstants;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileDescriptor;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;

/**
 * The app's side of the built-in API: answers the commands in fork/assets/tagkit/api
 * (termux-clipboard-set and the others), which agents use to do what a program in a
 * terminal cannot do by itself.
 *
 * A command sends a broadcast naming a method, a pipe for the answer and, if it has text
 * to pass, a file with it. The answer's first line is "ok" or "error MESSAGE"; the result
 * follows. The receiver is not exported, so only this app's own programs can ask.
 */
public final class ApiReceiver extends BroadcastReceiver {

    private static final String LOG_TAG = "ApiReceiver";

    private static final String EXTRA_METHOD = "method";
    private static final String EXTRA_OUT = "out";
    private static final String EXTRA_IN = "in";

    private static final String NOTIFICATION_CHANNEL_ID = "tagkit_api";
    /** Where the notifications of agents start, clear of the app's own ids. */
    private static final int NOTIFICATION_ID_BASE = 100_000;
    private static final int MAX_INPUT_BYTES = 4 << 20;
    /** How long to wait for the command to open its pipe. It opens it before it asks. */
    private static final long OPEN_PIPE_MS = 10_000;

    /** Something a command asked for cannot be done; the message goes back to it. */
    private static final class Refused extends Exception {
        Refused(String message) {
            super(message);
        }
    }

    @Override
    public void onReceive(Context context, Intent intent) {
        String method = intent.getStringExtra(EXTRA_METHOD);
        File out = commandFile(intent.getStringExtra(EXTRA_OUT));
        if (method == null || out == null) return;
        Context app = context.getApplicationContext();

        // Off the main thread, and not as part of the broadcast: a broadcast has to be
        // done within seconds, and how soon the command reads its pipe is not up to
        // this app.
        new Thread(() -> {
            String answer;
            try {
                answer = "ok\n" + handle(app, method, intent);
            } catch (Refused e) {
                answer = "error " + e.getMessage() + "\n";
            } catch (Exception e) {
                Logger.logStackTraceWithMessage(LOG_TAG, "API method " + method + " failed", e);
                answer = "error " + e + "\n";
            }
            try {
                write(out, answer.getBytes(StandardCharsets.UTF_8));
            } catch (Exception e) {
                Logger.logError(LOG_TAG, "Cannot answer API method " + method + ": " + e);
            }
        }, "kit-api").start();
    }

    private static String handle(Context context, String method, Intent intent) throws Refused, IOException {
        switch (method) {
            case "clipboard-set": {
                String text = intent.getBooleanExtra("clear", false) ? "" : input(intent);
                ClipboardManager clipboard = (ClipboardManager) context.getSystemService(Context.CLIPBOARD_SERVICE);
                if (text.isEmpty() && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) clipboard.clearPrimaryClip();
                else clipboard.setPrimaryClip(ClipData.newPlainText("", text));
                return "";
            }
            case "clipboard-get": {
                ClipboardManager clipboard = (ClipboardManager) context.getSystemService(Context.CLIPBOARD_SERVICE);
                ClipData clip = clipboard.getPrimaryClip();
                if (clip == null || clip.getItemCount() == 0) {
                    // Android gives the same nothing for an empty clipboard and for an
                    // app that may not look.
                    if (!KitActivity.isVisible()) throw new Refused("Android only lets an app read the clipboard while it is on screen");
                    return "";
                }
                CharSequence text = clip.getItemAt(0).coerceToText(context);
                return text == null ? "" : text.toString();
            }
            case "notification": {
                if (!NotificationManagerCompat.from(context).areNotificationsEnabled())
                    throw new Refused("Agent Kit is not allowed to show notifications; allow them in Settings");
                NotificationUtils.setupNotificationChannel(context, NOTIFICATION_CHANNEL_ID,
                    context.getString(R.string.kit_api_notification_channel), NotificationManager.IMPORTANCE_DEFAULT);
                String title = intent.getStringExtra("title");
                String content = intent.hasExtra(EXTRA_IN) ? input(intent) : "";
                NotificationManagerCompat.from(context).notify(notificationId(intent.getStringExtra("id")),
                    new NotificationCompat.Builder(context, NOTIFICATION_CHANNEL_ID)
                        .setSmallIcon(R.drawable.ic_service_notification)
                        .setContentTitle(title == null || title.isEmpty() ? context.getString(R.string.application_name) : title)
                        .setContentText(content)
                        .setStyle(new NotificationCompat.BigTextStyle().bigText(content))
                        .setOngoing(intent.getBooleanExtra("ongoing", false))
                        .build());
                return "";
            }
            case "notification-remove":
                NotificationManagerCompat.from(context).cancel(notificationId(intent.getStringExtra("id")));
                return "";
            case "battery-status": {
                Intent battery = context.registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
                if (battery == null) throw new Refused("the battery's state is not available");
                int level = battery.getIntExtra(BatteryManager.EXTRA_LEVEL, -1);
                int scale = battery.getIntExtra(BatteryManager.EXTRA_SCALE, 100);
                BatteryManager manager = (BatteryManager) context.getSystemService(Context.BATTERY_SERVICE);
                return ApiFormat.battery(battery.getIntExtra(BatteryManager.EXTRA_HEALTH, 1),
                    scale > 0 ? level * 100 / scale : level,
                    battery.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0),
                    battery.getIntExtra(BatteryManager.EXTRA_STATUS, 1),
                    battery.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0),
                    manager.getLongProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW));
            }
            default:
                throw new Refused("Agent Kit does not know \"" + method + "\"");
        }
    }

    /**
     * Writes the answer into the command's pipe. Opening a pipe for writing normally
     * waits until somebody reads it; a command that was killed never will, so this asks
     * without waiting and gives up after a while.
     */
    private static void write(File pipe, byte[] answer) throws ErrnoException, IOException, InterruptedException {
        long deadline = System.currentTimeMillis() + OPEN_PIPE_MS;
        FileDescriptor descriptor;
        while (true) {
            try {
                descriptor = Os.open(pipe.getPath(), OsConstants.O_WRONLY | OsConstants.O_NONBLOCK, 0);
                break;
            } catch (ErrnoException e) {
                // ENXIO: nobody has the pipe open for reading yet
                if (e.errno != OsConstants.ENXIO || System.currentTimeMillis() > deadline) throw e;
                Thread.sleep(20);
            }
        }
        // From here on waiting is right: the reader is there, and may be slow.
        int flags = Os.fcntlInt(descriptor, OsConstants.F_GETFL, 0);
        Os.fcntlInt(descriptor, OsConstants.F_SETFL, flags & ~OsConstants.O_NONBLOCK);
        try (OutputStream stream = new FileOutputStream(descriptor)) {
            stream.write(answer);
        } finally {
            try {
                Os.close(descriptor);
            } catch (ErrnoException e) {
                // closed with the stream
            }
        }
    }

    /** An id the command chose names one notification; without one, each gets its own. */
    private static int notificationId(String id) {
        if (id == null || id.isEmpty()) return NOTIFICATION_ID_BASE + (int) (System.nanoTime() & 0xFFFF);
        return NOTIFICATION_ID_BASE + (id.hashCode() & 0xFFFFFF);
    }

    /** The text the command passed in its file. */
    private static String input(Intent intent) throws Refused, IOException {
        File file = commandFile(intent.getStringExtra(EXTRA_IN));
        if (file == null) return "";
        if (file.length() > MAX_INPUT_BYTES) throw new Refused("more than " + (MAX_INPUT_BYTES >> 20) + " MB of text");
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (InputStream in = new FileInputStream(file)) {
            byte[] buffer = new byte[8192];
            int n;
            while ((n = in.read(buffer)) != -1) bytes.write(buffer, 0, n);
        }
        return new String(bytes.toByteArray(), StandardCharsets.UTF_8);
    }

    /**
     * A path a command gave, if it is where the commands make their files: a folder
     * named kit-api.* in the app's temporary directory. Anything else is not touched.
     */
    private static File commandFile(String path) {
        if (path == null) return null;
        File file = new File(path);
        File folder = file.getParentFile();
        if (folder == null || !folder.getName().startsWith("kit-api.")) return null;
        if (!new File(TermuxConstants.TERMUX_TMP_PREFIX_DIR_PATH).equals(folder.getParentFile())) return null;
        return file;
    }

}
