package com.termux.shared.termux.shell;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.termux.shared.termux.TermuxConstants;

import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Claudedroid has its own id (com.claudedroid) so it can live next to Termux, but Termux packages
 * have the path /data/data/com.termux built into their binaries. To make them work, every session
 * runs inside proot, which shows the Claudedroid folder at that path.
 *
 * The app copies the proot binaries from assets/proot to {@link #getProotDirPath()}.
 */
public final class ClaudedroidProot {

    /** Path that Termux packages expect. */
    public static final String VIRTUAL_DATA_DIR_PATH = "/data/data/com.termux";

    private ClaudedroidProot() {}

    public static String getProotDirPath() {
        return TermuxConstants.TERMUX_FILES_DIR_PATH + "/proot";
    }

    public static boolean isAvailable() {
        return new File(getProotDirPath(), "proot").canExecute()
            && new File(getProotDirPath(), "loader").canExecute();
    }

    /** Turns a real path (/data/data/com.claudedroid/...) into the one packages see. */
    @Nullable
    public static String toVirtualPath(@Nullable String value) {
        if (value == null) return null;
        String realDataDir = TermuxConstants.TERMUX_INTERNAL_PRIVATE_APP_DATA_DIR_PATH;
        String realDataDirUser0 = realDataDir.replaceFirst("^/data/data/", "/data/user/0/");
        return value.replace(realDataDirUser0, VIRTUAL_DATA_DIR_PATH).replace(realDataDir, VIRTUAL_DATA_DIR_PATH);
    }

    /** Result of {@link #wrap}: executable, arguments (with argv[0]) and environment for proot. */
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
     * Wraps a Termux command in proot. Returns null when it is not needed (failsafe system shell)
     * or when proot is not installed: the command then runs as is.
     *
     * @param arguments arguments including argv[0], as TerminalSession uses them.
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
        // env drops LD_LIBRARY_PATH: only proot needs it, to load its own libraries.
        args.add(virtualPrefix + "/bin/env");
        args.add("-u");
        args.add("LD_LIBRARY_PATH");
        args.add(toVirtualPath(executable));
        // argv[0] ("-login" for login sessions) cannot be passed through proot; login starts the
        // shell as a login shell by itself.
        for (String arg : Arrays.copyOfRange(arguments, 1, arguments.length))
            args.add(toVirtualPath(arg));

        List<String> env = new ArrayList<>();
        for (String entry : environment) {
            if (entry.startsWith("LD_LIBRARY_PATH=")) continue;
            // Claude Code 2.1.347 and later (Bun 1.5.0) crash inside proot when it is set, on kernels without
            // "android" in their name (oven-sh/bun#50912). Android's own programs use /system without it.
            if (entry.startsWith("ANDROID_ROOT=")) continue;
            env.add(toVirtualPath(entry));
        }
        env.add("LD_LIBRARY_PATH=" + prootDir);
        env.add("PROOT_LOADER=" + prootDir + "/loader");
        env.add("PROOT_TMP_DIR=" + prootDir + "/tmp");

        return new Command(prootDir + "/proot", args.toArray(new String[0]), env.toArray(new String[0]));
    }
}
