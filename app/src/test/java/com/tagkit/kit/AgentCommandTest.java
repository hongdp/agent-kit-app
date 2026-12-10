package com.tagkit.kit;

import org.junit.Assert;
import org.junit.Test;

import java.util.Arrays;
import java.util.List;

/** Verifies the remote-control command flags built for each agent. */
public class AgentCommandTest {

    @Test
    public void agyRemoteControlContinuesLastConversation() {
        List<String> cmd = Arrays.asList(Agent.AGY.remoteControlCommand("Pixel"));
        Assert.assertTrue("expected agy binary in " + cmd, cmd.get(0).endsWith("/.local/bin/agy"));
        Assert.assertTrue("expected --remote-control in " + cmd, cmd.contains("--remote-control"));
        Assert.assertTrue("expected --continue in " + cmd, cmd.contains("--continue"));
    }

}
