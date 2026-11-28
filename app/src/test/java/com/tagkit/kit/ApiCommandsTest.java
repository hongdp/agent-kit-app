package com.tagkit.kit;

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
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.concurrent.TimeUnit;

/**
 * Runs the real commands of the built-in API (fork/assets/tagkit/api) with this machine's
 * bash, against a stand-in for the app: a "termux-am" on the path that records what it was sent
 * and answers through the pipe the command named, as {@link ApiReceiver} does.
 */
public class ApiCommandsTest {

    @Rule public final TemporaryFolder mFolder = new TemporaryFolder();

    private File mBin, mTmp, mSent;

    /** Plays the app. $ANSWER is what to write to the pipe; empty means never answer. */
    private static final String AM =
        "#!/bin/bash\n" +
        "printf '%s\\n' \"$@\" > \"$SENT/args\"\n" +
        "out=; in=\n" +
        "while [ $# -gt 0 ]; do\n" +
        "  if [ \"$1\" = --es ] && [ \"$2\" = out ]; then out=$3; fi\n" +
        "  if [ \"$1\" = --es ] && [ \"$2\" = in ]; then in=$3; fi\n" +
        "  shift\n" +
        "done\n" +
        "[ -n \"$in\" ] && cp \"$in\" \"$SENT/in\"\n" +
        "[ -n \"$ANSWER\" ] && (printf '%b' \"$ANSWER\" > \"$out\" &)\n" +
        "exit ${AM_STATUS:-0}\n";

    private static final class Result {
        int status;
        String out, err;
    }

    @Before
    public void setUp() throws IOException {
        mBin = mFolder.newFolder("path");
        mTmp = mFolder.newFolder("tmp");
        mSent = mFolder.newFolder("sent");
        File am = new File(mBin, "termux-am");
        Files.write(am.toPath(), AM.getBytes(StandardCharsets.UTF_8));
        Assert.assertTrue(am.setExecutable(true));
    }

    private static File commands() {
        // Gradle runs tests in the module's folder
        File folder = new File("../fork/assets/tagkit/api/bin");
        Assert.assertTrue("commands not found at " + folder.getAbsolutePath(), folder.isDirectory());
        return folder;
    }

    private Result run(String answer, String stdin, String command, String... arguments) throws Exception {
        String[] line = new String[arguments.length + 2];
        line[0] = "bash";
        line[1] = new File(commands(), command).getPath();
        System.arraycopy(arguments, 0, line, 2, arguments.length);
        ProcessBuilder builder = new ProcessBuilder(line);
        builder.environment().put("PATH", mBin.getPath() + ":" + System.getenv("PATH"));
        builder.environment().put("TMPDIR", mTmp.getPath());
        builder.environment().put("SENT", mSent.getPath());
        builder.environment().put("ANSWER", answer);
        builder.environment().put("KIT_API_TIMEOUT", "1");
        Process process = builder.start();
        try (OutputStream in = process.getOutputStream()) {
            in.write(stdin.getBytes(StandardCharsets.UTF_8));
        }
        Result result = new Result();
        result.out = read(process.getInputStream());
        result.err = read(process.getErrorStream());
        Assert.assertTrue("the command did not end", process.waitFor(20, TimeUnit.SECONDS));
        result.status = process.exitValue();
        return result;
    }

