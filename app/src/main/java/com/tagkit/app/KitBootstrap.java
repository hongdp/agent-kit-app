package com.tagkit.app;

import android.app.Activity;

/**
 * Lets the setup screen (com.tagkit.kit) install the bootstrap packages before any
 * terminal has been opened. {@link TermuxInstaller} is only visible inside this package.
 */
public final class KitBootstrap {

    private KitBootstrap() {}

    /**
     * Unpacks the bootstrap if it is not there yet, then runs {@code whenDone} on the main
     * thread. Shows its own progress, and its own dialog if it fails.
     */
    public static void ensureInstalled(Activity activity, Runnable whenDone) {
        TermuxInstaller.setupBootstrapIfNeeded(activity, whenDone);
    }

}
