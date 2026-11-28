package com.tagkit.kit;

import android.content.Context;

import androidx.annotation.Nullable;

import java.io.File;
import java.io.IOException;
import java.util.Arrays;
import java.util.Collections;

/**
 * Removing an agent and signing it out: the two things on an agent's card that take
 * something away. Both block while they work; not for the main thread.
 */
final class AgentActions {

    private static final long SIGN_OUT_TIMEOUT_MS = 30_000;

    private AgentActions() {}

    /**
     * Removes the agent's program. What it has stored (settings, history, its sign-in) is
     * left where it is, so that installing it again picks up where it was.
     *
     * @return null if it is gone, else why not
     */
    @Nullable
    static String uninstall(Agent agent) {
        try {
            for (File file : agent.programFiles()) delete(file, file.getCanonicalFile().getParentFile());
        } catch (IOException e) {
            return e.getMessage();
        }
        return agent.installed() ? "still there" : null;
    }

    /**
     * Signs the agent out: with its own command where it has one, else by removing the
     * file it keeps its sign-in in.
     *
     * @return null if it is signed out, else why not
     */
    @Nullable
    static String signOut(Context context, Agent agent) {
        String[] command = agent.signOutCommand();
        String said = "";
        if (command != null) {
            said = KitProcess.run(context, SIGN_OUT_TIMEOUT_MS, Collections.emptyMap(), Arrays.asList(command));
        } else if (!agent.credentials().delete() && agent.credentials().exists()) {
            return "cannot remove " + agent.credentials();
        }
        return agent.signedIn() ? said.trim() : null;
    }

    /**
     * Deletes a file or a folder with everything in it. Never follows a link out of the
     * folder it was asked to work in: a link is removed, not what it points to.
     */
    private static void delete(File file, File within) throws IOException {
        if (!file.exists() && !isLink(file)) return;
        if (file.isDirectory() && !isLink(file)) {
            if (!file.getCanonicalPath().startsWith(within.getCanonicalPath() + File.separator)) {
                throw new IOException(file + " leads out of " + within);
            }
            File[] children = file.listFiles();
            if (children != null) {
                for (File child : children) delete(child, within);
            }
        }
        if (!file.delete()) throw new IOException("cannot remove " + file);
    }

    private static boolean isLink(File file) throws IOException {
        File parent = file.getParentFile();
        File inCanonicalParent = parent == null ? file : new File(parent.getCanonicalFile(), file.getName());
        return !inCanonicalParent.getCanonicalFile().equals(inCanonicalParent.getAbsoluteFile());
    }

}
