package com.termux.app;

import android.content.Context;

import com.termux.shared.shell.ShellUtils;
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
public final class ClaudedroidProcess {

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
        return startBashIn(context, directory, mergeStderr, new String[0], bashArguments);
    }

    /** Same, with more proot binds ("real path:path seen inside"). */
    static Process startBashIn(Context context, File directory, boolean mergeStderr, String[] binds, String... bashArguments) throws Exception {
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
        for (int i = binds.length - 1; i >= 0; i--) {
            commandLine.add(2, binds[i]); // after "--kill-on-exit"
            commandLine.add(2, "-b");
        }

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

    static final long STOP_TIMEOUT_MS = 6000;

    /**
     * Ends a command started by {@link #startBashIn}. Killing proot does not end what runs in it:
     * SIGTERM goes to the processes below it instead, from minDepth levels down (1: its child), so
     * they can end cleanly (Remote Control leaves claude.ai), and whatever is still there after a
     * while is killed. Returns the thread doing it, to wait for it.
     */
    static Thread terminate(Process process, int minDepth) {
        int root = ShellUtils.getPid(process);
        Thread thread = new Thread(() -> {
            for (int pid : descendants(root, minDepth)) android.os.Process.sendSignal(pid, 15);
            long deadline = System.currentTimeMillis() + STOP_TIMEOUT_MS;
            while (System.currentTimeMillis() < deadline && isAlive(process)) {
                try { Thread.sleep(200); } catch (InterruptedException e) { break; }
            }
            if (!isAlive(process)) return;
            for (int pid : descendants(root, 1)) android.os.Process.killProcess(pid);
            process.destroy();
        }, "claudedroid-stop");
        thread.start();
        return thread;
    }

    /** It ended with SIGKILL (128 + 9): Android does that to save memory or battery. */
    static boolean wasKilled(Process process) {
        return !isAlive(process) && process.exitValue() == 137;
    }

    private static boolean isAlive(Process process) {
        try {
            process.exitValue();
            return false;
        } catch (IllegalThreadStateException e) {
            return true;
        }
    }

    /**
     * Ends processes of this app left from before it was closed (Android kills the app, not
     * what it started): those whose command line contains match. Not on the main thread.
     */
    static void killOrphans(String match) {
        File[] entries = new File("/proc").listFiles();
        if (entries == null) return;
        int self = android.os.Process.myPid();
        for (File entry : entries) {
            int pid;
            try { pid = Integer.parseInt(entry.getName()); } catch (NumberFormatException e) { continue; }
            if (pid == self) continue;
            try (java.io.FileInputStream in = new java.io.FileInputStream(new File(entry, "cmdline"))) {
                byte[] bytes = new byte[4096];
                int count = in.read(bytes);
                if (count <= 0) continue;
                String command = new String(bytes, 0, count, java.nio.charset.StandardCharsets.UTF_8).replace('\0', ' ');
                if (command.contains(match)) android.os.Process.sendSignal(pid, 15);
            } catch (Exception ignored) {
                // another user's process, or already gone
            }
        }
    }

    /** Whether something runs in a terminal's shell. Below proot, its first process, there is only the shell when not. */
    public static boolean isBusyShell(int pid) {
        return pid <= 0 || descendants(pid, 1).size() > 1;
    }

    /** The processes below root, from minDepth levels down (1: its children), deepest last. */
    private static List<Integer> descendants(int root, int minDepth) {
        List<Integer> result = new ArrayList<>();
        if (root <= 0) return result;
        List<int[]> parents = new ArrayList<>(); // {pid, ppid}
        File[] entries = new File("/proc").listFiles();
        if (entries == null) return result;
        for (File entry : entries) {
            int pid;
            try { pid = Integer.parseInt(entry.getName()); } catch (NumberFormatException e) { continue; }
            try {
                String stat; // /proc files report a size of 0: read up to the end
                try (java.io.BufferedReader in = new java.io.BufferedReader(new java.io.FileReader(new File(entry, "stat")))) {
                    stat = in.readLine();
                }
                // "pid (name) state ppid ...": the name may hold spaces and parentheses.
                String[] fields = stat.substring(stat.lastIndexOf(')') + 2).split(" ");
                parents.add(new int[] {pid, Integer.parseInt(fields[1])});
            } catch (Exception ignored) {}
        }
        List<Integer> level = new ArrayList<>();
        level.add(root);
        for (int depth = 1; !level.isEmpty(); depth++) {
            List<Integer> next = new ArrayList<>();
            for (int[] entry : parents) if (level.contains(entry[1])) next.add(entry[0]);
            if (depth >= minDepth) result.addAll(next);
            level = next;
        }
        return result;
    }
}
