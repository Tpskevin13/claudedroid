package com.termux.app;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;

import androidx.annotation.Nullable;

import com.termux.shared.logger.Logger;
import com.termux.shared.termux.TermuxConstants;
import com.termux.shared.termux.shell.ClaudedroidProot;

import org.json.JSONObject;

import java.io.File;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Claudedroid: Claude Code's Remote Control (chat panel). Runs `claude remote-control` in the
 * project's folder, so the session can be used from claude.ai/code or the Claude app on another
 * device while Claude works on this phone. It keeps running in the background
 * ({@link ClaudedroidChatService}) until it is stopped, from the panel or its notification.
 */
final class ClaudedroidRemote {

    private static final String LOG_TAG = "ClaudedroidRemote";
    private static final Pattern URL = Pattern.compile("(?:https://)?claude\\.ai/code[/?][A-Za-z0-9_\\-./?=&%]+");

    enum State { OFF, STARTING, ON, FAILED }

    private static final Handler sHandler = new Handler(Looper.getMainLooper());
    @Nullable private static Process sProcess;
    private static State sState = State.OFF;
    @Nullable private static String sUrl;
    @Nullable private static String sError;
    @Nullable private static String sFolder;
    @Nullable private static Runnable sListener;
    /** Stopping the last Remote Control, which must be gone before the next one starts. */
    @Nullable private static Thread sStopping;
    /** Counts starts and stops: a process started for an older one is stopped at once. */
    private static int sGeneration;
    /** The project it serves: its conversations are copied to that project's chats. */
    @Nullable private static String sProjectId;
    @Nullable private static File sDirectory;
    /** Called on the main thread when a message comes from the other device (the chat screen), or null. */
    @Nullable private static Runnable sMessageListener;
    private static final long SYNC_INTERVAL_MS = 4000;
    private static boolean sSyncing;
    private static final Runnable sSync = new Runnable() {
        @Override
        public void run() {
            if (!isRunning()) return;
            syncChats();
            sHandler.postDelayed(this, SYNC_INTERVAL_MS);
        }
    };

    private ClaudedroidRemote() {}

    static State getState() { return sState; }

    @Nullable static String getUrl() { return sUrl; }

    @Nullable static String getError() { return sError; }

    /** The folder it was started in ("~/projects/app"). */
    @Nullable static String getFolder() { return sFolder; }

    /** Whether it is on, in this project. */
    static boolean isServing(String projectId) {
        return isRunning() && projectId.equals(sProjectId);
    }

    static boolean isRunning() {
        return sState == State.STARTING || sState == State.ON;
    }

    /** Called on the main thread when the state changes (the chat's panel), or null. */
    static void setListener(@Nullable Runnable listener) {
        sListener = listener;
    }

    static void setMessageListener(@Nullable Runnable listener) {
        sMessageListener = listener;
    }

    /** Copies its conversations to the project's chats, in the background (one copy at a time). */
    private static void syncChats() {
        String projectId = sProjectId;
        File directory = sDirectory;
        if (projectId == null || directory == null || sSyncing) return;
        sSyncing = true;
        new Thread(() -> {
            boolean message = ClaudedroidRemoteChats.sync(projectId, directory);
            sHandler.post(() -> {
                sSyncing = false;
                if (message && sMessageListener != null) sMessageListener.run();
            });
        }, "claudedroid-remote-chats").start();
    }

    static void start(Context context, ClaudedroidProjects.Project project, String name) {
        if (isRunning()) return;
        Context app = context.getApplicationContext();
        File directory = project.getDirectory();
        //noinspection ResultOfMethodCallIgnored
        directory.mkdirs();
        trust(ClaudedroidProot.toVirtualPath(directory.getAbsolutePath()));
        // Remote Control draws its status for a terminal: `script` gives it one, and keeps what it
        // showed in ~/.claudedroid/remote.log (to see why it stopped). Without --spawn, it asks in a Git
        // project whether each session gets its own worktree, and waits for an answer that never comes.
        String script = "mkdir -p ~/.claudedroid; "
            + "cmd=$(printf '%q ' claude remote-control --name \"$1\" --spawn same-dir --permission-mode default ${2:+--settings \"$2\"}); "
            + ClaudedroidLimits.wrap(app, "script -qfec \"$cmd\" ~/.claudedroid/remote.log");
        sUrl = null;
        sError = null;
        sFolder = ClaudedroidToolText.shortenPath(project.path);
        sProjectId = project.id;
        sDirectory = directory;
        int generation = ++sGeneration;
        Thread previous = sStopping;
        setState(app, State.STARTING);
        sHandler.removeCallbacks(sSync);
        sHandler.postDelayed(sSync, SYNC_INTERVAL_MS);
        new Thread(() -> {
            // Claude refuses a second Remote Control in the same folder ("already served").
            if (previous != null) {
                try { previous.join(ClaudedroidProcess.STOP_TIMEOUT_MS + 2000); } catch (InterruptedException ignored) {}
            }
            // One left from before Android closed the app would still serve the folder.
            ClaudedroidProcess.killOrphans("remote-control --name");
            final Process process;
            try {
                File rules = ClaudedroidRules.settingsFile(app, project.id);
                String[] binds = preloadBinds(new File(TermuxConstants.TERMUX_PREFIX_DIR_PATH));
                process = ClaudedroidProcess.startBashIn(app, directory, true, binds, "-c", script, "bash", name,
                    rules == null ? "" : ClaudedroidProot.toVirtualPath(rules.getAbsolutePath()));
            } catch (Exception e) {
                Logger.logStackTraceWithMessage(LOG_TAG, "Could not start Remote Control", e);
                sHandler.post(() -> {
                    if (generation != sGeneration) return;
                    sError = e.getMessage();
                    setState(app, State.FAILED);
                });
                return;
            }
            sHandler.post(() -> {
                if (generation == sGeneration) sProcess = process;
                else sStopping = ClaudedroidProcess.terminate(process, 2); // stopped while it was starting
            });
            read(app, process);
        }, "claudedroid-remote").start();
    }

