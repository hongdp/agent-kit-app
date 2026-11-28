package com.tagkit.kit;

import org.junit.After;
import org.junit.Assert;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

/**
 * Runs the receiver against the real command line it gives the user, with this machine's
 * bash and tar standing in for the two apps.
 */
public class ImportReceiverTest {

    @Rule public final TemporaryFolder mFolder = new TemporaryFolder();

    private final ExecutorService mExecutor = Executors.newCachedThreadPool();
    private File mSource, mTarget;
    private ImportReceiver mReceiver;

    /** What export-from-termux.sh does, reduced to the transfer: connect, send the token, send a tar stream. */
    private static final String SCRIPT =
        "exec 3<>/dev/tcp/127.0.0.1/$1 || exit 1\n" +
        "printf '%s\\n' \"$2\" >&3\n" +
        "tar -cf - -C \"$SOURCE\" . >&3\n" +
        "exec 3>&-\n";

    private static final class Recorder implements ImportReceiver.Listener {
        volatile boolean started;
        volatile long bytes;
        final List<String> output = Collections.synchronizedList(new ArrayList<>());
        @Override public void receiving() { started = true; }
        @Override public void progress(long bytes) { this.bytes = bytes; }
        @Override public void output(String line) { output.add(line); }
    }

    @Before
    public void setUp() throws IOException {
        mSource = mFolder.newFolder("source");
        mTarget = mFolder.newFolder("target");
        Files.write(new File(mSource, "note.txt").toPath(), "from the other app\n".getBytes(StandardCharsets.UTF_8));
        File nested = new File(mSource, ".config/tool");
        Assert.assertTrue(nested.mkdirs());
        Files.write(new File(nested, "big.bin").toPath(), new byte[3 * 1024 * 1024]);

        mReceiver = new ImportReceiver(SCRIPT.getBytes(StandardCharsets.UTF_8),
            Arrays.asList("tar", "-xpf", "-", "-C", mTarget.getPath()), null, mTarget);
        mReceiver.open();
    }

    @After
    public void tearDown() {
        mReceiver.close();
        mExecutor.shutdownNow();
    }

    private Future<Boolean> receiveInBackground(Recorder recorder) {
        Callable<Boolean> receive = () -> mReceiver.receive(recorder);
        return mExecutor.submit(receive);
    }

    private int runInBash(String command) throws IOException, InterruptedException {
        ProcessBuilder builder = new ProcessBuilder("bash", "-c", command).redirectErrorStream(true);
        builder.environment().put("SOURCE", mSource.getPath());
        Process process = builder.start();
        process.getOutputStream().close();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (InputStream in = process.getInputStream()) {
            byte[] buffer = new byte[4096];
            int n;
            while ((n = in.read(buffer)) != -1) out.write(buffer, 0, n);
        }
        Assert.assertTrue("bash did not finish", process.waitFor(30, TimeUnit.SECONDS));
        if (process.exitValue() != 0) System.err.println(out);
        return process.exitValue();
    }

    private void send(String text) throws IOException {
        try (Socket socket = new Socket("127.0.0.1", mReceiver.port())) {
            OutputStream out = socket.getOutputStream();
            out.write(text.getBytes(StandardCharsets.UTF_8));
            out.flush();
            // wait for the receiver to hang up
            socket.setSoTimeout(15_000);
            while (socket.getInputStream().read() != -1) { /* discard */ }
        }
    }

    @Test
    public void thePastedCommandFetchesTheScriptAndTheScriptDeliversTheFiles() throws Exception {
        Recorder recorder = new Recorder();
        Future<Boolean> result = receiveInBackground(recorder);

        Assert.assertEquals(0, runInBash(mReceiver.command()));

        Assert.assertTrue(result.get(30, TimeUnit.SECONDS));
        Assert.assertTrue(recorder.started);
        Assert.assertTrue("counted " + recorder.bytes, recorder.bytes > 3 * 1024 * 1024);
        Assert.assertEquals("from the other app\n",
            new String(Files.readAllBytes(new File(mTarget, "note.txt").toPath()), StandardCharsets.UTF_8));
        Assert.assertEquals(3 * 1024 * 1024, new File(mTarget, ".config/tool/big.bin").length());
    }

    @Test
    public void aConnectionWithoutTheTokenGetsNothingAndTheWaitGoesOn() throws Exception {
        Recorder recorder = new Recorder();
        Future<Boolean> result = receiveInBackground(recorder);

        send("000000000000000000000000 script\n");
        send("000000000000000000000000\nnot a tar stream");
        send("GET / HTTP/1.1\r\n\r\n");
        send("a first line that is much longer than any token and never seems to end, on and on and on\n");
        Assert.assertFalse(recorder.started);
        Assert.assertFalse(result.isDone());
        Assert.assertEquals(0, mTarget.list().length);

        // the right token still works afterwards
        Assert.assertEquals(0, runInBash(mReceiver.command()));
        Assert.assertTrue(result.get(30, TimeUnit.SECONDS));
    }

    @Test
    public void aStreamThatIsCutOffIsReportedAsIncomplete() throws Exception {
        Recorder recorder = new Recorder();
        Future<Boolean> result = receiveInBackground(recorder);

        // a tar header that promises more data than follows
        ProcessBuilder builder = new ProcessBuilder("tar", "-cf", "-", "-C", mSource.getPath(), ".");
        Process tar = builder.start();
        byte[] head = new byte[64 * 1024];
        int n = 0, read;
        try (InputStream in = tar.getInputStream()) {
            while (n < head.length && (read = in.read(head, n, head.length - n)) != -1) n += read;
        }
        tar.destroy();
        try (Socket socket = new Socket("127.0.0.1", mReceiver.port())) {
            OutputStream out = socket.getOutputStream();
            out.write((mReceiver.token() + "\n").getBytes(StandardCharsets.US_ASCII));
            out.write(head, 0, n);
            out.flush();
        }

        Assert.assertFalse(result.get(30, TimeUnit.SECONDS));
        Assert.assertTrue(recorder.started);
    }

    @Test
    public void closingEndsTheWait() throws Exception {
        Future<Boolean> result = receiveInBackground(new Recorder());
        Thread.sleep(200);
        mReceiver.close();
        try {
            result.get(10, TimeUnit.SECONDS);
            Assert.fail("receive returned after close");
        } catch (java.util.concurrent.ExecutionException e) {
            Assert.assertTrue(e.getCause() instanceof IOException);
        }
    }

}
