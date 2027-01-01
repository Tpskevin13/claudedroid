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
        final int iconRes;
        /** The title it goes under in the list. */
        final int groupRes;

        /** One that is not in the list: another screen needs it. */
        Tool(String name, String packages, String binary, int descriptionRes, boolean recommended) {
            this(0, 0, name, packages, binary, descriptionRes, recommended);
        }

        Tool(int groupRes, int iconRes, String name, String packages, String binary, int descriptionRes, boolean recommended) {
            this.groupRes = groupRes;
            this.iconRes = iconRes;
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
        new Tool(R.string.claudedroid_tools_basic, R.drawable.claudedroid_ic_branch, "Git", "git", "git", R.string.claudedroid_tool_git, true),
        new Tool(R.string.claudedroid_tools_basic, R.drawable.claudedroid_ic_search, "ripgrep", "ripgrep", "rg", R.string.claudedroid_tool_ripgrep, true),
        new Tool(R.string.claudedroid_tools_basic, R.drawable.claudedroid_ic_github, "GitHub CLI", "gh", "gh", R.string.claudedroid_tool_gh, false),
        new Tool(R.string.claudedroid_tools_basic, R.drawable.claudedroid_ic_archive, "Zip", "zip unzip", "zip", R.string.claudedroid_tool_zip, false),
        new Tool(R.string.claudedroid_tools_basic, R.drawable.claudedroid_ic_down, "Wget", "wget", "wget", R.string.claudedroid_tool_wget, false),
        new Tool(R.string.claudedroid_tools_basic, R.drawable.claudedroid_ic_remote, "OpenSSH", "openssh", "ssh", R.string.claudedroid_tool_openssh, false),
        new Tool(R.string.claudedroid_tools_languages, R.drawable.claudedroid_ic_python, "Python", "python", "python", R.string.claudedroid_tool_python, false),
        new Tool(R.string.claudedroid_tools_languages, R.drawable.claudedroid_ic_node, "Node.js", "nodejs", "node", R.string.claudedroid_tool_nodejs, false),
        new Tool(R.string.claudedroid_tools_languages, R.drawable.claudedroid_ic_java, "Java", "openjdk-21", "../lib/jvm/java-21-openjdk/bin/java", R.string.claudedroid_tool_java, false),
        new Tool(R.string.claudedroid_tools_languages, R.drawable.claudedroid_ic_php, "PHP", "php", "php", R.string.claudedroid_tool_php, false),
        new Tool(R.string.claudedroid_tools_languages, R.drawable.claudedroid_ic_ruby, "Ruby", "ruby", "ruby", R.string.claudedroid_tool_ruby, false),
        new Tool(R.string.claudedroid_tools_languages, R.drawable.claudedroid_ic_code, "C / C++ (clang, make)", "clang make", "clang", R.string.claudedroid_tool_clang, false),
        new Tool(R.string.claudedroid_tools_languages, R.drawable.claudedroid_ic_rust, "Rust", "rust", "rustc", R.string.claudedroid_tool_rust, false),
        new Tool(R.string.claudedroid_tools_languages, R.drawable.claudedroid_ic_go, "Go", "golang", "go", R.string.claudedroid_tool_go, false),
        new Tool(R.string.claudedroid_tools_files, R.drawable.claudedroid_ic_video, "FFmpeg", "ffmpeg", "ffmpeg", R.string.claudedroid_tool_ffmpeg, false),
        new Tool(R.string.claudedroid_tools_files, R.drawable.claudedroid_ic_image, "ImageMagick", "imagemagick", "magick", R.string.claudedroid_tool_imagemagick, false),
        new Tool(R.string.claudedroid_tools_files, R.drawable.claudedroid_ic_file, "Poppler (PDF)", "poppler", "pdftotext", R.string.claudedroid_tool_poppler, false),
        new Tool(R.string.claudedroid_tools_files, R.drawable.claudedroid_ic_convert, "Pandoc", "pandoc", "pandoc", R.string.claudedroid_tool_pandoc, false),
        new Tool(R.string.claudedroid_tools_files, R.drawable.claudedroid_ic_database, "SQLite", "sqlite", "sqlite3", R.string.claudedroid_tool_sqlite, false),
        new Tool(R.string.claudedroid_tools_files, R.drawable.claudedroid_ic_braces, "jq", "jq", "jq", R.string.claudedroid_tool_jq, false),
        new Tool(R.string.claudedroid_tools_terminal, R.drawable.claudedroid_ic_edit, "nano", "nano", "nano", R.string.claudedroid_tool_nano, false),
        new Tool(R.string.claudedroid_tools_terminal, R.drawable.claudedroid_ic_vim, "Vim", "vim", "vim", R.string.claudedroid_tool_vim, false),
        new Tool(R.string.claudedroid_tools_terminal, R.drawable.claudedroid_ic_panes, "tmux", "tmux", "tmux", R.string.claudedroid_tool_tmux, false),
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
        run(context, script, listener);
    }

    /** One at a time, with its log and a notification while it works. Calls back on the main thread. */
    static void run(Context context, String script, Listener listener) {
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
