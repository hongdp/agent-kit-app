package com.tagkit.kit;

import org.junit.Assert;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;

public class AgyHealthTest {

    @Rule
    public final TemporaryFolder temp = new TemporaryFolder();

    @Test
    public void connectedLogIsHealthy() {
        String log =
            "I1128 22:01:48.141 503 remote_control_v2.go:2102] Starting V2 remote control connection\n" +
            "I1128 22:01:48.365 503 remote_control_v2.go:2234] Connection status: Connected\n";
        Assert.assertEquals(AgyHealth.Status.HEALTHY, AgyHealth.assess(log));
    }

    @Test
    public void transient503PollErrorsStayHealthy() {
        String log =
            "I1128 12:00:35.527 518 remote_control_v2.go:2234] Connection status: Connected\n" +
            "E1128 16:17:09.270 491 mesh_routing.go:978] Signaling poll failed: pollSignalingMessages returned status 503\n" +
            "E1128 20:31:06.813 491 mesh_routing.go:978] Signaling poll failed: pollSignalingMessages returned status 503\n";
        Assert.assertEquals(AgyHealth.Status.HEALTHY, AgyHealth.assess(log));
    }

    @Test
    public void briefDisconnectFollowedByReconnectIsHealthy() {
        String log =
            "I1128 07:54:57.468 491 remote_control_v2.go:2369] Connection ended. Retrying immediately...\n" +
            "I1128 07:54:57.469 491 remote_control_v2.go:2373] Connection ended with error: WebChannel connection closed\n" +
            "I1128 07:54:57.558 491 remote_control_v2.go:2235] Connection status: Connected\n";
        Assert.assertEquals(AgyHealth.Status.HEALTHY, AgyHealth.assess(log));
    }

    @Test
    public void webChannelClosedWithoutReconnectIsUnhealthy() {
        String log =
            "I1128 21:49:34.107 498 remote_control_v2.go:2234] Connection status: Connected\n" +
            "I1128 22:01:07.415 498 remote_control_v2.go:2250] Connection loop exited: WebChannel connection closed\n" +
            "I1128 22:01:07.416 498 remote_control_v2.go:2369] Connection ended. Retrying immediately...\n" +
            "I1128 22:01:07.416 498 remote_control_v2.go:2373] Connection ended with error: WebChannel connection closed\n";
        Assert.assertEquals(AgyHealth.Status.UNHEALTHY, AgyHealth.assess(log));
    }

    @Test
    public void failedBeforeOpenIsUnhealthy() {
        String log =
            "I1128 21:46:31.210 518 remote_control_v2.go:2228] Connection status: Failed before open\n";
        Assert.assertEquals(AgyHealth.Status.UNHEALTHY, AgyHealth.assess(log));
    }

    @Test
    public void singleTransportPollErrorDoesNotTriggerYet() {
        String log =
            "I1128 21:49:34.107 498 remote_control_v2.go:2234] Connection status: Connected\n" +
            "E1128 21:58:47.854 502 mesh_routing.go:978] Signaling poll failed: pollSignalingMessages HTTP POST: read: software caused connection abort\n";
        Assert.assertEquals(AgyHealth.Status.HEALTHY, AgyHealth.assess(log));
    }

    @Test
    public void repeatedTransportPollErrorsAreUnhealthy() {
        String log =
            "I1128 21:49:34.107 498 remote_control_v2.go:2234] Connection status: Connected\n" +
            "E1128 21:58:47.854 502 mesh_routing.go:978] Signaling poll failed: pollSignalingMessages HTTP POST: read: software caused connection abort\n" +
            "E1128 22:00:34.677 502 mesh_routing.go:978] Signaling poll failed: pollSignalingMessages HTTP POST: context deadline exceeded\n";
        Assert.assertEquals(AgyHealth.Status.UNHEALTHY, AgyHealth.assess(log));
    }

    @Test
    public void liveSignalingMessageResetsPreviousTransportErrorCount() {
        String log =
            "E1128 10:00:00.000 502 mesh_routing.go:978] Signaling poll failed: read: software caused connection abort\n" +
            "I1128 10:05:00.000 457 mesh_routing.go:1302] Pinned server-vouched WebCrypto public key for session abc\n" +
            "E1128 14:00:00.000 502 mesh_routing.go:978] Signaling poll failed: read: software caused connection abort\n";
        Assert.assertEquals(AgyHealth.Status.HEALTHY, AgyHealth.assess(log));
    }

    @Test
    public void previousRunsLogIsIgnoredUntilNewLogAppears() throws Exception {
        File oldLog = temp.newFile("cli-old.log");
        try (FileOutputStream out = new FileOutputStream(oldLog)) {
            out.write("I1128 21:46:31.210 518 remote_control_v2.go:2228] Connection status: Failed before open\n"
                .getBytes(StandardCharsets.UTF_8));
        }
        long startedAt = oldLog.lastModified() + 5_000;
        Assert.assertEquals(AgyHealth.Status.HEALTHY,
            AgyHealth.assessFile(oldLog, startedAt, oldLog.getCanonicalPath()));
        // When adopting an already-running session (previousCanonicalPath == null), the log is checked.
        Assert.assertEquals(AgyHealth.Status.UNHEALTHY,
            AgyHealth.assessFile(oldLog, startedAt, null));
    }

    @Test
    public void readTailReadsOnlyTheEndOfALargeLog() throws Exception {
        File log = temp.newFile("cli-large.log");
        try (FileOutputStream out = new FileOutputStream(log)) {
            out.write("Connection status: Failed before open\n".getBytes(StandardCharsets.UTF_8));
            byte[] filler = new byte[256];
            java.util.Arrays.fill(filler, (byte) 'a');
            out.write(filler);
            out.write("\nConnection status: Connected\n".getBytes(StandardCharsets.UTF_8));
        }
        String tail = AgyHealth.readTail(log, 64);
        Assert.assertNotNull(tail);
        Assert.assertEquals(AgyHealth.Status.HEALTHY, AgyHealth.assess(tail));
    }

}
