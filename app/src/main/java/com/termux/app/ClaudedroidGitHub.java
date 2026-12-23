package com.termux.app;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.widget.Toast;

import androidx.annotation.Nullable;

import com.termux.R;
import com.termux.shared.logger.Logger;
import com.termux.shared.termux.TermuxConstants;

import java.io.BufferedReader;
import java.io.File;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Claudedroid: the user's GitHub account for git and gh (Settings > Account), so Claude can clone,
 * commit and push from the phone. Logs in with gh's device code: the user types the code on
 * github.com, the app never sees a password. Then git uses gh's login, and commits are signed
 * with the account's name and its private noreply address.
 */
final class ClaudedroidGitHub {

    private static final String LOG_TAG = "ClaudedroidGitHub";
    private static final String DEVICE_URL = "https://github.com/login/device";
    private static final Pattern CODE = Pattern.compile("\\b([A-Z0-9]{4}-[A-Z0-9]{4})\\b");

    private static final Handler sHandler = new Handler(Looper.getMainLooper());
    @Nullable private static Process sLogin;

    private ClaudedroidGitHub() {}

    /** The logged-in account, read from gh's config (no network), or null. */
    @Nullable
    static String user() {
        File hosts = new File(TermuxConstants.TERMUX_HOME_DIR_PATH, ".config/gh/hosts.yml");
        if (!hosts.isFile()) return null;
        try {
            boolean github = false;
            for (String line : ClaudedroidTheme.readFile(hosts).split("\n")) {
                if (!line.startsWith(" ")) github = line.trim().startsWith("github.com:");
                else if (github && line.trim().startsWith("user:")) {
                    String user = line.trim().substring(5).trim();
                    if (!user.isEmpty()) return user;
                }
            }
        } catch (Exception ignored) {}
        return null;
    }

