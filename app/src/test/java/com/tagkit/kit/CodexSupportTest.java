package com.tagkit.kit;

import org.junit.Assert;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.concurrent.TimeUnit;

/** Tests Codex CLI version lookup and the real codex/login.sh helper against a stand-in codex binary. */
public class CodexSupportTest {

    @Rule public final TemporaryFolder mFolder = new TemporaryFolder();

    private static final class Result {
        int status;
        String out, err;
    }

    private static File loginScript() {
        File script = new File("../fork/assets/tagkit/codex/login.sh");
        Assert.assertTrue("login.sh not found at " + script.getAbsolutePath(), script.isFile());
        return script;
    }

    private static File remoteControlScript() {
        File script = new File("../fork/assets/tagkit/codex/remote-control.sh");
        Assert.assertTrue("remote-control.sh not found at " + script.getAbsolutePath(), script.isFile());
        return script;
    }

    private Result runScript(File script, String fakeCodexBody) throws Exception {
        return runScriptWithInput(script, fakeCodexBody, null);
    }

    private Result runScriptWithInput(File script, String fakeCodexBody, String stdin) throws Exception {
        File fake = mFolder.newFile("fake-codex-" + System.nanoTime());
        Files.write(fake.toPath(), ("#!/bin/bash\n" + fakeCodexBody).getBytes(StandardCharsets.UTF_8));
        Assert.assertTrue(fake.setExecutable(true));

        ProcessBuilder builder = new ProcessBuilder("bash", script.getPath());
        builder.environment().put("CODEX", fake.getPath());
        Process process = builder.start();
        if (stdin != null) {
            process.getOutputStream().write(stdin.getBytes(StandardCharsets.UTF_8));
            process.getOutputStream().flush();
        }
        process.getOutputStream().close();

        Result result = new Result();
        final String[] out = new String[1];
        final String[] err = new String[1];
        Thread outThread = new Thread(() -> {
            try { out[0] = read(process.getInputStream()); } catch (IOException ignored) {}
        });
        Thread errThread = new Thread(() -> {
            try { err[0] = read(process.getErrorStream()); } catch (IOException ignored) {}
        });
        outThread.start();
        errThread.start();
        boolean ended = process.waitFor(15, TimeUnit.SECONDS);
        if (!ended) process.destroyForcibly();
        outThread.join(2_000);
        errThread.join(2_000);
        Assert.assertTrue(script.getName() + " did not end (out=" + out[0] + ", err=" + err[0] + ")", ended);
        result.out = out[0] == null ? "" : out[0];
        result.err = err[0] == null ? "" : err[0];
        result.status = process.exitValue();
        return result;
    }

    private Result runLogin(String fakeCodexBody) throws Exception {
        return runScript(loginScript(), fakeCodexBody);
    }

