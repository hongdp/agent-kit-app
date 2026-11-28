package com.tagkit.kit;

import android.content.Context;
import android.system.ErrnoException;
import android.system.Os;
import android.system.OsConstants;

import com.tagkit.shared.termux.TermuxConstants;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;

/**
 * The folder the agents are started in: ~/projects/phone, with the instruction file that
 * tells an agent how to operate the phone and where to stop.
 *
 * The files are put there once. A file that exists is left alone, so that what the user
 * or an agent has written into it survives, and so does a folder that was imported from
 * Termux.
 */
final class AgentProject {

    private static final String ASSETS = "tagkit/phone";

    private AgentProject() {}

    static File folder() {
        return new File(TermuxConstants.TERMUX_HOME_DIR_PATH, "projects/phone");
    }

    /** Creates the folder and whatever is missing in it. */
    static void ensure(Context context) throws IOException {
        File folder = folder();
        if (!folder.isDirectory() && !folder.mkdirs()) throw new IOException("cannot create " + folder);

        String[] names = context.getAssets().list(ASSETS);
        if (names == null) return;
        for (String name : names) {
            File file = new File(folder, name);
            if (file.exists()) continue;
            try (InputStream in = context.getAssets().open(ASSETS + "/" + name);
                 OutputStream out = new FileOutputStream(file)) {
                byte[] buffer = new byte[8192];
                int n;
                while ((n = in.read(buffer)) != -1) out.write(buffer, 0, n);
            }
            if (name.endsWith(".sh") && !file.setExecutable(true)) throw new IOException("cannot make " + file + " executable");
        }

        // Claude Code reads CLAUDE.md; Antigravity CLI and Codex CLI read AGENTS.md.
        try {
            Os.symlink("AGENTS.md", new File(folder, "CLAUDE.md").getPath());
        } catch (ErrnoException e) {
            // there already, as a file or as a link: leave it
            if (e.errno != OsConstants.EEXIST) throw new IOException("cannot link CLAUDE.md", e);
        }
    }

}