    static void login(Activity activity, Runnable onDone) {
        if (sLogin != null) return;
        Context app = activity.getApplicationContext();
        // GitHub CLI is an optional tool: install it the first time (its output goes to a log,
        // so only the error's last lines reach the dialog).
        String script = "command -v gh >/dev/null 2>&1 || { mkdir -p ~/.claudedroid;"
            + " { export DEBIAN_FRONTEND=noninteractive; apt-get update -q"
            + " && apt-get install -y -q -o Dpkg::Options::=--force-confnew gh; } > ~/.claudedroid/gh-install.log 2>&1"
            + " || { echo 'Could not install GitHub CLI (gh). Check the internet connection and try again.';"
            + " tail -n 4 ~/.claudedroid/gh-install.log; exit 1; }; }"
            + " && gh auth login --hostname github.com --git-protocol https --web --skip-ssh-key"
            + " && gh auth setup-git"
            // The account's name and its noreply address, unless git already has them.
            + " && { [ -n \"$(git config --global user.name)\" ] || git config --global user.name \"$(gh api user --jq .login)\"; }"
            + " && { [ -n \"$(git config --global user.email)\" ] || git config --global user.email"
            + " \"$(gh api user --jq '(.id|tostring) + \"+\" + .login + \"@users.noreply.github.com\"')\"; }";
        final Process process;
        try {
            process = ClaudedroidProcess.startBashIn(app, new File(TermuxConstants.TERMUX_HOME_DIR_PATH), true, "-c", script);
        } catch (Exception e) {
            Logger.logStackTraceWithMessage(LOG_TAG, "Could not start gh", e);
            Toast.makeText(activity, R.string.claudedroid_github_failed, Toast.LENGTH_LONG).show();
            return;
        }
        sLogin = process;
        AlertDialog dialog = new AlertDialog.Builder(activity)
            .setTitle(R.string.claudedroid_github_title)
            .setMessage(R.string.claudedroid_github_waiting)
            .setNegativeButton(android.R.string.cancel, (d, w) -> {
                if (sLogin == process) sLogin = null;
                ClaudedroidProcess.terminate(process, 1); // destroy() alone leaves gh running inside proot
            })
            .setCancelable(false)
            .show();

        new Thread(() -> {
            StringBuilder output = new StringBuilder();
            boolean codeShown = false;
            try (BufferedReader reader = new BufferedReader(new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8))) {
                OutputStream stdin = process.getOutputStream();
                String line;
                while ((line = reader.readLine()) != null) {
                    output.append(line).append('\n');
                    Matcher code = CODE.matcher(line);
                    if (!codeShown && code.find()) {
                        codeShown = true;
                        String value = code.group(1);
                        sHandler.post(() -> showCode(activity, dialog, value));
                        // gh may wait for Enter before "opening the browser" (it cannot here).
                        try {
                            stdin.write('\n');
                            stdin.flush();
                        } catch (Exception ignored) {}
                    }
                }
            } catch (Exception e) {
                Logger.logDebug(LOG_TAG, "gh output closed: " + e.getMessage());
            }
            try {
                int exit = process.waitFor();
                sHandler.post(() -> {
                    if (sLogin != process) return; // cancelled
                    sLogin = null;
                    if (dialog.isShowing()) dialog.dismiss();
                    if (sCodeDialog != null && sCodeDialog.isShowing()) sCodeDialog.dismiss();
                    sCodeDialog = null;
                    if (exit == 0) {
                        Toast.makeText(app, ClaudedroidLocale.getString(app, R.string.claudedroid_github_done, user()), Toast.LENGTH_LONG).show();
                    } else if (activity.isFinishing() || activity.isDestroyed()) {
                        Toast.makeText(app, ClaudedroidLocale.getString(app, R.string.claudedroid_github_failed), Toast.LENGTH_LONG).show();
                        return;
                    } else {
                        Logger.logError(LOG_TAG, "gh auth login failed: " + output);
                        new AlertDialog.Builder(activity)
                            .setTitle(R.string.claudedroid_github_failed)
                            .setMessage(output.toString().trim())
                            .setPositiveButton(android.R.string.ok, null)
                            .show();
                    }
                    onDone.run();
                });
            } catch (InterruptedException ignored) {}
        }, "claudedroid-github").start();
    }

    /** The one-time code: copy it and open github.com/login/device, where it is pasted. */
    private static void showCode(Activity activity, AlertDialog dialog, String code) {
        if (activity.isFinishing() || activity.isDestroyed() || !dialog.isShowing()) {
            // Nobody can type the code any more: left waiting, it would block the next login.
            Process process = sLogin;
            sLogin = null;
            if (process != null) ClaudedroidProcess.terminate(process, 1);
            return;
        }
        dialog.dismiss(); // "Waiting…" becomes the dialog with the code
        AlertDialog codeDialog = new AlertDialog.Builder(activity)
            .setTitle(R.string.claudedroid_github_title)
            .setMessage(activity.getString(R.string.claudedroid_github_code, code))
            .setPositiveButton(R.string.claudedroid_github_open, null)
            .setNegativeButton(android.R.string.cancel, (d, w) -> {
                Process process = sLogin;
                sLogin = null;
                if (process != null) ClaudedroidProcess.terminate(process, 1);
            })
            .setCancelable(false)
            .create();
        codeDialog.setOnShowListener(d -> codeDialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            ClipboardManager clipboard = (ClipboardManager) activity.getSystemService(Context.CLIPBOARD_SERVICE);
            if (clipboard != null) clipboard.setPrimaryClip(ClipData.newPlainText("GitHub code", code));
            Toast.makeText(activity, R.string.claudedroid_github_copied, Toast.LENGTH_SHORT).show();
            try {
                activity.startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(DEVICE_URL)));
            } catch (Exception e) {
                Toast.makeText(activity, DEVICE_URL, Toast.LENGTH_LONG).show();
            }
        }));
        codeDialog.show();
        sCodeDialog = codeDialog;
    }

    @Nullable private static AlertDialog sCodeDialog;

    static void logout(Activity activity, Runnable onDone) {
        new AlertDialog.Builder(activity)
            .setTitle(activity.getString(R.string.claudedroid_github_logout_confirm, user()))
            .setMessage(R.string.claudedroid_github_logout_text)
            .setPositiveButton(R.string.claudedroid_github_logout, (d, w) -> new Thread(() -> {
                try {
                    Process process = ClaudedroidProcess.startBashIn(activity.getApplicationContext(),
                        new File(TermuxConstants.TERMUX_HOME_DIR_PATH), true, "-c", "gh auth logout --hostname github.com");
                    process.getOutputStream().close();
                    process.waitFor();
                } catch (Exception e) {
                    Logger.logError(LOG_TAG, "gh auth logout failed: " + e.getMessage());
                }
                sHandler.post(onDone);
            }, "claudedroid-github-logout").start())
            .setNegativeButton(android.R.string.cancel, null)
            .show();
    }
}