    private static String read(InputStream stream) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        byte[] buffer = new byte[4096];
        int n;
        while ((n = stream.read(buffer)) != -1) bytes.write(buffer, 0, n);
        return new String(bytes.toByteArray(), StandardCharsets.UTF_8);
    }

    private String sent(String name) throws IOException {
        return new String(Files.readAllBytes(new File(mSent, name).toPath()), StandardCharsets.UTF_8);
    }

    @Test
    public void clipboardSetSendsItsArgumentsAsTheText() throws Exception {
        Result result = run("ok\\n", "", "termux-clipboard-set", "hello", "phone");
        Assert.assertEquals(result.err, 0, result.status);
        Assert.assertEquals("hello phone", sent("in"));
        String args = sent("args");
        Assert.assertTrue(args, args.contains("com.tagkit/.kit.ApiReceiver\n"));
        Assert.assertTrue(args, args.contains("--es\nmethod\nclipboard-set\n"));
        Assert.assertTrue(args, args.contains("--ez\nclear\nfalse\n"));
    }

    @Test
    public void clipboardSetSendsStandardInputExactly() throws Exception {
        String text = "line one\n  \"quoted\" $HOME 中文\nline three\n\n";
        Result result = run("ok\\n", text, "termux-clipboard-set");
        Assert.assertEquals(result.err, 0, result.status);
        Assert.assertEquals(text, sent("in"));
    }

    @Test
    public void clipboardSetWithNothingAsksToClear() throws Exception {
        Result result = run("ok\\n", "", "termux-clipboard-set");
        Assert.assertEquals(result.err, 0, result.status);
        Assert.assertTrue(sent("args").contains("--ez\nclear\ntrue\n"));
        Assert.assertFalse(new File(mSent, "in").exists());
    }

    @Test
    public void clipboardGetPrintsTheAnswerWithoutItsFirstLine() throws Exception {
        Result result = run("ok\\nfirst\\nsecond\\n", "", "termux-clipboard-get");
        Assert.assertEquals(0, result.status);
        Assert.assertEquals("first\nsecond\n", result.out);
    }

    @Test
    public void anErrorFromTheAppIsAMessageAndAFailure() throws Exception {
        Result result = run("error Android only lets an app read the clipboard while it is on screen\\n", "", "termux-clipboard-get");
        Assert.assertEquals(1, result.status);
        Assert.assertEquals("", result.out);
        Assert.assertEquals("termux-clipboard-get: Android only lets an app read the clipboard while it is on screen\n", result.err);
    }

    @Test
    public void noAnswerEndsWithAMessageInsteadOfWaitingForEver() throws Exception {
        Result result = run("", "", "termux-battery-status");
        Assert.assertEquals(1, result.status);
        Assert.assertEquals("termux-battery-status: Agent Kit did not answer\n", result.err);
    }

    @Test
    public void notificationSendsTitleIdAndContent() throws Exception {
        Result result = run("ok\\n", "", "termux-notification", "-t", "Build done", "-c", "All 32 tests pass", "-i", "build", "--ongoing");
        Assert.assertEquals(result.err, 0, result.status);
        Assert.assertEquals("All 32 tests pass", sent("in"));
        String args = sent("args");
        Assert.assertTrue(args, args.contains("--es\ntitle\nBuild done\n"));
        Assert.assertTrue(args, args.contains("--es\nid\nbuild\n"));
        Assert.assertTrue(args, args.contains("--ez\nongoing\ntrue\n"));
    }

    @Test
    public void notificationRefusesAnOptionItDoesNotKnow() throws Exception {
        Result result = run("ok\\n", "", "termux-notification", "--sound");
        Assert.assertEquals(2, result.status);
        Assert.assertFalse("nothing may be sent", new File(mSent, "args").exists());
    }

    @Test
    public void nothingIsLeftInTheTemporaryFolder() throws Exception {
        run("ok\\n", "", "termux-clipboard-set", "x");
        run("", "", "termux-clipboard-get");
        Assert.assertEquals(0, mTmp.list().length);
    }

    @Test
    public void batteryStatusHasTheNamesOfTheTermuxCommand() {
        Assert.assertEquals(
            "{\n  \"health\": \"GOOD\",\n  \"percentage\": 82,\n  \"plugged\": \"PLUGGED_AC\",\n" +
            "  \"status\": \"CHARGING\",\n  \"temperature\": 31.5,\n  \"current\": -349000\n}\n",
            ApiFormat.battery(2, 82, 1, 2, 315, -349000));
        Assert.assertTrue(ApiFormat.battery(1, 5, 0, 3, 0, 0).contains("\"plugged\": \"UNPLUGGED\""));
        Assert.assertTrue(ApiFormat.battery(99, 5, 0, 99, 0, 0).contains("\"health\": \"UNKNOWN\""));
    }

}
