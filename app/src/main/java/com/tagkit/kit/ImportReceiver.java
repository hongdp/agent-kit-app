package com.tagkit.kit;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.Closeable;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.List;
import java.util.Map;

/**
 * The receiving end of "Import from Termux".
 *
 * Android keeps each app's files private, so Termux has to send its data. This listens on
 * a port that only this phone can reach and understands two requests, each starting with
 * a one-time token so that another app on the phone cannot get in first:
 *
 * <pre>
 * TOKEN script\n      answered with the export script, which Termux then runs
 * TOKEN\n             followed by a tar stream, which is unpacked as it arrives
 * </pre>
 *
 * That is why the user pastes a single command into Termux and needs no file from us
 * there: the command fetches the script with the first request, and the script makes the
 * second. The data is not encrypted, which is acceptable for a connection that never
 * leaves the device.
 */
final class ImportReceiver implements Closeable {

    interface Listener {
        /** The stream has started. */
        void receiving();

        /** Bytes received so far. */
        void progress(long bytes);

        /** A line printed by the program that unpacks the stream. */
        void output(String line);
    }

    private static final int HANDSHAKE_TIMEOUT_MS = 10_000;
    private static final int STALLED_TIMEOUT_MS = 5 * 60_000;
    private static final String SCRIPT_REQUEST = " script";

    private final byte[] mScript;
    private final List<String> mUnpackCommand;
    private final Map<String, String> mEnvironment;
    private final File mWorkingDirectory;
    private final String mToken;
    private ServerSocket mServer;

    /**
     * @param script        what to answer a script request with
     * @param unpackCommand the program that reads the tar stream on its standard input
     * @param environment   its environment, or null to inherit this process's
     */
    ImportReceiver(byte[] script, List<String> unpackCommand, Map<String, String> environment, File workingDirectory) {
        mScript = script;
        mUnpackCommand = unpackCommand;
        mEnvironment = environment;
        mWorkingDirectory = workingDirectory;
        byte[] random = new byte[12];
        new SecureRandom().nextBytes(random);
        StringBuilder hex = new StringBuilder();
        for (byte b : random) hex.append(String.format("%02x", b));
        mToken = hex.toString();
    }

    void open() throws IOException {
        mServer = new ServerSocket(0, 4, InetAddress.getByAddress(new byte[]{127, 0, 0, 1}));
    }

    int port() {
        return mServer.getLocalPort();
    }

    String token() {
        return mToken;
    }

    /**
     * The line to paste into Termux. It needs only bash: it asks this receiver for the
     * export script and runs it with the port and token as arguments.
     */
    String command() {
        int port = port();
        return "bash <(exec 9<>/dev/tcp/127.0.0.1/" + port + "; echo " + mToken + SCRIPT_REQUEST
            + " >&9; cat <&9) " + port + " " + mToken;
    }

    /**
     * Waits for the stream and unpacks it. Connections that do not present the token are
     * dropped and the wait goes on.
     *
     * @return whether a whole stream arrived and was unpacked without error
     * @throws IOException when {@link #close()} is called while waiting
     */
    boolean receive(Listener listener) throws IOException, InterruptedException {
        byte[] token = mToken.getBytes(StandardCharsets.US_ASCII);
        byte[] scriptRequest = (mToken + SCRIPT_REQUEST).getBytes(StandardCharsets.US_ASCII);
        while (true) {
            try (Socket socket = mServer.accept()) {
                socket.setSoTimeout(HANDSHAKE_TIMEOUT_MS);
                InputStream in = new BufferedInputStream(socket.getInputStream(), 1 << 16);
                byte[] first;
                try {
                    first = readLine(in, scriptRequest.length + 1);
                } catch (IOException e) {
                    continue;
                }
                if (MessageDigest.isEqual(first, scriptRequest)) {
                    try {
                        OutputStream out = socket.getOutputStream();
                        out.write(mScript);
                        out.flush();
                    } catch (IOException e) {
                        // the other side went away; it can ask again
                    }
                } else if (MessageDigest.isEqual(first, token)) {
                    socket.setSoTimeout(STALLED_TIMEOUT_MS);
                    listener.receiving();
                    return unpack(in, listener);
                }
            }
        }
    }

    /** Stops listening. A {@link #receive} that is waiting ends with an exception. */
    @Override
    public void close() {
        try {
            if (mServer != null) mServer.close();
        } catch (IOException e) {
            // nothing to do
        }
    }

    private boolean unpack(InputStream in, Listener listener) throws IOException, InterruptedException {
        ProcessBuilder builder = new ProcessBuilder(mUnpackCommand).redirectErrorStream(true).directory(mWorkingDirectory);
        if (mEnvironment != null) {
            builder.environment().clear();
            builder.environment().putAll(mEnvironment);
        }
        Process process = builder.start();

        Thread output = new Thread(() -> {
            OutputParser parser = new OutputParser(new OutputParser.Sink() {
                @Override public void headline(String text) {}
                @Override public void line(String text) { listener.output(text); }
                @Override public void progress(String text) {}
                @Override public void percent(int percent) {}
            });
            byte[] buffer = new byte[4096];
            try (InputStream from = process.getInputStream()) {
                int n;
                while ((n = from.read(buffer)) != -1) parser.feed(buffer, 0, n);
            } catch (IOException e) {
                // the process ended
            }
            parser.finish();
        }, "import-unpack-output");
        output.start();

        boolean complete = false;
        try (OutputStream to = process.getOutputStream()) {
            byte[] buffer = new byte[1 << 16];
            long total = 0;
            int n;
            while ((n = in.read(buffer)) != -1) {
                to.write(buffer, 0, n);
                total += n;
                listener.progress(total);
            }
            complete = true;
        } catch (SocketTimeoutException e) {
            listener.output("No data arrived for " + STALLED_TIMEOUT_MS / 60_000 + " minutes.");
        } catch (IOException e) {
            // Either the sender went away or the unpacking program stopped reading; its
            // own output, already passed on, says which.
            listener.output("The transfer was cut off: " + e.getMessage());
        }
        if (!complete) process.destroy();
        int status = process.waitFor();
        output.join();
        return complete && status == 0;
    }

    /** Reads up to and excluding a line feed. Fails if the line is longer than {@code max} bytes. */
    private static byte[] readLine(InputStream in, int max) throws IOException {
        ByteArrayOutputStream line = new ByteArrayOutputStream();
        while (true) {
            int b = in.read();
            if (b == -1) throw new IOException("closed before the first line ended");
            if (b == '\n') return line.toByteArray();
            if (line.size() >= max) throw new IOException("first line too long");
            line.write(b);
        }
    }

}
