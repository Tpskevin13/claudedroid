package com.termux.app;

import android.content.Context;

import com.termux.shared.termux.TermuxConstants;
import com.termux.shared.termux.shell.ClaudedroidProot;
import com.termux.shared.termux.shell.command.environment.TermuxShellEnvironment;

import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

/**
 * Claudedroid: starts a Termux program without a terminal (no TTY), inside proot and with the
 * environment of a Termux session. Used by the installer and by the chat screen.
 */
final class ClaudedroidProcess {

    private ClaudedroidProcess() {}

    /**
     * Runs "bash -l &lt;bashArguments&gt;" in the home folder.
     *
     * @param mergeStderr true to read stderr together with stdout.
     */
    static Process startBash(Context context, boolean mergeStderr, String... bashArguments) throws Exception {
        return startBashIn(context, new File(TermuxConstants.TERMUX_HOME_DIR_PATH), mergeStderr, bashArguments);
    }

    /** Like {@link #startBash}, in the given folder (a project). */
    static Process startBashIn(Context context, File directory, boolean mergeStderr, String... bashArguments) throws Exception {
        List<String> environment = new ArrayList<>();
        for (Map.Entry<String, String> entry : new TermuxShellEnvironment().getEnvironment(context, false).entrySet())
            environment.add(entry.getKey() + "=" + entry.getValue());
        environment.add("TERM=dumb");
        // Keeps profile.d/claudedroid.sh from opening the interactive Claude Code.
        environment.add("CLAUDEDROID_ACTIVE=1");

        List<String> arguments = new ArrayList<>();
        arguments.add("bash");
        arguments.add("-l");
        arguments.addAll(Arrays.asList(bashArguments));

        String bash = TermuxConstants.TERMUX_BIN_PREFIX_DIR_PATH + "/bash";
        ClaudedroidProot.Command command = ClaudedroidProot.wrap(bash, directory.getAbsolutePath(),
            arguments.toArray(new String[0]), environment.toArray(new String[0]));
        if (command == null) throw new IllegalStateException("proot is not available");

        List<String> commandLine = new ArrayList<>();
        commandLine.add(command.executable);
        commandLine.addAll(Arrays.asList(command.arguments).subList(1, command.arguments.length));

        ProcessBuilder builder = new ProcessBuilder(commandLine)
            .directory(directory)
            .redirectErrorStream(mergeStderr);
        builder.environment().clear();
        for (String entry : command.environment) {
            int equals = entry.indexOf('=');
            if (equals > 0) builder.environment().put(entry.substring(0, equals), entry.substring(equals + 1));
        }
        return builder.start();
    }
}
