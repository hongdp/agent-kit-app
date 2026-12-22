package com.tagkit.kit;

import org.junit.Assert;
import org.junit.Test;

import java.util.Arrays;
import java.util.List;

/** Verifies the remote-control command flags built for each agent. */
public class AgentCommandTest {

    @Test
    public void agyUsesPersistentRemoteControlServe() {
        List<String> cmd = Arrays.asList(Agent.AGY.remoteControlCommand("Pixel"));
        Assert.assertEquals(3, cmd.size());
        Assert.assertTrue("expected agy binary in " + cmd, cmd.get(0).endsWith("/.local/bin/agy"));
        Assert.assertEquals("remote-control", cmd.get(1));
        Assert.assertEquals("serve", cmd.get(2));
    }

}
