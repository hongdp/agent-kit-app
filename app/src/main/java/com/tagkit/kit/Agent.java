package com.tagkit.kit;

import android.os.Build;

import androidx.annotation.Nullable;
import androidx.annotation.StringRes;

import com.tagkit.R;
import com.tagkit.shared.termux.TermuxConstants;

import java.io.File;
import java.io.IOException;
import java.util.regex.Pattern;

/** An agent the setup can install. */
enum Agent {

    CLAUDE(R.string.kit_agent_claude, R.string.kit_agent_claude_about, SetupStep.CLAUDE, 1500L << 20,
        "https://(?:[\\w-]+\\.)*(?:claude\\.ai|anthropic\\.com)/\\S+"),
    AGY(R.string.kit_agent_agy, R.string.kit_agent_agy_about, SetupStep.AGY, 500L << 20,
        "https://(?:[\\w-]+\\.)*(?:google\\.com|antigravity\\.google)/\\S+");

    @StringRes final int title;
    @StringRes final int about;
    final SetupStep step;
    /** Free storage to ask for before installing, including the packages it needs. */
    final long bytesNeeded;
    /** Matches the address of the agent's sign-in page in what its sign-in command prints. */
    final Pattern signInPage;

    Agent(@StringRes int title, @StringRes int about, SetupStep step, long bytesNeeded, String signInPage) {
        this.title = title;
        this.about = about;
        this.step = step;
        this.bytesNeeded = bytesNeeded;
        this.signInPage = Pattern.compile(signInPage);
    }

    /** Whether this phone can run it. Claude Code is only published for 64-bit ARM. */
    boolean supported() {
        return this != CLAUDE || "arm64-v8a".equals(Build.SUPPORTED_ABIS[0]);
    }

    boolean installed() {
        switch (this) {
            case CLAUDE:
                // the wrapper on the path and a downloaded version for it to start
                return new File(TermuxConstants.TERMUX_BIN_PREFIX_DIR_PATH, "claude").exists()
                    && new File(claudeCurrent(), "claude").exists();
            case AGY:
                return new File(TermuxConstants.TERMUX_HOME_DIR_PATH, ".local/bin/agy").exists();
            default:
                return false;
        }
    }

    /** The installed version if it can be told without starting the agent, else null. */
    String version() {
        if (this != CLAUDE) return null;
        try {
            // "current" is a link to a folder named after the version
            String name = claudeCurrent().getCanonicalFile().getName();
            return name.equals("current") ? null : name;
        } catch (IOException e) {
            return null;
        }
    }

    /**
     * The command that signs the agent in. It needs a terminal: it prints the address of a
     * sign-in page and then waits, either for the browser to report back or for a code.
     */
    String[] signInCommand() {
        switch (this) {
            case CLAUDE:
                return new String[]{TermuxConstants.TERMUX_BIN_PREFIX_DIR_PATH + "/claude", "auth", "login"};
            case AGY:
                // No command of its own: the first start asks for it, then carries on as usual.
                return new String[]{TermuxConstants.TERMUX_HOME_DIR_PATH + "/.local/bin/agy"};
            default:
                throw new AssertionError(this);
        }
    }

    /**
     * The command that makes the agent reachable from the user's other devices and keeps
     * running: the Claude app for Claude Code, a web page for Antigravity CLI.
     *
     * @param name what the Claude app calls this phone
     */
    String[] remoteControlCommand(String name) {
        switch (this) {
            case CLAUDE:
                // Auto mode: Claude Code runs what it judges safe and asks about the rest.
                // Nothing more permissive than that is chosen here.
                return new String[]{TermuxConstants.TERMUX_BIN_PREFIX_DIR_PATH + "/claude", "remote-control",
                    "--name", name, "--permission-mode", "auto"};
            case AGY:
                return new String[]{TermuxConstants.TERMUX_HOME_DIR_PATH + "/.local/bin/agy", "--remote-control"};
            default:
                throw new AssertionError(this);
        }
    }

    /** Whether {@link #signInCommand()} ends by itself once the user is signed in. */
    boolean signInCommandEnds() {
        return this == CLAUDE;
    }

    /**
     * Text on the command's screen that means it is asking how to sign in, with the usual
     * way already selected, so that Enter is the answer. Null if it does not ask.
     */
    @Nullable
    String signInMenu() {
        // "Select login method:  > 1. Google OAuth   2. Use a Google Cloud project"
        return this == AGY ? "Select login method" : null;
    }

    /**
     * Whether the command prints line after line, so that its last lines are its latest
     * words. The other kind draws a whole screen, whose last lines are key hints.
     */
    boolean signInOutputIsLines() {
        return this == CLAUDE;
    }

    /** The file the agent keeps its sign-in in; it is written when a sign-in succeeds. */
    File credentials() {
        switch (this) {
            case CLAUDE:
                return new File(TermuxConstants.TERMUX_HOME_DIR_PATH, ".claude/.credentials.json");
            case AGY:
                return new File(TermuxConstants.TERMUX_HOME_DIR_PATH, ".gemini/antigravity-cli/antigravity-oauth-token");
            default:
                throw new AssertionError(this);
        }
    }

    /**
     * Whether the agent has a sign-in stored. Whether the service still accepts it is not
     * known without asking the service.
     */
    boolean signedIn() {
        return credentials().length() > 0;
    }

    private static File claudeCurrent() {
        return new File(TermuxConstants.TERMUX_HOME_DIR_PATH, ".local/share/claude-native/current");
    }

}
