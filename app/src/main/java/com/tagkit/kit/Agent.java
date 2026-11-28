package com.tagkit.kit;

import android.os.Build;

import androidx.annotation.StringRes;

import com.tagkit.R;
import com.tagkit.shared.termux.TermuxConstants;

import java.io.File;
import java.io.IOException;

/** An agent the setup can install. */
enum Agent {

    CLAUDE(R.string.kit_agent_claude, R.string.kit_agent_claude_about, SetupStep.CLAUDE, 1500L << 20),
    AGY(R.string.kit_agent_agy, R.string.kit_agent_agy_about, SetupStep.AGY, 500L << 20);

    @StringRes final int title;
    @StringRes final int about;
    final SetupStep step;
    /** Free storage to ask for before installing, including the packages it needs. */
    final long bytesNeeded;

    Agent(@StringRes int title, @StringRes int about, SetupStep step, long bytesNeeded) {
        this.title = title;
        this.about = about;
        this.step = step;
        this.bytesNeeded = bytesNeeded;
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

    private static File claudeCurrent() {
        return new File(TermuxConstants.TERMUX_HOME_DIR_PATH, ".local/share/claude-native/current");
    }

}
