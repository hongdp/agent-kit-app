package com.tagkit.kit;

import android.content.res.AssetManager;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;

/** Copies what ships in the APK under assets/tagkit (fork/assets/tagkit in the repo) to storage. */
final class KitAssets {

    private KitAssets() {}

    /**
     * Copies an asset file, or an asset folder with everything in it, replacing what is
     * there, so that scripts on storage always match the app.
     */
    static void copy(AssetManager assets, String path, File target) throws IOException {
        String[] children = assets.list(path);
        if (children == null || children.length == 0) {
            try (InputStream in = assets.open(path); OutputStream out = new FileOutputStream(target)) {
                byte[] buffer = new byte[8192];
                int n;
                while ((n = in.read(buffer)) != -1) out.write(buffer, 0, n);
            }
            return;
        }
        if (!target.isDirectory() && !target.mkdirs()) throw new IOException("cannot create " + target);
        for (String child : children) copy(assets, path + "/" + child, new File(target, child));
    }

}
