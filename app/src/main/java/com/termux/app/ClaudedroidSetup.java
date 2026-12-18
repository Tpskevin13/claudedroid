package com.termux.app;

import android.content.Context;

import com.termux.shared.logger.Logger;
import com.termux.shared.termux.TermuxConstants;
import com.termux.shared.termux.shell.ClaudedroidProot;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;

/**
 * Claudedroid: prepares what every session needs. Called every time the bootstrap is ready; it
 * overwrites the files, so an app update refreshes them.
 * <ul>
 *   <li>assets/claudedroid.sh → $PREFIX/etc/profile.d/: opens Claude Code in every session.</li>
 *   <li>assets/install-claude.sh → files/claudedroid/: used by {@link ClaudedroidInstaller}.</li>
 *   <li>assets/proot/* → files/proot/: see {@link ClaudedroidProot}.</li>
 *   <li>~/.hushlogin: hides the Termux welcome message.</li>
 * </ul>
 */
public final class ClaudedroidSetup {

    private static final String LOG_TAG = "ClaudedroidSetup";
    private static final String[] PROOT_FILES = {"proot", "loader", "libtalloc.so.2", "libandroid-shmem.so"};
    private static final String[] PROOT_EXECUTABLES = {"proot", "loader"};

    private ClaudedroidSetup() {}

    /** Script that installs Claude Code (real path). */
    static File getInstallScript() {
        return new File(TermuxConstants.TERMUX_FILES_DIR_PATH, "claudedroid/install-claude.sh");
    }

    public static void setup(Context context) {
        try {
            copyAsset(context, "claudedroid.sh",
                new File(TermuxConstants.TERMUX_PREFIX_DIR_PATH, "etc/profile.d/claudedroid.sh"));
            copyAsset(context, "install-claude.sh", getInstallScript());

            File hushLogin = new File(TermuxConstants.TERMUX_HOME_DIR_PATH, ".hushlogin");
            File home = hushLogin.getParentFile();
            if (home != null && (home.isDirectory() || home.mkdirs()) && !hushLogin.exists() && !hushLogin.createNewFile())
                Logger.logError(LOG_TAG, "Could not create " + hushLogin);

            File prootDir = new File(ClaudedroidProot.getProotDirPath());
            for (String name : PROOT_FILES)
                copyAsset(context, "proot/" + name, new File(prootDir, name));
            for (String name : PROOT_EXECUTABLES)
                if (!new File(prootDir, name).setExecutable(true, true))
                    Logger.logError(LOG_TAG, "Could not make executable: " + name);
            File tmp = new File(prootDir, "tmp");
            if (!tmp.isDirectory() && !tmp.mkdirs())
                Logger.logError(LOG_TAG, "Could not create " + tmp);
        } catch (Exception e) {
            Logger.logStackTraceWithMessage(LOG_TAG, "Claudedroid setup failed", e);
        }
    }

    private static void copyAsset(Context context, String assetName, File target) throws IOException {
        File dir = target.getParentFile();
        if (dir != null && !dir.isDirectory() && !dir.mkdirs())
            throw new IOException("Could not create " + dir);
        // Write to a temp file and rename: a process using the file never sees it half written.
        File tmp = new File(target.getPath() + ".tmp");
        try (InputStream in = context.getAssets().open(assetName);
             OutputStream out = new FileOutputStream(tmp)) {
            byte[] buffer = new byte[8192];
            int read;
            while ((read = in.read(buffer)) != -1) out.write(buffer, 0, read);
        }
        if (!tmp.renameTo(target))
            throw new IOException("Could not replace " + target);
    }
}
