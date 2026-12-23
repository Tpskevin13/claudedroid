package com.termux.app;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;

import com.termux.shared.logger.Logger;
import com.termux.shared.termux.TermuxConstants;

import androidx.annotation.Nullable;

import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.File;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Claudedroid: logs in to Claude Code without showing the terminal. Runs "claude auth login"
 * in the background and opens its login page in the browser.
 *
 * Claude Code wants to open the browser itself with a link that comes back to it through
 * http://localhost (the login then finishes by itself, with no code to copy). A small "xdg-open"
 * script in front of PATH (and BROWSER) catches that link and saves it to
 * ~/.claudedroid/login-url, and the app opens it. If it never arrives, the app opens the link
 * Claude Code prints, whose page shows a code to paste.
 *
 * The API key option saves the key and points Claude Code to it with the apiKeyHelper setting.
 */
final class ClaudedroidLogin {

    interface StatusCallback {
        void onStatus(boolean loggedIn);
    }

    interface Listener {
        void onUrl(String url);
        void onFinished(boolean success, String detail);
    }

    static final String SUBSCRIPTION = "--claudeai", CONSOLE = "--console";

    private static final String LOG_TAG = "ClaudedroidLogin";
    private static final Pattern URL = Pattern.compile("https://\\S+");

    /** How long to wait for the automatic link after the printed one appears. */
    private static final long AUTO_URL_WAIT_MS = 2000;
    /** How long "claude auth status" may take. */
    private static final long STATUS_TIMEOUT_MS = 30_000;

    private final Handler mHandler = new Handler(Looper.getMainLooper());
    private Process mProcess;
    private OutputStream mStdin;

    interface AccountCallback {
        /** @param account the JSON of "claude auth status" (loggedIn, email, subscriptionType...), or null. */
        void onAccount(@Nullable JSONObject account);
    }

    /** Asks "claude auth status --json" whether Claude Code is logged in. Calls back on the main thread. */
    static void checkStatus(Context context, StatusCallback callback) {
        fetchAccount(context, account -> callback.onStatus(hasApiKey() || (account != null && account.optBoolean("loggedIn"))));
    }

    /** The account details from "claude auth status --json". Calls back on the main thread. */
    static void fetchAccount(Context context, AccountCallback callback) {
        Handler handler = new Handler(Looper.getMainLooper());
        if (!ClaudedroidInstaller.isInstalled()) { // nobody to ask
            handler.post(() -> callback.onAccount(null));
            return;
        }
        final Process[] running = {null};
        final AtomicBoolean answered = new AtomicBoolean();
        // Without network Claude Code can take very long: give up after a while instead of waiting forever.
        handler.postDelayed(() -> {
            if (!answered.compareAndSet(false, true)) return;
            Process process = running[0];
            if (process != null) ClaudedroidProcess.terminate(process, 1);
            callback.onAccount(null);
        }, STATUS_TIMEOUT_MS);
        new Thread(() -> {
            JSONObject account = null;
            try {
                String output = run(context, "exec claude auth status --json", running);
                int start = output.indexOf("{");
                if (start >= 0) account = new JSONObject(output.substring(start));
            } catch (Exception e) {
                Logger.logDebug(LOG_TAG, "Could not check the login: " + e.getMessage());
            }
            final JSONObject result = account;
            handler.post(() -> {
                if (answered.compareAndSet(false, true)) callback.onAccount(result);
            });
        }, "claudedroid-auth-status").start();
    }

    /** Logs out of Claude Code and forgets the API key. Calls back on the main thread. */
    static void logout(Context context, Runnable done) {
        Handler handler = new Handler(Looper.getMainLooper());
        new Thread(() -> {
            try {
                run(context, "exec claude auth logout", new Process[1]);
            } catch (Exception e) {
                Logger.logDebug(LOG_TAG, "Logout failed: " + e.getMessage());
            }
            removeApiKey();
            handler.post(done);
        }, "claudedroid-logout").start();
    }

    /** Runs a bash command and returns its output (stdout and stderr). */
    private static String run(Context context, String command, Process[] running) throws Exception {
        Process process = ClaudedroidProcess.startBash(context, true, "-c", command);
        running[0] = process;
        process.getOutputStream().close();
        StringBuilder output = new StringBuilder();
        try (BufferedReader reader = new BufferedReader(
            new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) output.append(line).append('\n');
        }
        process.waitFor();
        return output.toString();
    }

