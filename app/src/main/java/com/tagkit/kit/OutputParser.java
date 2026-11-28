package com.tagkit.kit;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Turns the raw output of a setup script into what the setup screen shows.
 *
 * The scripts (fork/assets/tagkit) mark two kinds of line: "==> text" says what the step is
 * doing now, and "@@error CODE" says why it failed. A line that ends in a carriage return
 * is a progress display that overwrites itself (curl's bar), so it is shown but not kept.
 */
final class OutputParser {

    interface Sink {
        /** What the step is doing now. */
        void headline(String text);

        /** A finished line of output, for the log. */
        void line(String text);

        /** The latest state of a line that keeps overwriting itself. */
        void progress(String text);

        /** A percentage found at the end of a line, 0 to 100. */
        void percent(int percent);
    }

    private static final String HEADLINE = "==> ";
    private static final String ERROR = "@@error ";
    private static final int MAX_LINE_BYTES = 8192;
    private static final Pattern ANSI = Pattern.compile("\u001B\\[[0-9;?]*[ -/]*[@-~]");
    private static final Pattern PERCENT = Pattern.compile("(\\d{1,3})(?:\\.\\d+)?\\s?%\\s*$");

    private final Sink mSink;
    private final ByteArrayOutputStream mLine = new ByteArrayOutputStream();
    private boolean mAfterCarriageReturn;
    private String mErrorCode;

    OutputParser(Sink sink) {
        mSink = sink;
    }

    /** The code from the last "@@error" line, or null if the script gave none. */
    String errorCode() {
        return mErrorCode;
    }

    void feed(byte[] buffer, int offset, int length) {
        for (int i = offset; i < offset + length; i++) {
            byte b = buffer[i];
            if (b == '\n') {
                // "\r\n" is an ordinary line end
                mAfterCarriageReturn = false;
                emit(true);
            } else {
                if (mAfterCarriageReturn) {
                    mAfterCarriageReturn = false;
                    emit(false);
                }
                if (b == '\r') {
                    mAfterCarriageReturn = true;
                } else {
                    mLine.write(b);
                    if (mLine.size() >= MAX_LINE_BYTES) emit(false);
                }
            }
        }
    }

    /** Call when the output has ended, to pass on a last line that had no line end. */
    void finish() {
        emit(!mAfterCarriageReturn);
        mAfterCarriageReturn = false;
    }

    private void emit(boolean complete) {
        String text = ANSI.matcher(new String(mLine.toByteArray(), StandardCharsets.UTF_8)).replaceAll("");
        mLine.reset();
        if (text.trim().isEmpty()) return;

        Matcher percent = PERCENT.matcher(text);
        if (percent.find()) {
            int value = Integer.parseInt(percent.group(1));
            if (value <= 100) mSink.percent(value);
        }

        if (!complete) {
            mSink.progress(text.trim());
        } else if (text.startsWith(ERROR)) {
            mErrorCode = text.substring(ERROR.length()).trim();
        } else {
            if (text.startsWith(HEADLINE)) mSink.headline(text.substring(HEADLINE.length()).trim());
            mSink.line(text);
        }
    }

}
