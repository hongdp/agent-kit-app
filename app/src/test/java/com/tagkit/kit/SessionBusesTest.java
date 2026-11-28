package com.tagkit.kit;

import org.junit.Assert;
import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

public class SessionBusesTest {

    private static List<String> args(String... arguments) {
        return Arrays.asList(arguments);
    }

    @Test
    public void recognisesTheBusesAntigravityLeftOnThePhone() {
        // Both forms were seen: with and without the path that termux-exec adds.
        Assert.assertTrue(SessionBuses.isLaunched(args("dbus-daemon", "--syslog", "--fork", "--print-pid", "4",
            "--print-address", "6", "--session")));
        Assert.assertTrue(SessionBuses.isLaunched(args("dbus-daemon", "/data/data/com.tagkit/files/usr/bin/dbus-daemon",
            "--syslog", "--fork", "--print-pid", "4", "--print-address", "6", "--session")));
        Assert.assertTrue(SessionBuses.isLaunched(args("/data/data/com.tagkit/files/usr/bin/dbus-daemon",
            "--syslog", "--fork", "--print-pid", "4", "--print-address", "6", "--session")));
    }

    @Test
    public void leavesOtherProcessesAlone() {
        // A bus somebody runs in the foreground, as dbus-run-session does.
        Assert.assertFalse(SessionBuses.isLaunched(args("dbus-daemon", "--nofork", "--print-address", "4", "--session")));
        Assert.assertFalse(SessionBuses.isLaunched(args("dbus-daemon", "--system", "--fork", "--print-address", "4")));
        Assert.assertFalse(SessionBuses.isLaunched(args("dbus-monitor", "--session", "--fork", "--print-address")));
        Assert.assertFalse(SessionBuses.isLaunched(args("agy", "--remote-control")));
        // The name must be the program, not one of its arguments.
        Assert.assertFalse(SessionBuses.isLaunched(args("bash", "-c", "dbus-daemon", "--session", "--fork", "--print-address")));
        Assert.assertFalse(SessionBuses.isLaunched(Collections.<String>emptyList()));
    }

    @Test
    public void splitsACommandLineFile() {
        byte[] cmdline = "dbus-daemon\0--fork\0--print-address\0006\0--session\0".getBytes(StandardCharsets.UTF_8);
        Assert.assertEquals(args("dbus-daemon", "--fork", "--print-address", "6", "--session"), SessionBuses.arguments(cmdline));
        Assert.assertEquals(args("a", "b"), SessionBuses.arguments("a\0b".getBytes(StandardCharsets.UTF_8)));
        Assert.assertEquals(args("a", "", "b"), SessionBuses.arguments("a\0\0b\0".getBytes(StandardCharsets.UTF_8)));
        Assert.assertTrue(SessionBuses.arguments(new byte[0]).isEmpty());
    }

}