    static void stop(Context context) {
        sGeneration++;
        Process process = sProcess;
        sProcess = null;
        if (process != null) sStopping = ClaudedroidProcess.terminate(process, 2);
        sUrl = null;
        sHandler.removeCallbacks(sSync);
        syncChats(); // what came last
        setState(context.getApplicationContext(), State.OFF);
    }

    private static void read(Context context, Process process) {
        ArrayDeque<String> tail = new ArrayDeque<>();
        boolean answered = false;
        // Read in pieces, not lines: a question like "Enable Remote Control? (y/n)" ends without one.
        try (InputStreamReader reader = new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8)) {
            StringBuilder pending = new StringBuilder();
            char[] buffer = new char[4096];
            int count;
            while ((count = reader.read(buffer)) > 0) {
                pending.append(buffer, 0, count);
                // Without the terminal's colors and cursor moves.
                String screen = pending.toString().replaceAll("\u001B\\[[0-9;?]*[A-Za-z]", "")
                    .replaceAll("\u001B\\][^\u0007]*\u0007", "");
                // The first time, Claude Code asks to turn it on: the user already did, in the app's dialog.
                if (!answered && screen.contains("Enable Remote Control?")) {
                    answered = true;
                    try {
                        OutputStream stdin = process.getOutputStream();
                        stdin.write("y\r".getBytes(StandardCharsets.UTF_8));
                        stdin.flush();
                    } catch (Exception e) {
                        Logger.logError(LOG_TAG, "Could not answer Remote Control: " + e.getMessage());
                    }
                }
                int end = Math.max(screen.lastIndexOf('\n'), screen.lastIndexOf('\r'));
                if (end < 0) continue;
                for (String part : screen.substring(0, end).split("[\r\n]+")) {
                    String text = part.trim();
                    if (text.isEmpty()) continue;
                    Logger.logDebug(LOG_TAG, text);
                    tail.addLast(text);
                    while (tail.size() > 4) tail.removeFirst();
                    Matcher url = URL.matcher(text);
                    if (url.find()) {
                        String found = url.group().startsWith("https://") ? url.group() : "https://" + url.group();
                        sHandler.post(() -> {
                            if (sProcess != process || found.equals(sUrl)) return;
                            sUrl = found;
                            setState(context, State.ON);
                        });
                    }
                }
                pending.setLength(0);
                pending.append(screen.substring(end + 1));
            }
            process.waitFor();
        } catch (Exception e) {
            Logger.logDebug(LOG_TAG, "Remote Control output closed: " + e.getMessage());
        }
        String last = String.join("\n", tail);
        sHandler.post(() -> {
            if (sProcess != process) return; // stopped on purpose
            sProcess = null;
            sUrl = null;
            sError = last.isEmpty() ? null : last;
            sHandler.removeCallbacks(sSync);
            syncChats();
            setState(context, State.FAILED);
        });
    }

    /**
     * The user's settings set LD_PRELOAD to Termux's library (for Claude's commands), and Remote
     * Control starts each session with it straight from Claude's binary (glibc), which cannot load
     * it. In Remote Control's own proot, that path is the installer's library instead, the one its
     * launcher gives Claude: glibc programs load it, Termux's own ignore it.
     * Since 3.1.0 (the first with launcher-redirect.so) the installer sends those sessions through its
     * launcher, so nothing is replaced: that launcher checks its libraries and would not start.
     */
    static String[] preloadBinds(File prefix) {
        File libraries = new File(prefix, "libexec/claude-code-android");
        File shim = new File(libraries, "execpath.so");
        if (!shim.isFile() || new File(libraries, "launcher-redirect.so").isFile()) return new String[0];
        return new String[] {shim.getAbsolutePath() + ":" + ClaudedroidProot.toVirtualPath(prefix + "/lib/libtermux-exec-ld-preload.so")};
    }

    private static void setState(Context context, State state) {
        sState = state;
        ClaudedroidChatService.update(context);
        if (sListener != null) sListener.run();
    }

    /**
     * Remote Control asks whether to trust a new folder, with no terminal to answer on: the user
     * chose it in the app, so it is marked as trusted the way Claude Code itself does.
     */
    private static void trust(String folder) {
        File file = new File(TermuxConstants.TERMUX_HOME_DIR_PATH, ".claude.json");
        try {
            JSONObject config = file.isFile() ? new JSONObject(ClaudedroidTheme.readFile(file)) : new JSONObject();
            JSONObject projects = config.optJSONObject("projects");
            if (projects == null) config.put("projects", projects = new JSONObject());
            JSONObject project = projects.optJSONObject(folder);
            if (project == null) projects.put(folder, project = new JSONObject());
            if (project.optBoolean("hasTrustDialogAccepted")) return;
            project.put("hasTrustDialogAccepted", true);
            ClaudedroidTheme.writeFile(file, config.toString(2));
        } catch (Exception e) {
            Logger.logError(LOG_TAG, "Could not mark the folder as trusted: " + e.getMessage());
        }
    }
}