    private static String read(InputStream stream) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        byte[] buffer = new byte[4096];
        int n;
        while ((n = stream.read(buffer)) != -1) bytes.write(buffer, 0, n);
        return new String(bytes.toByteArray(), StandardCharsets.UTF_8);
    }

    @Test
    public void dpkgVersionReadsInstalledPackage() throws IOException {
        File status = mFolder.newFile("status");
        Files.write(status.toPath(), (
            "Package: ripgrep\n" +
            "Status: install ok installed\n" +
            "Version: 14.1.1\n\n" +
            "Package: codex\n" +
            "Status: install ok installed\n" +
            "Architecture: aarch64\n" +
            "Version: 0.172.0\n\n" +
            "Package: jq\n" +
            "Status: install ok installed\n" +
            "Version: 1.7.1\n"
        ).getBytes(StandardCharsets.UTF_8));
        Assert.assertEquals("0.172.0", Agent.dpkgVersion(status, "codex"));
        Assert.assertEquals("1.7.1", Agent.dpkgVersion(status, "jq"));
        Assert.assertNull(Agent.dpkgVersion(status, "missing"));
    }

    @Test
    public void dpkgVersionIgnoresRemovedPackagesAndMissingFile() throws IOException {
        File status = mFolder.newFile("status-removed");
        Files.write(status.toPath(), (
            "Package: codex\n" +
            "Status: deinstall ok config-files\n" +
            "Version: 0.172.0\n"
        ).getBytes(StandardCharsets.UTF_8));
        Assert.assertNull(Agent.dpkgVersion(status, "codex"));
        Assert.assertNull(Agent.dpkgVersion(new File(mFolder.getRoot(), "does-not-exist"), "codex"));
    }

    @Test
    public void loginScriptPrintsAuthUrlAndSucceedsOnMatchingCompletion() throws Exception {
        String fake =
            "while IFS= read -r line; do\n" +
            "  case \"$line\" in\n" +
            "    *'\"method\":\"initialize\"'*)\n" +
            "      echo '{\"id\":1,\"result\":{\"userAgent\":\"test\"}}'\n" +
            "      ;;\n" +
            "    *'\"method\":\"account/login/start\"'*)\n" +
            "      echo '{\"method\":\"configWarning\",\"params\":{\"summary\":\"ignore\"}}'\n" +
            "      echo '{\"id\":2,\"result\":{\"type\":\"chatgpt\",\"loginId\":\"id-2\",\"authUrl\":\"https://auth.openai.com/oauth/authorize?state=ok\"}}'\n" +
            "      echo '{\"method\":\"account/login/completed\",\"params\":{\"loginId\":\"other\",\"success\":false,\"error\":\"stale\"}}'\n" +
            "      echo '{\"method\":\"account/login/completed\",\"params\":{\"loginId\":\"id-2\",\"success\":true,\"error\":null}}'\n" +
            "      ;;\n" +
            "  esac\n" +
            "done\n";
        Result result = runLogin(fake);
        Assert.assertEquals(result.err, 0, result.status);
        Assert.assertEquals(
            "https://auth.openai.com/oauth/authorize?state=ok",
            SignInOutput.findPage(result.out, Agent.CODEX.signInPage));
        Assert.assertTrue(result.out, result.out.contains("Successfully logged in"));
    }

    @Test
    public void loginScriptFailsWithServerErrorMessage() throws Exception {
        String fake =
            "while IFS= read -r line; do\n" +
            "  case \"$line\" in\n" +
            "    *'\"method\":\"initialize\"'*)\n" +
            "      echo '{\"id\":1,\"result\":{}}'\n" +
            "      ;;\n" +
            "    *'\"method\":\"account/login/start\"'*)\n" +
            "      echo '{\"id\":2,\"error\":{\"code\":-32000,\"message\":\"port 1455 busy\"}}'\n" +
            "      ;;\n" +
            "  esac\n" +
            "done\n";
        Result result = runLogin(fake);
        Assert.assertEquals(1, result.status);
        Assert.assertTrue(result.err, result.err.contains("port 1455 busy"));
    }

    @Test
    public void loginScriptFailsWhenCompletionReportsFailure() throws Exception {
        String fake =
            "while IFS= read -r line; do\n" +
            "  case \"$line\" in\n" +
            "    *'\"method\":\"initialize\"'*)\n" +
            "      echo '{\"id\":1,\"result\":{}}'\n" +
            "      ;;\n" +
            "    *'\"method\":\"account/login/start\"'*)\n" +
            "      echo '{\"id\":2,\"result\":{\"type\":\"chatgpt\",\"loginId\":\"id-9\",\"authUrl\":\"https://auth.openai.com/oauth/authorize?state=x\"}}'\n" +
            "      echo '{\"method\":\"account/login/completed\",\"params\":{\"loginId\":\"id-9\",\"success\":false,\"error\":\"Login timed out\"}}'\n" +
            "      ;;\n" +
            "  esac\n" +
            "done\n";
        Result result = runLogin(fake);
        Assert.assertEquals(1, result.status);
        Assert.assertTrue(result.err, result.err.contains("Login timed out"));
    }

    @Test
    public void loginScriptFailsWhenAppServerExitsEarly() throws Exception {
        Result result = runLogin("exit 0\n");
        Assert.assertEquals(1, result.status);
        Assert.assertTrue(result.err, result.err.contains("Codex exited before sign-in finished."));
    }

    @Test
    public void remoteControlScriptEnablesRelayAndReportsStatusTransitions() throws Exception {
        String fake =
            "while IFS= read -r line; do\n" +
            "  case \"$line\" in\n" +
            "    *'\"method\":\"initialize\"'*)\n" +
            "      echo '{\"id\":1,\"result\":{\"userAgent\":\"test\"}}'\n" +
            "      ;;\n" +
            "    *'\"method\":\"remoteControl/enable\"'*)\n" +
            "      echo '{\"method\":\"remoteControl/status/changed\",\"params\":{\"status\":\"disabled\",\"serverName\":\"phone\"}}'\n" +
            "      echo '{\"id\":2,\"result\":{\"status\":\"connecting\",\"serverName\":\"phone\"}}'\n" +
            "      echo '{\"method\":\"remoteControl/status/changed\",\"params\":{\"status\":\"connected\",\"serverName\":\"phone\"}}'\n" +
            "      exit 0\n" +
            "      ;;\n" +
            "  esac\n" +
            "done\n";
        Result result = runScript(remoteControlScript(), fake);
        Assert.assertEquals(1, result.status);
        Assert.assertTrue(result.out, result.out.contains("Connecting remote control as phone..."));
        Assert.assertTrue(result.out, result.out.contains("Connected for remote control as phone."));
    }

    @Test
    public void remoteControlScriptFailsWithRpcError() throws Exception {
        String fake =
            "while IFS= read -r line; do\n" +
            "  case \"$line\" in\n" +
            "    *'\"method\":\"initialize\"'*)\n" +
            "      echo '{\"id\":1,\"result\":{}}'\n" +
            "      ;;\n" +
            "    *'\"method\":\"remoteControl/enable\"'*)\n" +
            "      echo '{\"id\":2,\"error\":{\"code\":-32000,\"message\":\"not signed in\"}}'\n" +
            "      ;;\n" +
            "  esac\n" +
            "done\n";
        Result result = runScript(remoteControlScript(), fake);
        Assert.assertEquals(1, result.status);
        Assert.assertTrue(result.err, result.err.contains("not signed in"));
    }

    @Test
    public void remoteControlScriptRequestsPairingCodeAndHandlesErrors() throws Exception {
        String fake =
            "while IFS= read -r line; do\n" +
            "  case \"$line\" in\n" +
            "    *'\"method\":\"initialize\"'*)\n" +
            "      echo '{\"id\":1,\"result\":{}}'\n" +
            "      ;;\n" +
            "    *'\"method\":\"remoteControl/enable\"'*)\n" +
            "      echo '{\"id\":2,\"result\":{\"status\":\"connected\",\"serverName\":\"phone\"}}'\n" +
            "      ;;\n" +
            "    *'\"id\":101'*'\"method\":\"remoteControl/pairing/start\"'*'\"manualCode\":true'*)\n" +
            "      echo '{\"id\":101,\"result\":{\"pairingCode\":\"long\",\"manualPairingCode\":\"6CAH-YF3U\"}}'\n" +
            "      ;;\n" +
            "    *'\"id\":102'*'\"method\":\"remoteControl/pairing/start\"'*)\n" +
            "      echo '{\"id\":102,\"error\":{\"code\":-32000,\"message\":\"rate limited\"}}'\n" +
            "      exit 0\n" +
            "      ;;\n" +
            "  esac\n" +
            "done\n";
        Result result = runScriptWithInput(remoteControlScript(), fake, "pair 1\npair 2\n");
        Assert.assertEquals("6CAH-YF3U", AgentOutput.pairingCode(result.out, 1));
        Assert.assertEquals("rate limited", AgentOutput.pairingError(result.out, 2));
    }

}
