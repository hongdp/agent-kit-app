package com.tagkit.kit;

import android.os.Build;

import androidx.annotation.Nullable;
import androidx.annotation.StringRes;

import com.tagkit.R;
import com.tagkit.shared.termux.TermuxConstants;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.regex.Pattern;

/** An agent the setup can install. */
enum Agent {

    CLAUDE(R.string.kit_agent_claude, R.string.kit_agent_claude_about, SetupStep.CLAUDE, 1500L << 20,
        "https://(?:[\\w-]+\\.)*(?:claude\\.ai|anthropic\\.com)/\\S+",
        "https://claude\\.ai/code\\?environment=[\\w-]+", "com.anthropic.claude", "Claude", "https://claude.ai/code"),
    AGY(R.string.kit_agent_agy, R.string.kit_agent_agy_about, SetupStep.AGY, 500L << 20,
        "https://(?:[\\w-]+\\.)*(?:google\\.com|antigravity\\.google)/\\S+",
        "https://antigravity\\.google(?:\\.com)?/r/[\\w-]+", null, null, "https://antigravity.google.com/"),
    CODEX(R.string.kit_agent_codex, R.string.kit_agent_codex_about, SetupStep.CODEX, 1500L << 20,
        "https://(?:[\\w-]+\\.)*(?:openai\\.com|chatgpt\\.com)/\\S+",
        null, "com.openai.chatgpt", "ChatGPT", "https://chatgpt.com/codex");

    @StringRes final int title;
    @StringRes final int about;
    final SetupStep step;
    /** Free storage to ask for before installing, including the packages it needs. */
    final long bytesNeeded;
    /** Matches the address of the agent's sign-in page in what its sign-in command prints. */
    final Pattern signInPage;
    /** Matches the address its remote-control command prints for reaching this phone's sessions, if any. */
    @Nullable final Pattern remoteLink;
    /** The app the user drives the agent from, if there is one; else it is a web page. */
    @Nullable final String clientApp;
    /** Name of {@link #clientApp} shown on the "Open … app" button. */
    @Nullable final String clientAppName;
    /** The web page to drive the agent from when no address for this phone is known. */
    final String clientPage;

    Agent(@StringRes int title, @StringRes int about, SetupStep step, long bytesNeeded, String signInPage,
          @Nullable String remoteLink, @Nullable String clientApp, @Nullable String clientAppName, String clientPage) {
        this.title = title;
        this.about = about;
        this.step = step;
        this.bytesNeeded = bytesNeeded;
        this.signInPage = Pattern.compile(signInPage);
        this.remoteLink = remoteLink == null ? null : Pattern.compile(remoteLink);
        this.clientApp = clientApp;
        this.clientAppName = clientAppName;
        this.clientPage = clientPage;
    }

    /** Whether every start of it has a session bus started that stays behind; see {@link SessionBuses}. */
    boolean leavesSessionBus() {
        return this == AGY;
    }

    /** Whether this phone can run it. Claude Code is arm64-only; Codex CLI is 64-bit only. */
    boolean supported() {
        String abi = Build.SUPPORTED_ABIS[0];
        switch (this) {
            case CLAUDE:
                return "arm64-v8a".equals(abi);
            case CODEX:
                return "arm64-v8a".equals(abi) || "x86_64".equals(abi);
            default:
                return true;
        }
    }

    boolean installed() {
        switch (this) {
            case CLAUDE:
                // the wrapper on the path and a downloaded version for it to start
                return new File(TermuxConstants.TERMUX_BIN_PREFIX_DIR_PATH, "claude").exists()
                    && new File(claudeCurrent(), "claude").exists();
            case AGY:
                return new File(TermuxConstants.TERMUX_HOME_DIR_PATH, ".local/bin/agy").exists();
            case CODEX:
                return new File(TermuxConstants.TERMUX_BIN_PREFIX_DIR_PATH, "codex").exists();
            default:
                return false;
        }
    }

    /** The installed version if it can be told without starting the agent, else null. */
    String version() {
        switch (this) {
            case CLAUDE:
                try {
                    // "current" is a link to a folder named after the version
                    String name = claudeCurrent().getCanonicalFile().getName();
                    return name.equals("current") ? null : name;
                } catch (IOException e) {
                    return null;
                }
            case CODEX:
                return dpkgVersion(new File(TermuxConstants.TERMUX_PREFIX_DIR_PATH, "var/lib/dpkg/status"), "codex");
            default:
                return null;
        }
    }

