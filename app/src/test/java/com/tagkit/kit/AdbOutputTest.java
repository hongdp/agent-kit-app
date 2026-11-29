package com.tagkit.kit;

import org.junit.Assert;
import org.junit.Test;

import java.net.InetAddress;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/** The outputs are what adb 1.0.41 (android-tools 37.0.0) prints on the phone. */
public class AdbOutputTest {

    @Test
    public void pairedOnlyWhenAdbSaysSo() {
        Assert.assertTrue(AdbOutput.paired("Successfully paired to 127.0.0.1:37145 [guid=adb-57301FDCG0021Z-WnnBmM]\n"));
        Assert.assertFalse(AdbOutput.paired("Failed: Wrong password or connection was dropped.\n"));
        Assert.assertFalse(AdbOutput.paired("error: protocol fault (couldn't read status message): Success\n"));
        Assert.assertFalse(AdbOutput.paired(""));
    }

    @Test
    public void connectedCountsNewAndExistingConnections() {
        Assert.assertTrue(AdbOutput.connected("connected to 127.0.0.1:41235\n"));
        Assert.assertTrue(AdbOutput.connected("already connected to 127.0.0.1:41235\n"));
        Assert.assertTrue(AdbOutput.connected("* daemon not running; starting now at tcp:5038\n* daemon started successfully\nconnected to 127.0.0.1:41235\n"));
    }

    @Test
    public void aFailedConnectIsNotAConnectionAlthoughAdbExitsWithZero() {
        Assert.assertFalse(AdbOutput.connected("failed to connect to '127.0.0.1:9': Connection refused\n"));
        Assert.assertFalse(AdbOutput.connected("failed to authenticate to 127.0.0.1:41235\n"));
        Assert.assertFalse(AdbOutput.connected(""));
    }

    @Test
    public void onlyADeviceInTheDeviceStateCanBeUsed() {
        Assert.assertTrue(AdbOutput.hasDevice("List of devices attached\n127.0.0.1:41235\tdevice\n\n"));
        Assert.assertFalse(AdbOutput.hasDevice("List of devices attached\n\n"));
        Assert.assertFalse(AdbOutput.hasDevice("List of devices attached\n127.0.0.1:41235\toffline\n"));
        Assert.assertFalse(AdbOutput.hasDevice("List of devices attached\n127.0.0.1:41235\tunauthorized\n"));
        Assert.assertFalse(AdbOutput.hasDevice("* daemon not running; starting now at tcp:5038\n* daemon started successfully\nList of devices attached\n\n"));
    }

    @Test
    public void staleSerialsListsOfflineAndUnauthorizedEntriesOnly() {
        Assert.assertEquals(Collections.emptyList(),
            AdbOutput.staleSerials("List of devices attached\n127.0.0.1:41235\tdevice\n\n"));
        Assert.assertEquals(Collections.emptyList(),
            AdbOutput.staleSerials("* daemon not running; starting now at tcp:5038\n* daemon started successfully\nList of devices attached\n\n"));
        Assert.assertEquals(Collections.singletonList("127.0.0.1:40795"),
            AdbOutput.staleSerials("List of devices attached\n127.0.0.1:40795\toffline\n127.0.0.1:33421\tdevice\n"));
        Assert.assertEquals(Arrays.asList("127.0.0.1:40795", "127.0.0.1:44743"),
            AdbOutput.staleSerials("List of devices attached\n127.0.0.1:40795\toffline\n127.0.0.1:44743\tunauthorized\n"));
    }

    @Test
    public void lastLineIsTheReasonNotTheServerStarting() {
        Assert.assertEquals("failed to connect to '127.0.0.1:9': Connection refused",
            AdbOutput.lastLine("* daemon not running; starting now at tcp:5038\n* daemon started successfully\nfailed to connect to '127.0.0.1:9': Connection refused\n\n"));
        Assert.assertEquals("", AdbOutput.lastLine("* daemon started successfully\n"));
    }

    @Test
    public void aServiceOnAnotherDeviceIsNotThisPhones() throws Exception {
        List<InetAddress> own = Arrays.asList(InetAddress.getByName("192.168.0.24"), InetAddress.getByName("fe80::1"));
        Assert.assertTrue(AdbDiscovery.isOwn(InetAddress.getByName("192.168.0.24"), own));
        Assert.assertTrue(AdbDiscovery.isOwn(InetAddress.getByName("127.0.0.1"), Collections.emptyList()));
        Assert.assertFalse(AdbDiscovery.isOwn(InetAddress.getByName("192.168.0.31"), own));
        Assert.assertFalse(AdbDiscovery.isOwn(null, own));
    }

}
