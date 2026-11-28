package com.tagkit.kit;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** Turns remote control back on after the phone restarted or the app was updated, if it was on. */
public final class BootReceiver extends BroadcastReceiver {

    @Override
    public void onReceive(Context context, Intent intent) {
        String action = intent.getAction();
        if (Intent.ACTION_BOOT_COMPLETED.equals(action) || Intent.ACTION_MY_PACKAGE_REPLACED.equals(action)) {
            AgentService.resume(context);
        }
    }

}
