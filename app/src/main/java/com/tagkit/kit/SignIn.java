package com.tagkit.kit;

import androidx.annotation.Nullable;

import com.tagkit.app.TermuxService;
import com.tagkit.shared.logger.Logger;
import com.tagkit.shared.termux.TermuxConstants;
import com.tagkit.shared.termux.shell.command.runner.terminal.TermuxSession;
import com.tagkit.terminal.TerminalSession;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Set;

/**
 * One sign-in of an agent, driven from the setup screen instead of a terminal.
 *
 * Both agents sign in the same way: a command prints the address of a sign-in page and
 * then waits, either for the browser to report back by itself or for a code the page
 * shows. That command needs a terminal, so it runs in an ordinary terminal session of the
 * app, which also gives it what the app's sessions have: a foreground service, and with
 * it network access while the user is in the browser. Nobody has to look at that session.
 * This class reads the address off its screen and types the code into it. The session is
 * in the terminal's list like any other, so a user who prefers to can finish there.
 *
 * All of it runs on the main thread, where a session's screen is updated.
 */
final class SignIn {

    enum State {
        /** The command is running and has not printed the address yet. */
        STARTING,
        /** The address is known; the rest is up to the user. */
        WAITING,
        SUCCEEDED,
        FAILED
    }

    /**
     * Wide enough for the address of a sign-in page to stay on one line: a command that
     * draws its own screen breaks a long address at the terminal's width, and Google's is
     * close to a thousand characters.
     */
    private static final int COLUMNS = 2000;
    private static final int ROWS = 50;
    private static final String SESSION_NAME = "sign-in";

    private static SignIn sCurrent;

    /** The sign-in that is going on or whose result has not been looked at yet, if any. */
    @Nullable
    static SignIn current() {
        return sCurrent;
    }

    final Agent agent;
    private final TerminalSession mSession;
    private final long mStarted = System.currentTimeMillis();
    private State mState = State.STARTING;
    private String mPage;
    private String mScreen = "";
    private boolean mPageOpened;
    private boolean mCodeSubmitted;
    private boolean mMenuAnswered;
    /** The session buses there were before the command was started, if it leaves one behind. */
    @Nullable private Set<Integer> mBusesBefore;

    private SignIn(Agent agent, TerminalSession session) {
        this.agent = agent;
        mSession = session;
    }

    /**
     * Starts the agent's sign-in command in a new terminal session.
     *
     * @return the sign-in, or null if the session could not be created
     */
    @Nullable
    static SignIn start(TermuxService service, Agent agent) {
        if (sCurrent != null) sCurrent.end();

        if (agent == Agent.CODEX) {
            // Keep the login helper up to date even if Codex was imported or installed in a terminal.
            File helper = new File(service.getFilesDir(), "tagkit/codex/login.sh");
            try {
                File dir = helper.getParentFile();
                if (dir != null && !dir.isDirectory() && !dir.mkdirs()) throw new IOException("cannot create " + dir);
                KitAssets.copy(service.getAssets(), "tagkit/codex/login.sh", helper);
            } catch (IOException e) {
                Logger.logStackTraceWithMessage("SignIn", "Cannot copy Codex login helper", e);
                return null;
            }
        }

        // The screen opens the page when the address appears, so that it happens once and
        // while this app is in front. BROWSER keeps the command from opening it as well.
        Set<Integer> busesBefore = agent.leavesSessionBus() ? SessionBuses.running() : null;
        List<String> arguments = new ArrayList<>();
        arguments.add("BROWSER=" + TermuxConstants.TERMUX_BIN_PREFIX_DIR_PATH + "/true");
        arguments.addAll(Arrays.asList(agent.signInCommand()));
        TermuxSession session = service.createTermuxSession(TermuxConstants.TERMUX_BIN_PREFIX_DIR_PATH + "/env",
            arguments.toArray(new String[0]), null, TermuxConstants.TERMUX_HOME_DIR_PATH, false, SESSION_NAME);
        if (session == null) return null;

        // A session starts its program when it first learns its size, which normally
        // happens when it is shown. This one is not shown.
        session.getTerminalSession().updateSize(COLUMNS, ROWS, 10, 20);
        sCurrent = new SignIn(agent, session.getTerminalSession());
        sCurrent.mBusesBefore = busesBefore;
        return sCurrent;
    }

    /** Looks at the session again. Call regularly while the sign-in is on screen. */
    void update() {
        if (mState == State.SUCCEEDED || mState == State.FAILED) return;

        if (mSession.getEmulator() != null) {
            mScreen = mSession.getEmulator().getScreen().getTranscriptTextWithFullLinesJoined();
            mPage = SignInOutput.findPage(mScreen, agent.signInPage);
            // The user has already said what they want by tapping "Sign in" here.
            String menu = agent.signInMenu();
            if (menu != null && !mMenuAnswered && mPage == null && mScreen.contains(menu)) {
                mSession.write("\r");
                mMenuAnswered = true;
            }
        }

        if (!mSession.isRunning()) {
            mState = mSession.getExitStatus() == 0 && agent.signedIn() ? State.SUCCEEDED : State.FAILED;
            endBuses();
        } else if (!agent.signInCommandEnds() && agent.credentials().lastModified() >= mStarted) {
            // This command goes on to its normal screen after signing in; nobody is going
            // to use it there.
            mState = State.SUCCEEDED;
            mSession.finishIfRunning();
            endBuses();
        } else {
            mState = mPage != null ? State.WAITING : State.STARTING;
        }
    }

    State state() {
        return mState;
    }

    /** The address of the sign-in page, once the command has printed it. */
    @Nullable
    String page() {
        return mPage;
    }

    /** The end of what the command has printed: what was wrong with a code, or why it gave up. */
    String lastLines(int count) {
        return SignInOutput.lastLines(mScreen, agent.signInPage, count);
    }

    /** Whether the user has sent a code, and so is waiting to hear what the command made of it. */
    boolean codeSubmitted() {
        return mCodeSubmitted;
    }

    /**
     * Whether the page still has to be opened for the user. True once, the first time it
     * is asked after the address is known.
     */
    boolean takePageToOpen() {
        if (mPage == null || mPageOpened) return false;
        mPageOpened = true;
        return true;
    }

    /** Types the code from the sign-in page into the command, as the user would. */
    void submitCode(String code) {
        if (!mSession.isRunning()) return;
        mSession.write(code.trim() + "\r");
        mCodeSubmitted = true;
    }

    /** Stops the command if it is still running and forgets this sign-in. */
    void end() {
        mSession.finishIfRunning();
        endBuses();
        if (sCurrent == this) sCurrent = null;
    }

    private void endBuses() {
        if (mBusesBefore != null) SessionBuses.endStartedSince(mBusesBefore);
        mBusesBefore = null;
    }

}