    /**
     * Reads an installed package's version from dpkg's status file without starting any
     * process. Returns null if the file is missing or the package is not installed.
     */
    @Nullable
    static String dpkgVersion(File statusFile, String packageName) {
        if (!statusFile.isFile()) return null;
        try (BufferedReader reader = new BufferedReader(
            new InputStreamReader(new FileInputStream(statusFile), StandardCharsets.UTF_8))) {
            boolean matches = false, installed = false;
            String version = null;
            String line;
            while ((line = reader.readLine()) != null) {
                if (line.isEmpty()) {
                    if (matches && installed && version != null) return version;
                    matches = false;
                    installed = false;
                    version = null;
                } else if (line.startsWith("Package: ")) {
                    matches = packageName.equals(line.substring("Package: ".length()).trim());
                } else if (matches && line.startsWith("Status: ")) {
                    installed = line.trim().endsWith(" installed");
                } else if (matches && line.startsWith("Version: ")) {
                    version = line.substring("Version: ".length()).trim();
                }
            }
            return matches && installed ? version : null;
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
            case CODEX:
                // On Android, "codex login" panics inside webbrowser/ndk-context; this helper
                // starts the same localhost OAuth callback server via "codex app-server" with
                // open_browser=false.
                return new String[]{TermuxConstants.TERMUX_BIN_PREFIX_DIR_PATH + "/bash",
                    TermuxConstants.TERMUX_FILES_DIR_PATH + "/tagkit/codex/login.sh"};
            default:
                throw new AssertionError(this);
        }
    }

    /**
     * The command that makes the agent reachable from the user's other devices and keeps
     * running: the Claude app for Claude Code, a web page for Antigravity CLI, the ChatGPT
     * app or web page for Codex CLI.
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
                // "agy remote-control start" refuses on Android because there is no OS service
                // manager (systemd/launchd), so AgentService supervises its foreground entry
                // point directly. Unlike interactive "agy --remote-control", serve reuses one
                // persistent installation_uuid and cliRemoteControlHostname across restarts
                // instead of leaving an offline entry behind on every start.
                return new String[]{TermuxConstants.TERMUX_HOME_DIR_PATH + "/.local/bin/agy",
                    "remote-control", "serve"};
            case CODEX:
                // On Android, "codex remote-control --no-daemon" creates a Unix socket under /tmp,
                // which fails Codex's socket-parent ownership check; this helper enables remote
                // control through "codex app-server --stdio" instead.
                return new String[]{TermuxConstants.TERMUX_BIN_PREFIX_DIR_PATH + "/bash",
                    TermuxConstants.TERMUX_FILES_DIR_PATH + "/tagkit/codex/remote-control.sh"};
            default:
                throw new AssertionError(this);
        }
    }

    /** Whether {@link #signInCommand()} ends by itself once the user is signed in. */
    boolean signInCommandEnds() {
        return this == CLAUDE || this == CODEX;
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
        return this == CLAUDE || this == CODEX;
    }

    /** Whether the sign-in command also accepts a pasted code on standard input. */
    boolean signInAcceptsCode() {
        return this != CODEX;
    }

    /** Whether remote control needs a manual pairing code to add another device. */
    boolean supportsPairing() {
        return this == CODEX;
    }

    /** The file the agent keeps its sign-in in; it is written when a sign-in succeeds. */
    File credentials() {
        switch (this) {
            case CLAUDE:
                return new File(TermuxConstants.TERMUX_HOME_DIR_PATH, ".claude/.credentials.json");
            case AGY:
                return new File(TermuxConstants.TERMUX_HOME_DIR_PATH, ".gemini/antigravity-cli/antigravity-oauth-token");
            case CODEX:
                return new File(TermuxConstants.TERMUX_HOME_DIR_PATH, ".codex/auth.json");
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

    /**
     * What uninstalling removes when {@link #uninstallCommand()} is null: the program, not
     * what it has stored. Settings, history and the sign-in stay where the agent keeps them.
     */
    List<File> programFiles() {
        switch (this) {
            case CLAUDE:
                return Arrays.asList(
                    new File(TermuxConstants.TERMUX_HOME_DIR_PATH, ".local/share/claude-native"),
                    new File(TermuxConstants.TERMUX_BIN_PREFIX_DIR_PATH, "claude"),
                    new File(TermuxConstants.TERMUX_BIN_PREFIX_DIR_PATH, "claude-termux-update"));
            case AGY:
                return Collections.singletonList(new File(TermuxConstants.TERMUX_HOME_DIR_PATH, ".local/bin/agy"));
            case CODEX:
                return Collections.emptyList();
            default:
                throw new AssertionError(this);
        }
    }

    /**
     * The command that removes the agent when it was installed through apt, or null to
     * remove {@link #programFiles()} directly.
     */
    @Nullable
    String[] uninstallCommand() {
        return this == CODEX
            ? new String[]{TermuxConstants.TERMUX_BIN_PREFIX_DIR_PATH + "/apt-get", "-y",
                "-o", "DPkg::Lock::Timeout=60", "remove", "codex"}
            : null;
    }

    /**
     * The command that signs the agent out, or null if it has none; then removing
     * {@link #credentials()} is the way.
     */
    @Nullable
    String[] signOutCommand() {
        switch (this) {
            case CLAUDE:
                return new String[]{TermuxConstants.TERMUX_BIN_PREFIX_DIR_PATH + "/claude", "auth", "logout"};
            case CODEX:
                return new String[]{TermuxConstants.TERMUX_BIN_PREFIX_DIR_PATH + "/codex", "logout"};
            default:
                return null;
        }
    }

    private static File claudeCurrent() {
        return new File(TermuxConstants.TERMUX_HOME_DIR_PATH, ".local/share/claude-native/current");
    }

}
