package com.tagkit.app;

import android.app.Activity;
import android.os.IBinder;

/**
 * What the Agent Kit screens (com.tagkit.kit) need from the terminal app that is only
 * visible inside this package.
 */
public final class KitBridge {

    private KitBridge() {}

    /**
     * Unpacks the bootstrap if it is not there yet, then runs {@code whenDone} on the main
     * thread. Shows its own progress, and its own dialog if it fails.
     */
    public static void ensureBootstrapInstalled(Activity activity, Runnable whenDone) {
        TermuxInstaller.setupBootstrapIfNeeded(activity, whenDone);
    }

    /** The terminal service behind the binder that binding to {@link TermuxService} gives. */
    public static TermuxService serviceFrom(IBinder binder) {
        return ((TermuxService.LocalBinder) binder).service;
    }

}
