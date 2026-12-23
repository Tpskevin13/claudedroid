package com.termux.app;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;

import com.termux.R;
import com.termux.shared.logger.Logger;
import com.termux.shared.termux.TermuxConstants;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileWriter;
import java.io.InputStreamReader;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.util.List;

/**
 * Claudedroid: optional tools offered by the setup screen, installed from the Termux repo with
 * apt-get (the same packages "pkg install" gives). The log is saved to ~/.claudedroid/tools.log.
 */
final class ClaudedroidTools {

    static final class Tool {
        final String name;
        /** Packages to install. */
        final String packages;
        /** A program the packages install: if it exists, the tool is already installed. */
        final String binary;
        final int descriptionRes;
        final boolean recommended;

        Tool(String name, String packages, String binary, int descriptionRes, boolean recommended) {
            this.name = name;
            this.packages = packages;
            this.binary = binary;
            this.descriptionRes = descriptionRes;
            this.recommended = recommended;
        }

        boolean isInstalled() {
            return new File(TermuxConstants.TERMUX_BIN_PREFIX_DIR_PATH, binary).exists();
        }
    }

    static final Tool[] TOOLS = {
        new Tool("Git", "git", "git", R.string.claudedroid_tool_git, true),
        new Tool("ripgrep", "ripgrep", "rg", R.string.claudedroid_tool_ripgrep, true),
        new Tool("GitHub CLI", "gh", "gh", R.string.claudedroid_tool_gh, false),
        new Tool("Python", "python", "python", R.string.claudedroid_tool_python, false),
        new Tool("Node.js", "nodejs", "node", R.string.claudedroid_tool_nodejs, false),
        new Tool("OpenSSH", "openssh", "ssh", R.string.claudedroid_tool_openssh, false),
        new Tool("jq", "jq", "jq", R.string.claudedroid_tool_jq, false),
        new Tool("nano", "nano", "nano", R.string.claudedroid_tool_nano, false),
        new Tool("Vim", "vim", "vim", R.string.claudedroid_tool_vim, false),
        new Tool("tmux", "tmux", "tmux", R.string.claudedroid_tool_tmux, false),
        new Tool("C / C++ (clang, make)", "clang make", "clang", R.string.claudedroid_tool_clang, false),
        new Tool("Rust", "rust", "rustc", R.string.claudedroid_tool_rust, false),
        new Tool("Go", "golang", "go", R.string.claudedroid_tool_go, false),
    };

    interface Listener {
        /** Last line of apt's output, to show what it is doing. */
        void onLine(String line);
        void onFinished(boolean success);
    }

    private static final String LOG_TAG = "ClaudedroidTools";

    private ClaudedroidTools() {}

    static File getLogFile() {
        return new File(TermuxConstants.TERMUX_HOME_DIR_PATH, ".claudedroid/tools.log");
    }

    /** Installs the tools in the background. Calls back on the main thread. */
    static void install(Context context, List<Tool> tools, Listener listener) {
        StringBuilder packages = new StringBuilder();
        for (Tool tool : tools) packages.append(' ').append(tool.packages);
        String script = "export DEBIAN_FRONTEND=noninteractive; "
            + "dpkg --force-confnew --configure -a; " // in case an earlier apt was cut in the middle
            + "apt-get update && apt-get install -y -o Dpkg::Options::=--force-confnew" + packages;

        Handler handler = new Handler(Looper.getMainLooper());
        Context app = context.getApplicationContext();
        ClaudedroidInstallService.setTools(app, true);
        new Thread(() -> {
            int exitCode;
            ClaudedroidInstaller.awaitIdle(); // the base system, or an installation just cancelled
            File logFile = getLogFile();
            //noinspection ResultOfMethodCallIgnored
            logFile.getParentFile().mkdirs();
            try (Writer log = new FileWriter(logFile, false)) {
                Process process = ClaudedroidProcess.startBash(context, true, "-c", script);
                process.getOutputStream().close();
                try (BufferedReader reader = new BufferedReader(
                    new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8))) {
                    String line;
                    while ((line = reader.readLine()) != null) {
                        log.write(line + "\n");
                        log.flush();
                        final String text = line.trim();
                        if (!text.isEmpty()) handler.post(() -> listener.onLine(text));
                    }
                }
                exitCode = process.waitFor();
            } catch (Exception e) {
                Logger.logStackTraceWithMessage(LOG_TAG, "Could not install the tools", e);
                exitCode = -1;
            }
            final boolean success = exitCode == 0;
            handler.post(() -> {
                ClaudedroidInstallService.setTools(app, false);
                listener.onFinished(success);
            });
        }, "claudedroid-tools").start();
    }
}