    /** Starts "claude auth login" with SUBSCRIPTION or CONSOLE. */
    void start(Context context, String method, Listener listener) {
        cancel();
        final File urlFile = getUrlFile();
        //noinspection ResultOfMethodCallIgnored
        urlFile.delete();
        writeOpenScript();
        final Process process;
        try {
            process = ClaudedroidProcess.startBash(context, true, "-c",
                "export PATH=\"$HOME/.claudedroid/bin:$PATH\" BROWSER=\"$HOME/.claudedroid/bin/xdg-open\"; "
                    + "exec claude auth login " + method);
        } catch (Exception e) {
            listener.onFinished(false, e.getMessage());
            return;
        }
        mProcess = process;
        mStdin = process.getOutputStream();

        new Thread(() -> {
            String lastLine = "";
            boolean urlSent = false;
            try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    line = line.replaceAll("\u001B\\[[0-9;?]*[A-Za-z]", "").trim();
                    if (line.isEmpty()) continue;
                    Logger.logDebug(LOG_TAG, line);
                    Matcher matcher = URL.matcher(line);
                    if (!urlSent && matcher.find()) {
                        urlSent = true;
                        final String url = waitForAutoUrl(urlFile, matcher.group());
                        mHandler.post(() -> { if (mProcess == process) listener.onUrl(url); });
                    } else {
                        lastLine = line;
                    }
                }
                int exitCode = process.waitFor();
                final boolean success = exitCode == 0;
                final String detail = lastLine;
                // Claude Code uses a saved API key before the account (and charges it): this login is the choice now.
                if (success) removeApiKey();
                mHandler.post(() -> {
                    if (mProcess != process) return; // cancelled
                    mProcess = null;
                    mStdin = null;
                    listener.onFinished(success, detail);
                });
            } catch (Exception e) {
                Logger.logDebug(LOG_TAG, "Login output closed: " + e.getMessage());
            }
        }, "claudedroid-login").start();
    }

    /** The link Claude Code tried to open (comes back by itself), or the printed one. */
    private static String waitForAutoUrl(File urlFile, String printedUrl) {
        long end = System.currentTimeMillis() + AUTO_URL_WAIT_MS;
        while (System.currentTimeMillis() < end) {
            String url = ClaudedroidTheme.readFile(urlFile).trim();
            if (url.startsWith("https://")) return url;
            try {
                Thread.sleep(150);
            } catch (InterruptedException e) {
                break;
            }
        }
        return printedUrl;
    }

    private static File getUrlFile() {
        return new File(TermuxConstants.TERMUX_HOME_DIR_PATH, ".claudedroid/login-url");
    }

    /** ~/.claudedroid/bin/xdg-open: saves the link instead of opening it. */
    private static void writeOpenScript() {
        File script = new File(TermuxConstants.TERMUX_HOME_DIR_PATH, ".claudedroid/bin/xdg-open");
        ClaudedroidTheme.writeFile(script, "#!/data/data/com.termux/files/usr/bin/sh\n"
            + "# Claudedroid: catches the login link so the app can open it (ClaudedroidLogin.java).\n"
            + "printf '%s\\n' \"$1\" > \"$HOME/.claudedroid/login-url\"\n");
        //noinspection ResultOfMethodCallIgnored
        script.setExecutable(true, true);
    }

    boolean isRunning() {
        return mProcess != null;
    }

    /** Sends the code shown by the browser page. */
    void sendCode(String code) {
        final OutputStream stdin = mStdin;
        if (stdin == null) return;
        final byte[] bytes = (code.trim() + "\n").getBytes(StandardCharsets.UTF_8);
        new Thread(() -> {
            try {
                stdin.write(bytes);
                stdin.flush();
            } catch (Exception e) {
                Logger.logDebug(LOG_TAG, "Could not send the code: " + e.getMessage());
            }
        }).start();
    }

    void cancel() {
        Process process = mProcess;
        mProcess = null;
        mStdin = null;
        if (process != null) ClaudedroidProcess.terminate(process, 1); // destroy() alone leaves it running inside proot
    }

    // ---------------------------------------------------------------- API key

    private static File getApiKeyFile() {
        return new File(TermuxConstants.TERMUX_HOME_DIR_PATH, ".claudedroid/api-key");
    }

    static boolean hasApiKey() {
        return getApiKeyFile().length() > 0;
    }

    /** Deletes the saved key and the apiKeyHelper setting. */
    private static void removeApiKey() {
        //noinspection ResultOfMethodCallIgnored
        getApiKeyFile().delete();
        File settingsFile = new File(TermuxConstants.TERMUX_HOME_DIR_PATH, ".claude/settings.json");
        if (!settingsFile.exists()) return;
        try {
            JSONObject settings = new JSONObject(ClaudedroidTheme.readFile(settingsFile));
            if (settings.remove("apiKeyHelper") != null) ClaudedroidTheme.writeFile(settingsFile, settings.toString(2));
        } catch (Exception e) {
            Logger.logStackTraceWithMessage(LOG_TAG, "Could not update ~/.claude/settings.json", e);
        }
    }

    /**
     * Saves the key in ~/.claudedroid/api-key (readable only by the app) and sets
     * "apiKeyHelper" in ~/.claude/settings.json, so Claude Code reads it from there.
     */
    static boolean saveApiKey(String key) {
        File keyFile = getApiKeyFile();
        ClaudedroidTheme.writeFile(keyFile, key.trim() + "\n");
        //noinspection ResultOfMethodCallIgnored
        keyFile.setReadable(false, false);
        //noinspection ResultOfMethodCallIgnored
        keyFile.setReadable(true, true);

        File settingsFile = new File(TermuxConstants.TERMUX_HOME_DIR_PATH, ".claude/settings.json");
        try {
            String current = settingsFile.exists() ? ClaudedroidTheme.readFile(settingsFile).trim() : "";
            JSONObject settings = current.isEmpty() ? new JSONObject() : new JSONObject(current);
            settings.put("apiKeyHelper", "cat ~/.claudedroid/api-key");
            ClaudedroidTheme.writeFile(settingsFile, settings.toString(2));
            return true;
        } catch (Exception e) {
            Logger.logStackTraceWithMessage(LOG_TAG, "Could not update ~/.claude/settings.json", e);
            return false;
        }
    }
}
