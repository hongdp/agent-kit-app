package com.tagkit.kit;

import org.junit.Assert;
import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;

public class NetworkMonitorTest {

    @Test
    public void sameRouteIgnoresAddressOrder() {
        NetworkMonitor.Signature a = NetworkMonitor.signatureFor("101", true, Arrays.asList("192.168.1.10", "2600:1700::1"));
        NetworkMonitor.Signature b = NetworkMonitor.signatureFor("101", true, Arrays.asList("2600:1700::1", "192.168.1.10"));
        Assert.assertTrue(a.sameRoute(b));
        Assert.assertFalse(a.sameRoute(null));
    }

    @Test
    public void detectsNetworkIdTransportAndAddressChanges() {
        NetworkMonitor.Signature wifiA = NetworkMonitor.signatureFor("101", true, Collections.singletonList("192.168.1.10"));
        NetworkMonitor.Signature wifiB = NetworkMonitor.signatureFor("102", true, Collections.singletonList("192.168.1.10"));
        NetworkMonitor.Signature wifiNewIp = NetworkMonitor.signatureFor("101", true, Collections.singletonList("192.168.1.11"));
        NetworkMonitor.Signature cellular = NetworkMonitor.signatureFor("101", false, Collections.singletonList("192.168.1.10"));

        Assert.assertFalse(wifiA.sameRoute(wifiB));
        Assert.assertFalse(wifiA.sameRoute(wifiNewIp));
        Assert.assertFalse(wifiA.sameRoute(cellular));
    }

}
