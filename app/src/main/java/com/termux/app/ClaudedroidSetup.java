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
 * Claudedroid: prepara lo que necesita cada sesión. Se llama cada vez que el bootstrap
 * está listo y sobrescribe los archivos, así una actualización de la app los renueva.
 * <ul>
 *   <li>assets/claudedroid.sh → $PREFIX/etc/profile.d/: abre Claude Code en cada sesión.</li>
 *   <li>assets/install-claude.sh → files/claudedroid/: lo usa {@link ClaudedroidInstaller}.</li>
 *   <li>assets/proot/* → files/proot/: ver {@link ClaudedroidProot}.</li>
 *   <li>~/.hushlogin: oculta el mensaje de bienvenida de Termux.</li>
 * </ul>
 */
public final class ClaudedroidSetup {

    private static final String LOG_TAG = "ClaudedroidSetup";
    private static final String[] PROOT_FILES = {"proot", "loader", "libtalloc.so.2", "libandroid-shmem.so"};
    private static final String[] PROOT_EXECUTABLES = {"proot", "loader"};

    private ClaudedroidSetup() {}

    /** Script que instala Claude Code (ruta real). */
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
                Logger.logError(LOG_TAG, "No se pudo crear " + hushLogin);

            File prootDir = new File(ClaudedroidProot.getProotDirPath());
            for (String name : PROOT_FILES)
                copyAsset(context, "proot/" + name, new File(prootDir, name));
            for (String name : PROOT_EXECUTABLES)
                if (!new File(prootDir, name).setExecutable(true, true))
                    Logger.logError(LOG_TAG, "No se pudo marcar como ejecutable: " + name);
            File tmp = new File(prootDir, "tmp");
            if (!tmp.isDirectory() && !tmp.mkdirs())
                Logger.logError(LOG_TAG, "No se pudo crear " + tmp);
        } catch (Exception e) {
            Logger.logStackTraceWithMessage(LOG_TAG, "Falló la preparación de Claudedroid", e);
        }
    }

    private static void copyAsset(Context context, String assetName, File target) throws IOException {
        File dir = target.getParentFile();
        if (dir != null && !dir.isDirectory() && !dir.mkdirs())
            throw new IOException("No se pudo crear " + dir);
        // Escribir a un temporal y renombrar: si un proceso está usando el archivo, no se corrompe.
        File tmp = new File(target.getPath() + ".tmp");
        try (InputStream in = context.getAssets().open(assetName);
             OutputStream out = new FileOutputStream(tmp)) {
            byte[] buffer = new byte[8192];
            int read;
            while ((read = in.read(buffer)) != -1) out.write(buffer, 0, read);
        }
        if (!tmp.renameTo(target))
            throw new IOException("No se pudo reemplazar " + target);
    }
}
