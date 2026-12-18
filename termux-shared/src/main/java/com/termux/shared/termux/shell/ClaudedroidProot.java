package com.termux.shared.termux.shell;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.termux.shared.termux.TermuxConstants;

import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Claudedroid tiene su propio id (com.claudedroid) para convivir con Termux, pero los paquetes
 * de Termux traen la ruta /data/data/com.termux grabada en los binarios. Para que funcionen,
 * cada sesión corre dentro de proot, que hace ver la carpeta de Claudedroid en esa ruta.
 *
 * Los binarios de proot los copia la app desde assets/proot a {@link #getProotDirPath()}.
 */
public final class ClaudedroidProot {

    /** Ruta que esperan los paquetes de Termux. */
    public static final String VIRTUAL_DATA_DIR_PATH = "/data/data/com.termux";

    private ClaudedroidProot() {}

    public static String getProotDirPath() {
        return TermuxConstants.TERMUX_FILES_DIR_PATH + "/proot";
    }

    public static boolean isAvailable() {
        return new File(getProotDirPath(), "proot").canExecute()
            && new File(getProotDirPath(), "loader").canExecute();
    }

    /** Pasa una ruta real (/data/data/com.claudedroid/...) a la que ven los paquetes. */
    @Nullable
    public static String toVirtualPath(@Nullable String value) {
        if (value == null) return null;
        String realDataDir = TermuxConstants.TERMUX_INTERNAL_PRIVATE_APP_DATA_DIR_PATH;
        String realDataDirUser0 = realDataDir.replaceFirst("^/data/data/", "/data/user/0/");
        return value.replace(realDataDirUser0, VIRTUAL_DATA_DIR_PATH).replace(realDataDir, VIRTUAL_DATA_DIR_PATH);
    }

    /** Resultado de {@link #wrap}: ejecutable, argumentos (con argv[0]) y entorno para proot. */
    public static final class Command {
        public final String executable;
        public final String[] arguments;
        public final String[] environment;

        Command(String executable, String[] arguments, String[] environment) {
            this.executable = executable;
            this.arguments = arguments;
            this.environment = environment;
        }
    }

    /**
     * Envuelve un comando de Termux en proot. Devuelve null si no hace falta (shell del sistema
     * de modo a prueba de fallos) o si proot no está instalado: entonces se ejecuta tal cual.
     *
     * @param arguments argumentos con argv[0] incluido, como los usa TerminalSession.
     */
    @Nullable
    public static Command wrap(@NonNull String executable, @Nullable String workingDirectory,
                               @NonNull String[] arguments, @NonNull String[] environment) {
        if (!executable.startsWith(TermuxConstants.TERMUX_INTERNAL_PRIVATE_APP_DATA_DIR_PATH) || !isAvailable())
            return null;

        String prootDir = getProotDirPath();
        String virtualPrefix = toVirtualPath(TermuxConstants.TERMUX_PREFIX_DIR_PATH);

        List<String> args = new ArrayList<>();
        args.add("proot");
        args.add("--kill-on-exit");
        args.add("-b");
        args.add(TermuxConstants.TERMUX_INTERNAL_PRIVATE_APP_DATA_DIR_PATH + ":" + VIRTUAL_DATA_DIR_PATH);
        if (workingDirectory != null) {
            args.add("-w");
            args.add(toVirtualPath(workingDirectory));
        }
        // env saca LD_LIBRARY_PATH: solo lo necesita proot para cargar sus librerías.
        args.add(virtualPrefix + "/bin/env");
        args.add("-u");
        args.add("LD_LIBRARY_PATH");
        args.add(toVirtualPath(executable));
        // argv[0] ("-login" en sesiones de login) no se puede pasar por proot; login ya inicia
        // la shell como login shell por su cuenta.
        for (String arg : Arrays.copyOfRange(arguments, 1, arguments.length))
            args.add(toVirtualPath(arg));

        List<String> env = new ArrayList<>();
        for (String entry : environment) {
            if (entry.startsWith("LD_LIBRARY_PATH=")) continue;
            env.add(toVirtualPath(entry));
        }
        env.add("LD_LIBRARY_PATH=" + prootDir);
        env.add("PROOT_LOADER=" + prootDir + "/loader");
        env.add("PROOT_TMP_DIR=" + prootDir + "/tmp");

        return new Command(prootDir + "/proot", args.toArray(new String[0]), env.toArray(new String[0]));
    }
}
