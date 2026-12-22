package com.tagkit.kit;

import org.json.JSONObject;
import org.junit.Assert;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33)
public class AgyConfigTest {

    @Rule
    public final TemporaryFolder temp = new TemporaryFolder();

    @Test
    public void createsConfigWithHostnameWhenMissing() throws Exception {
        File file = new File(temp.getRoot(), "config/config.json");
        Assert.assertTrue(AgyConfig.ensureHostname(file, "Pixel 10 Pro Fold"));

        JSONObject root = new JSONObject(new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8));
        Assert.assertEquals("Pixel 10 Pro Fold",
            root.getJSONObject("userSettings").getString("cliRemoteControlHostname"));
    }

    @Test
    public void preservesExistingSettingsAndAddsHostname() throws Exception {
        File file = temp.newFile("config.json");
        String existing = "{\"plugins\":{\"swarm\":{\"enabled\":true}},\"userSettings\":{\"globalPermissionGrants\":{\"allow\":[\"command(pwd)\"]}}}\n";
        try (FileOutputStream out = new FileOutputStream(file)) {
            out.write(existing.getBytes(StandardCharsets.UTF_8));
        }

        Assert.assertTrue(AgyConfig.ensureHostname(file, "Pixel 10 Pro Fold"));

        JSONObject root = new JSONObject(new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8));
        Assert.assertTrue(root.getJSONObject("plugins").getJSONObject("swarm").getBoolean("enabled"));
        JSONObject userSettings = root.getJSONObject("userSettings");
        Assert.assertEquals("Pixel 10 Pro Fold", userSettings.getString("cliRemoteControlHostname"));
        Assert.assertEquals("command(pwd)",
            userSettings.getJSONObject("globalPermissionGrants").getJSONArray("allow").getString(0));
    }

    @Test
    public void doesNotOverwriteUserChosenHostname() throws Exception {
        File file = temp.newFile("config.json");
        String existing = "{\"userSettings\":{\"cliRemoteControlHostname\":\"my-phone\"}}\n";
        try (FileOutputStream out = new FileOutputStream(file)) {
            out.write(existing.getBytes(StandardCharsets.UTF_8));
        }

        Assert.assertFalse(AgyConfig.ensureHostname(file, "Pixel 10 Pro Fold"));

        JSONObject root = new JSONObject(new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8));
        Assert.assertEquals("my-phone",
            root.getJSONObject("userSettings").getString("cliRemoteControlHostname"));
    }

    @Test
    public void fillsBlankHostname() throws Exception {
        File file = temp.newFile("config.json");
        String existing = "{\"userSettings\":{\"cliRemoteControlHostname\":\"   \"}}\n";
        try (FileOutputStream out = new FileOutputStream(file)) {
            out.write(existing.getBytes(StandardCharsets.UTF_8));
        }

        Assert.assertTrue(AgyConfig.ensureHostname(file, " Pixel 10 Pro Fold "));

        JSONObject root = new JSONObject(new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8));
        Assert.assertEquals("Pixel 10 Pro Fold",
            root.getJSONObject("userSettings").getString("cliRemoteControlHostname"));
    }

    @Test
    public void ignoresBlankInputHostname() throws Exception {
        File file = new File(temp.getRoot(), "config.json");
        Assert.assertFalse(AgyConfig.ensureHostname(file, "   "));
        Assert.assertFalse(AgyConfig.ensureHostname(file, null));
        Assert.assertFalse(file.exists());
    }

}
