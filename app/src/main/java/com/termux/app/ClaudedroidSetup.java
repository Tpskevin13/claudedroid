package com.termux.app;

import android.content.Context;

import com.termux.shared.logger.Logger;
import com.termux.shared.termux.TermuxConstants;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;

/**
 * Claudedroid: copia assets/claudedroid.sh a $PREFIX/etc/profile.d/ para que cada
 * sesión nueva abra Claude Code (y lo instale la primera vez).
 */
public final class ClaudedroidSetup {

    private static final String LOG_TAG = "ClaudedroidSetup";
    private static final String ASSET_NAME = "claudedroid.sh";

    private ClaudedroidSetup() {}

    /** Se llama cada vez que el bootstrap está listo; sobrescribe para mantener el script al día. */
    public static void writeStartupScript(Context context) {
        File profileDir = new File(TermuxConstants.TERMUX_PREFIX_DIR_PATH, "etc/profile.d");
        File target = new File(profileDir, ASSET_NAME);
        try {
            if (!profileDir.isDirectory() && !profileDir.mkdirs()) {
                Logger.logError(LOG_TAG, "No se pudo crear " + profileDir);
                return;
            }
            try (InputStream in = context.getAssets().open(ASSET_NAME);
                 OutputStream out = new FileOutputStream(target)) {
                byte[] buffer = new byte[8192];
                int read;
                while ((read = in.read(buffer)) != -1) out.write(buffer, 0, read);
            }
        } catch (Exception e) {
            Logger.logStackTraceWithMessage(LOG_TAG, "No se pudo escribir " + target, e);
        }
    }
}
