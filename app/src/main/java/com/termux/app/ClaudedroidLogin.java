package com.termux.app;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;

import com.termux.shared.logger.Logger;
import com.termux.shared.termux.TermuxConstants;

import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.File;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Claudedroid: logs in to Claude Code without showing the terminal. Runs "claude auth login"
 * in the background: the app opens the link it prints in the browser and, if the page shows a
 * code, sends the code the user pastes. The API key option saves the key and points Claude Code
 * to it with the apiKeyHelper setting.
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

    private final Handler mHandler = new Handler(Looper.getMainLooper());
    private Process mProcess;
    private OutputStream mStdin;

    /** Asks "claude auth status --json" whether Claude Code is logged in. Calls back on the main thread. */
    static void checkStatus(Context context, StatusCallback callback) {
        Handler handler = new Handler(Looper.getMainLooper());
        new Thread(() -> {
            boolean loggedIn = hasApiKey();
            if (!loggedIn) {
                try {
                    Process process = ClaudedroidProcess.startBash(context, false, "-c", "exec claude auth status --json");
                    process.getOutputStream().close();
                    StringBuilder output = new StringBuilder();
                    try (BufferedReader reader = new BufferedReader(
                        new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8))) {
                        String line;
                        while ((line = reader.readLine()) != null) output.append(line).append('\n');
                    }
                    process.waitFor();
                    int start = output.indexOf("{");
                    if (start >= 0) loggedIn = new JSONObject(output.substring(start)).optBoolean("loggedIn");
                } catch (Exception e) {
                    Logger.logDebug(LOG_TAG, "Could not check the login: " + e.getMessage());
                }
            }
            final boolean result = loggedIn;
            handler.post(() -> callback.onStatus(result));
        }, "claudedroid-auth-status").start();
    }

    /** Starts "claude auth login" with SUBSCRIPTION or CONSOLE. */
    void start(Context context, String method, Listener listener) {
        cancel();
        final Process process;
        try {
            process = ClaudedroidProcess.startBash(context, true, "-c", "BROWSER=true exec claude auth login " + method);
            // BROWSER=true: the app opens the link itself (see onUrl), Claude Code must not open it again.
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
                        final String url = matcher.group();
                        mHandler.post(() -> { if (mProcess == process) listener.onUrl(url); });
                    } else {
                        lastLine = line;
                    }
                }
                int exitCode = process.waitFor();
                final boolean success = exitCode == 0;
                final String detail = lastLine;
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
        if (process != null) process.destroy();
    }

    // ---------------------------------------------------------------- API key

    private static File getApiKeyFile() {
        return new File(TermuxConstants.TERMUX_HOME_DIR_PATH, ".claudedroid/api-key");
    }

    static boolean hasApiKey() {
        return getApiKeyFile().length() > 0;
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
            JSONObject settings = settingsFile.exists()
                ? new JSONObject(ClaudedroidTheme.readFile(settingsFile)) : new JSONObject();
            settings.put("apiKeyHelper", "cat ~/.claudedroid/api-key");
            ClaudedroidTheme.writeFile(settingsFile, settings.toString(2));
            return true;
        } catch (Exception e) {
            Logger.logStackTraceWithMessage(LOG_TAG, "Could not update ~/.claude/settings.json", e);
            return false;
        }
    }
}
