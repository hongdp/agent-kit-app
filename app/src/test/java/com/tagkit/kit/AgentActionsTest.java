package com.tagkit.kit;

import org.junit.Assert;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

/** What uninstalling deletes, and what it must leave alone. */
public class AgentActionsTest {

    @Rule public final TemporaryFolder mFolder = new TemporaryFolder();

    private File mShare, mProgram, mElsewhere, mKept;

    @Before
    public void setUp() throws IOException {
        // laid out like ~/.local/share/claude-native: versions, and a link to the current one
        mShare = mFolder.newFolder("share");
        mProgram = new File(mShare, "claude-native");
        File version = new File(mProgram, "2.1.332");
        Assert.assertTrue(version.mkdirs());
        write(new File(version, "claude"));
        Assert.assertTrue(new File(mProgram, "shim").mkdir());
        write(new File(mProgram, "shim/bash"));
        Files.createSymbolicLink(new File(mProgram, "current").toPath(), new File("2.1.332").toPath());

        // something that is not the program's
        mElsewhere = mFolder.newFolder("elsewhere");
        mKept = new File(mElsewhere, "precious.txt");
        write(mKept);
        write(new File(mShare, "neighbour.txt"));
    }

    private static void write(File file) throws IOException {
        Files.write(file.toPath(), "x".getBytes(StandardCharsets.UTF_8));
    }

    @Test
    public void removesTheFolderWithEverythingInIt() throws IOException {
        AgentActions.delete(mProgram);
        Assert.assertFalse(mProgram.exists());
        Assert.assertTrue("what is beside it stays", new File(mShare, "neighbour.txt").exists());
    }

    @Test
    public void aLinkOutOfTheFolderIsRemovedButNotWhatItPointsTo() throws IOException {
        Files.createSymbolicLink(new File(mProgram, "outside").toPath(), mElsewhere.toPath());
        Files.createSymbolicLink(new File(mProgram, "outside-file").toPath(), mKept.toPath());
        AgentActions.delete(mProgram);
        Assert.assertFalse(mProgram.exists());
        Assert.assertTrue(mElsewhere.isDirectory());
        Assert.assertTrue(mKept.exists());
    }

    @Test
    public void aLinkThatPointsNowhereIsRemoved() throws IOException {
        Files.createSymbolicLink(new File(mProgram, "dangling").toPath(), new File(mFolder.getRoot(), "gone").toPath());
        AgentActions.delete(mProgram);
        Assert.assertFalse(mProgram.exists());
    }

    @Test
    public void whatIsNotThereIsNoError() throws IOException {
        AgentActions.delete(new File(mShare, "never-installed"));
        Assert.assertTrue(mProgram.exists());
    }

    @Test
    public void aProgramThatIsItselfALinkIsRemovedAsALink() throws IOException {
        File link = new File(mShare, "linked-program");
        Files.createSymbolicLink(link.toPath(), mElsewhere.toPath());
        AgentActions.delete(link);
        Assert.assertFalse(Files.isSymbolicLink(link.toPath()));
        Assert.assertTrue(mKept.exists());
    }

}
