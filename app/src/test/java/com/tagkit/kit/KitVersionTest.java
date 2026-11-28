package com.tagkit.kit;

import org.junit.Assert;
import org.junit.Test;

public class KitVersionTest {

    @Test
    public void aLaterVersionIsNewer() {
        Assert.assertTrue(KitVersion.isNewer("0.1.0", "0.0.0"));
        Assert.assertTrue(KitVersion.isNewer("0.1.1", "0.1.0"));
        Assert.assertTrue(KitVersion.isNewer("1.0.0", "0.9.9"));
        // numbers, not text: 10 comes after 9
        Assert.assertTrue(KitVersion.isNewer("0.10.0", "0.9.0"));
    }

    @Test
    public void theSameOrAnEarlierVersionIsNot() {
        Assert.assertFalse(KitVersion.isNewer("0.1.0", "0.1.0"));
        Assert.assertFalse(KitVersion.isNewer("0.1.0", "0.2.0"));
        Assert.assertFalse(KitVersion.isNewer("0.9.9", "1.0.0"));
    }

    @Test
    public void aReleaseTagMayStartWithV() {
        Assert.assertTrue(KitVersion.isNewer("v0.2.0", "0.1.0"));
        Assert.assertFalse(KitVersion.isNewer("v0.1.0", "0.1.0"));
    }

    @Test
    public void whatIsNotAVersionIsNeverNewer() {
        for (String odd : new String[]{null, "", "latest", "1.0", "1.0.0.0", "1.0.x", "1..0", "-1.0.0", "1.0.0-beta", "99999.0.0"}) {
            Assert.assertFalse(String.valueOf(odd), KitVersion.isNewer(odd, "0.0.0"));
            Assert.assertFalse(String.valueOf(odd), KitVersion.isNewer("9.9.9", odd));
        }
    }

}
