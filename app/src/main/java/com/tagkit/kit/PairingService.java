package com.tagkit.kit;

import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.os.Bundle;
import android.os.IBinder;

import androidx.annotation.Nullable;
import androidx.core.app.NotificationCompat;
import androidx.core.app.RemoteInput;
import androidx.core.content.ContextCompat;

import com.tagkit.R;
import com.tagkit.shared.notification.NotificationUtils;

/**
 * Keeps a pairing going while the user is in Settings, and takes the pairing code there.
 *
 * The six digits are only good while the dialog that shows them is open, and it closes
 * when the user leaves Settings. So the code is asked for in a notification, which can be
 * answered on top of Settings. The work itself is {@link AdbLink}'s; this is the
 * foreground service that keeps it alive and the notification that goes with it.
 */
public final class PairingService extends Service {

    private static final String ACTION_START = "com.tagkit.kit.action.PAIRING_START";
    private static final String ACTION_STOP = "com.tagkit.kit.action.PAIRING_STOP";
    private static final String ACTION_CODE = "com.tagkit.kit.action.PAIRING_CODE";
    private static final String KEY_CODE = "code";

    /** Its own channel, of high importance: the request for the code has to appear over Settings. */
    private static final String NOTIFICATION_CHANNEL_ID = "tagkit_pairing";
    private static final int NOTIFICATION_ID = 1342;
    private static final int NOTIFICATION_ID_RESULT = 1343;

    private AdbLink.Phase mNotified;

    static void start(Context context) {
        ContextCompat.startForegroundService(context, new Intent(context, PairingService.class).setAction(ACTION_START));
    }

    static void stop(Context context) {
        context.startService(new Intent(context, PairingService.class).setAction(ACTION_STOP));
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent == null ? null : intent.getAction();
        AdbLink link = AdbLink.get();

        NotificationUtils.setupNotificationChannel(this, NOTIFICATION_CHANNEL_ID,
            getString(R.string.kit_adb_notification_channel), NotificationManager.IMPORTANCE_HIGH);
        startForeground(NOTIFICATION_ID, buildNotification(link).build());

        if (ACTION_START.equals(action)) {
            NotificationUtils.getNotificationManager(this).cancel(NOTIFICATION_ID_RESULT);
            link.setObserver(this::onLinkChanged);
            link.startPairing(this);
        } else if (ACTION_CODE.equals(action)) {
            Bundle reply = RemoteInput.getResultsFromIntent(intent);
            CharSequence code = reply == null ? null : reply.getCharSequence(KEY_CODE);
            if (code != null) link.submitCode(this, code.toString());
        } else if (ACTION_STOP.equals(action)) {
            link.stopPairing();
        }
        onLinkChanged();
        return START_NOT_STICKY;
    }

    @Override
    public void onDestroy() {
        AdbLink.get().setObserver(null);
        super.onDestroy();
    }

    @Nullable
    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    /** Shows the new state, and ends the service when the pairing is over one way or the other. */
    private void onLinkChanged() {
        AdbLink link = AdbLink.get();
        if (link.pairing()) {
            // Not posted again for the same state: a notification that is posted while
            // the user is typing into it loses what they typed.
            if (link.phase() != mNotified || link.problem() != null) {
                NotificationUtils.getNotificationManager(this).notify(NOTIFICATION_ID, buildNotification(link).build());
            }
            mNotified = link.phase();
            return;
        }
        if (link.phase() == AdbLink.Phase.CONNECTED && !KitActivity.isVisible()) {
            PendingIntent open = PendingIntent.getActivity(this, 0, new Intent(this, KitActivity.class), immutable());
            NotificationUtils.getNotificationManager(this).notify(NOTIFICATION_ID_RESULT,
                new NotificationCompat.Builder(this, NOTIFICATION_CHANNEL_ID)
                    .setSmallIcon(R.drawable.ic_service_notification)
                    .setContentTitle(getString(R.string.kit_adb_connected))
                    .setContentText(getString(R.string.kit_adb_notification_return))
                    .setContentIntent(open)
                    .setAutoCancel(true)
                    .build());
        }
        stopForeground(true);
        stopSelf();
    }

    private NotificationCompat.Builder buildNotification(AdbLink link) {
        NotificationCompat.Builder builder = new NotificationCompat.Builder(this, NOTIFICATION_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_service_notification)
            .setOngoing(true)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setContentIntent(PendingIntent.getActivity(this, 0, new Intent(this, KitActivity.class), immutable()));

        switch (link.phase()) {
            case CODE_WANTED:
                // The system fills the answer into this intent, so it has to be mutable.
                int flags = PendingIntent.FLAG_UPDATE_CURRENT | (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S ? PendingIntent.FLAG_MUTABLE : 0);
                PendingIntent answer = PendingIntent.getService(this, 1,
                    new Intent(this, PairingService.class).setAction(ACTION_CODE), flags);
                RemoteInput input = new RemoteInput.Builder(KEY_CODE).setLabel(getString(R.string.kit_adb_code_hint)).build();
                String problem = link.problem();
                builder.setContentTitle(getString(R.string.kit_adb_notification_code_title))
                    .setContentText(problem == null || problem.isEmpty() ? getString(R.string.kit_adb_notification_code_text) : problem)
                    .addAction(new NotificationCompat.Action.Builder(0, getString(R.string.kit_adb_notification_enter), answer)
                        .addRemoteInput(input).build());
                break;
            case PAIRING:
                builder.setContentTitle(getString(R.string.kit_adb_pairing));
                break;
            case CONNECTING:
                builder.setContentTitle(getString(R.string.kit_adb_connecting));
                break;
            default:
                builder.setContentTitle(getString(R.string.kit_adb_searching))
                    .setContentText(getString(R.string.kit_adb_notification_search_text));
                break;
        }
        return builder;
    }

    private static int immutable() {
        return PendingIntent.FLAG_UPDATE_CURRENT | (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M ? PendingIntent.FLAG_IMMUTABLE : 0);
    }

}
