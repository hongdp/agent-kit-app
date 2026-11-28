package com.tagkit.kit;

import org.junit.Assert;
import org.junit.Test;

public class AgentOutputTest {

    private static final String FOLDER = "/data/data/com.tagkit/files/home/projects/phone";

    /** What "claude remote-control" 2.1.332 prints in a folder it has not been told to trust. */
    private static final String TRUST_QUESTION =
        "Remote Control starts Claude Code sessions in this folder, driven from your other devices:\n" +
        "  " + FOLDER + "\n" +
        "Quick safety check: is this a project you created or one you trust? Sessions started here can read, edit, and execute files\n" +
        "Security guide: https://code.claude.com/docs/en/security\n" +
        "Trust " + FOLDER + "? [y/N] \n";

    @Test
    public void seesTheQuestionAboutTheProjectFolder() {
        Assert.assertTrue(AgentOutput.asksToTrust(TRUST_QUESTION, FOLDER));
    }

    @Test
    public void aQuestionAboutAnotherFolderIsNotAnswered() {
        Assert.assertFalse(AgentOutput.asksToTrust(TRUST_QUESTION.replace("projects/phone? [y/N]", "projects/other? [y/N]"), FOLDER));
        Assert.assertFalse(AgentOutput.asksToTrust("Trust " + FOLDER + "/sub? [y/N]", FOLDER));
        Assert.assertFalse(AgentOutput.asksToTrust("", FOLDER));
    }

    /** What Antigravity CLI 1.5.18 shows when started in a folder for the first time. */
    private static final String TRUST_MENU =
        "Do you trust the contents of this project?\n" +
        "Antigravity CLI requires permission to read, edit, and execute files here.\n" +
        "> Yes, I trust this folder\n" +
        "  No, exit\n" +
        "↑/↓ Navigate · enter Confirm\n";

    @Test
    public void seesTheMenuThatAsksTheSameWithYesSelected() {
        Assert.assertTrue(AgentOutput.asksToTrustWithMenu(TRUST_MENU));
        Assert.assertFalse(AgentOutput.asksToTrust(TRUST_MENU, FOLDER));
    }

    @Test
    public void theMenuIsNotAnsweredWhenNoIsSelected() {
        String noSelected = TRUST_MENU.replace("> Yes, I trust this folder", "  Yes, I trust this folder").replace("  No, exit", "> No, exit");
        Assert.assertFalse(AgentOutput.asksToTrustWithMenu(noSelected));
        Assert.assertFalse(AgentOutput.asksToTrustWithMenu(TRUST_QUESTION));
    }

    @Test
    public void findsTheAddressEachAgentGivesForThisPhone() {
        Assert.assertEquals("https://antigravity.google.com/r/a1B2-c3",
            AgentOutput.remoteLink("Open https://antigravity.google.com/r/a1B2-c3 on another device to take over.\n", Agent.AGY.remoteLink));
        Assert.assertEquals("https://claude.ai/code?environment=env_01AbC",
            AgentOutput.remoteLink("Continue coding in the Claude mobile app or https://claude.ai/code?environment=env_01AbC\n", Agent.CLAUDE.remoteLink));
    }

    @Test
    public void otherAddressesAreNotIt() {
        Assert.assertNull(AgentOutput.remoteLink("See https://antigravity.google/docs for help\n", Agent.AGY.remoteLink));
        Assert.assertNull(AgentOutput.remoteLink(TRUST_QUESTION, Agent.CLAUDE.remoteLink));
        Assert.assertNull(AgentOutput.remoteLink("https://claude.ai/code\n", Agent.CLAUDE.remoteLink));
    }

    @Test
    public void theLastAddressCountsAfterARestart() {
        Assert.assertEquals("https://antigravity.google.com/r/second",
            AgentOutput.remoteLink("https://antigravity.google.com/r/first\nhttps://antigravity.google.com/r/second\n", Agent.AGY.remoteLink));
    }

    @Test
    public void lastLinesSkipBlankOnes() {
        Assert.assertEquals("two\nthree", AgentOutput.lastLines("one\n\n  two  \n\nthree\n\n", 2));
        Assert.assertEquals("", AgentOutput.lastLines("\n\n", 3));
    }

    @Test
    public void lastLinesSkipRulesAndFrames() {
        Assert.assertEquals("Open the link\n中文也算",
            AgentOutput.lastLines("Open the link\n────────────\n   ──────>\n│ │\n中文也算\n────\n", 2));
        // a rule drawn with a character that counts as a letter, and one with text at its end
        Assert.assertEquals("Open the link",
            AgentOutput.lastLines("Open the link\nーーーーーーーーーーーー\n________________________ 1\n", 3));
        Assert.assertEquals("aaaa bbbb", AgentOutput.lastLines("aaaa bbbb\n", 1));
    }

    @Test
    public void restartsBackOffAndStopGrowing() {
        Assert.assertEquals(5_000, AgentOutput.restartDelayMs(1));
        Assert.assertEquals(15_000, AgentOutput.restartDelayMs(2));
        Assert.assertEquals(45_000, AgentOutput.restartDelayMs(3));
        Assert.assertEquals(135_000, AgentOutput.restartDelayMs(4));
        Assert.assertEquals(135_000, AgentOutput.restartDelayMs(40));
    }

    @Test
    public void findsPairingCodeAndErrorForTheRequestedSequence() {
        String screen =
            "Connected for remote control as localhost.\n" +
            "Pairing code (#1): AAAA-BBBB\n" +
            "Pairing error (#2): not connected yet\n" +
            "Pairing code (#3): 6CAH-YF3U\n";
        Assert.assertEquals("AAAA-BBBB", AgentOutput.pairingCode(screen, 1));
        Assert.assertNull(AgentOutput.pairingCode(screen, 2));
        Assert.assertEquals("not connected yet", AgentOutput.pairingError(screen, 2));
        Assert.assertEquals("6CAH-YF3U", AgentOutput.pairingCode(screen, 3));
        Assert.assertNull(AgentOutput.pairingError(screen, 3));
        Assert.assertNull(AgentOutput.pairingCode(screen, 4));
    }

}
