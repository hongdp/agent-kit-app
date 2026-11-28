package com.tagkit.kit;

import org.junit.Assert;
import org.junit.Test;

import java.util.regex.Pattern;

public class SignInOutputTest {

    private static final Pattern CLAUDE = Agent.CLAUDE.signInPage;

    /** What "claude auth login" 2.1.332 has on its terminal while it waits; the address is made up. */
    private static final String WAITING =
        "Opening browser to sign in…\n" +
        "If the browser didn't open, visit:\n" +
        "https://claude.ai/oauth/authorize?code=true&client_id=abc-123&state=XyZ_9\n" +
        "Paste code here if prompted > \n" +
        "\n\n";

    @Test
    public void findsTheSignInPage() {
        Assert.assertEquals("https://claude.ai/oauth/authorize?code=true&client_id=abc-123&state=XyZ_9",
            SignInOutput.findPage(WAITING, CLAUDE));
    }

    @Test
    public void noPageBeforeTheCommandHasPrintedOne() {
        Assert.assertNull(SignInOutput.findPage("Opening browser to sign in…\n", CLAUDE));
        Assert.assertNull(SignInOutput.findPage("", CLAUDE));
    }

    @Test
    public void otherAddressesAreNotTheSignInPage() {
        Assert.assertNull(SignInOutput.findPage("See https://example.com/claude.ai/help and http://claude.ai/x\n", CLAUDE));
    }

    @Test
    public void theNewestPageWinsWhenTheCommandPrintedAnother() {
        String twice = WAITING + "If the browser didn't open, visit:\nhttps://claude.ai/oauth/authorize?state=second\n";
        Assert.assertEquals("https://claude.ai/oauth/authorize?state=second", SignInOutput.findPage(twice, CLAUDE));
    }

    @Test
    public void lastLinesLeaveOutTheAddressAndBlankLines() {
        Assert.assertEquals("If the browser didn't open, visit:\nPaste code here if prompted >",
            SignInOutput.lastLines(WAITING, CLAUDE, 2));
    }

    @Test
    public void lastLinesShowWhatWasWrongWithACode() {
        String rejected = WAITING.trim() + " not-a-real-code\n" +
            "That doesn't look like the full code. Copy all of it, including the # in the middle.\n" +
            "Paste code here if prompted > \n";
        Assert.assertEquals(
            "That doesn't look like the full code. Copy all of it, including the # in the middle.\n" +
            "Paste code here if prompted >",
            SignInOutput.lastLines(rejected, CLAUDE, 2));
    }

    @Test
    public void lastLinesOfAnEmptyScreenAreEmpty() {
        Assert.assertEquals("", SignInOutput.lastLines("\n \n", CLAUDE, 4));
    }

    @Test
    public void theOtherAgentsPageIsOnGoogle() {
        Assert.assertEquals("https://accounts.google.com/o/oauth2/auth?client_id=1",
            SignInOutput.findPage("Open https://accounts.google.com/o/oauth2/auth?client_id=1 to sign in", Agent.AGY.signInPage));
        Assert.assertNull(SignInOutput.findPage(WAITING, Agent.AGY.signInPage));
    }

    @Test
    public void codexSignInPageIsOnOpenAIAndNotLocalhost() {
        String output =
            "Open this page in your browser to sign in:\n" +
            "https://auth.openai.com/oauth/authorize?response_type=code&redirect_uri=http%3A%2F%2F127.0.0.1%3A1455%2Fauth%2Fcallback&state=abc\n";
        Assert.assertEquals(
            "https://auth.openai.com/oauth/authorize?response_type=code&redirect_uri=http%3A%2F%2F127.0.0.1%3A1455%2Fauth%2Fcallback&state=abc",
            SignInOutput.findPage(output, Agent.CODEX.signInPage));
        Assert.assertNull(SignInOutput.findPage("Listening on http://127.0.0.1:1455/auth/callback\n", Agent.CODEX.signInPage));
        Assert.assertNull(SignInOutput.findPage(WAITING, Agent.CODEX.signInPage));
        Assert.assertEquals("Open this page in your browser to sign in:",
            SignInOutput.lastLines(output, Agent.CODEX.signInPage, 2));
    }

}
