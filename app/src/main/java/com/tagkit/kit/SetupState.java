package com.tagkit.kit;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * What the setup is doing, for the setup screen to draw.
 *
 * There is one instance per process. The service's worker thread writes it and the screen
 * reads a copy on a timer, so the two never touch the same object and output that arrives
 * thousands of lines at a time costs the screen nothing.
 */
final class SetupState {

    enum Phase {
        /** Nothing is running and nothing is waiting to be looked at. */
        IDLE,
        /** Import: waiting for Termux to connect. */
        WAITING,
        /** Import: the data is arriving. */
        RECEIVING,
        RUNNING,
        FAILED,
        DONE
    }

    enum StepState {PENDING, RUNNING, DONE, FAILED}

    /** A step as the screen sees it. */
    static final class StepView {
        final SetupStep step;
        final StepState state;
        final String headline;
        final int percent;

        StepView(SetupStep step, StepState state, String headline, int percent) {
            this.step = step;
            this.state = state;
            this.headline = headline;
            this.percent = percent;
        }
    }

    /** Everything the screen needs, as it was at one moment. */
    static final class Snapshot {
        Phase phase;
        boolean isImport;
        List<StepView> steps;
        /** While waiting for Termux: the line to paste there. */
        String importCommand;
        long receivedBytes;
        /** After a failure: a code the screen has a sentence for, and the output that led to it. */
        String errorCode;
        String errorDetails;
        String log;
        /** Changes whenever anything above does. */
        long version;
    }

    private static final int LOG_LIMIT = 48 * 1024;
    private static final int ERROR_DETAIL_LINES = 12;

    private static final SetupState INSTANCE = new SetupState();

    static SetupState get() {
        return INSTANCE;
    }

    private Phase mPhase = Phase.IDLE;
    private boolean mIsImport;
    private List<SetupStep> mSteps = Collections.emptyList();
    private StepState[] mStates = new StepState[0];
    private int mCurrent = -1;
    private String mHeadline = "";
    private int mPercent = -1;
    private String mImportCommand;
    private long mReceivedBytes;
    private String mErrorCode;
    private String mErrorDetails;
    private final StringBuilder mLog = new StringBuilder();
    private final ArrayList<String> mStepLines = new ArrayList<>();
    private long mVersion;

    private SetupState() {}

    synchronized Phase phase() {
        return mPhase;
    }

    synchronized Snapshot snapshot() {
        Snapshot s = new Snapshot();
        s.phase = mPhase;
        s.isImport = mIsImport;
        s.steps = new ArrayList<>(mSteps.size());
        for (int i = 0; i < mSteps.size(); i++) {
            boolean current = i == mCurrent;
            s.steps.add(new StepView(mSteps.get(i), mStates[i], current ? mHeadline : "", current ? mPercent : -1));
        }
        s.importCommand = mImportCommand;
        s.receivedBytes = mReceivedBytes;
        s.errorCode = mErrorCode;
        s.errorDetails = mErrorDetails;
        s.log = mLog.toString();
        s.version = mVersion;
        return s;
    }

    synchronized long version() {
        return mVersion;
    }

    /** Starts over with a new list of steps, none of them run yet. */
    synchronized void begin(List<SetupStep> steps, boolean isImport) {
        mSteps = new ArrayList<>(steps);
        mStates = new StepState[steps.size()];
        java.util.Arrays.fill(mStates, StepState.PENDING);
        mIsImport = isImport;
        mCurrent = -1;
        mLog.setLength(0);
        mPhase = Phase.RUNNING;
        clearProgress();
        mErrorCode = mErrorDetails = null;
        mVersion++;
    }

    /** Marks a step as already done, for a setup that is being picked up after an interruption. */
    synchronized void markDone(SetupStep step) {
        int i = mSteps.indexOf(step);
        if (i >= 0) mStates[i] = StepState.DONE;
        mVersion++;
    }

    /**
     * Moves to the first step that has not succeeded and marks it as running.
     *
     * @return that step, or null when every step is done
     */
    synchronized SetupStep startNextStep() {
        mErrorCode = mErrorDetails = null;
        clearProgress();
        mCurrent = -1;
        for (int i = 0; i < mSteps.size(); i++) {
            if (mStates[i] != StepState.DONE) {
                mCurrent = i;
                break;
            }
        }
        mVersion++;
        if (mCurrent < 0) return null;
        mStates[mCurrent] = StepState.RUNNING;
        mPhase = Phase.RUNNING;
        return mSteps.get(mCurrent);
    }

    synchronized void stepDone() {
        if (mCurrent >= 0) mStates[mCurrent] = StepState.DONE;
        clearProgress();
        mVersion++;
    }

    synchronized void done() {
        mCurrent = -1;
        mPhase = Phase.DONE;
        mVersion++;
    }

    /**
     * Stops at the current step, or at the first unfinished one if none had started.
     *
     * @param details what to show under the error sentence; null for the step's last output
     */
    synchronized void fail(String code, String details) {
        if (mCurrent < 0) {
            for (int i = 0; i < mSteps.size() && mCurrent < 0; i++) {
                if (mStates[i] != StepState.DONE) mCurrent = i;
            }
        }
        if (mCurrent >= 0) mStates[mCurrent] = StepState.FAILED;
        mErrorCode = code;
        if (details == null) {
            int from = Math.max(0, mStepLines.size() - ERROR_DETAIL_LINES);
            StringBuilder tail = new StringBuilder();
            for (String line : mStepLines.subList(from, mStepLines.size())) tail.append(line).append('\n');
            details = tail.toString().trim();
        }
        mErrorDetails = details;
        mPhase = Phase.FAILED;
        mVersion++;
    }

    /** Back to showing nothing, when the user leaves a finished, failed or cancelled setup. */
    synchronized void reset() {
        mSteps = Collections.emptyList();
        mStates = new StepState[0];
        mCurrent = -1;
        mPhase = Phase.IDLE;
        mImportCommand = null;
        clearProgress();
        mErrorCode = mErrorDetails = null;
        mVersion++;
    }

    synchronized void waitingForImport(String command) {
        mImportCommand = command;
        mReceivedBytes = 0;
        mPhase = Phase.WAITING;
        mVersion++;
    }

    synchronized void receiving(long bytes) {
        mReceivedBytes = bytes;
        mPhase = Phase.RECEIVING;
        mVersion++;
    }

    synchronized void headline(String text) {
        mHeadline = text;
        mPercent = -1;
        mVersion++;
    }

    synchronized void percent(int percent) {
        if (percent == mPercent) return;
        mPercent = percent;
        mVersion++;
    }

    synchronized void log(String line) {
        mStepLines.add(line);
        if (mStepLines.size() > 4 * ERROR_DETAIL_LINES) mStepLines.subList(0, 2 * ERROR_DETAIL_LINES).clear();
        mLog.append(line).append('\n');
        if (mLog.length() > LOG_LIMIT) {
            // drop the oldest part, up to a line end
            int cut = mLog.indexOf("\n", mLog.length() - LOG_LIMIT * 3 / 4);
            mLog.delete(0, cut + 1);
        }
        mVersion++;
    }

    private void clearProgress() {
        mHeadline = "";
        mPercent = -1;
        mStepLines.clear();
    }

}
