package com.termux.app;

import android.app.ActivityManager;
import android.app.ApplicationExitInfo;
import android.content.Context;
import android.content.SharedPreferences;
import android.os.Build;
import android.os.StatFs;
import android.os.SystemClock;

import androidx.annotation.Nullable;
import androidx.annotation.RequiresApi;
import androidx.core.app.NotificationManagerCompat;

import com.termux.R;
import com.termux.shared.android.PermissionUtils;
import com.termux.shared.logger.Logger;
import com.termux.shared.termux.TermuxConstants;
import com.termux.shared.termux.shell.ClaudedroidProot;

import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.File;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * Claudedroid: what the Diagnostics screen checks, and whether Claude was cut off in the middle of
 * an answer (Android closed the app, it crashed, the phone restarted...).
 *
 * To know about a cut, the time an answer starts is saved and deleted when it ends: if it is still
 * there when the app starts, that answer never ended. Android 11+ also says why.
 */
final class ClaudedroidDiagnostics {

    enum State { OK, WARNING, PROBLEM }

    /** The checks, in the order they are shown. */
    enum Check {
        CLAUDE(R.string.claudedroid_diag_claude, "Claude Code"),
        ACCOUNT(R.string.claudedroid_diag_account, "Account"),
        INTERNET(R.string.claudedroid_diag_internet, "Internet"),
        SYSTEM(R.string.claudedroid_diag_system, "Base system (proot)"),
        BATTERY(R.string.claudedroid_diag_battery, "Battery unrestricted"),
        CHILDREN(R.string.claudedroid_diag_children, "Child processes allowed"),
        NOTIFICATIONS(R.string.claudedroid_diag_notifications, "Notifications"),
        STORAGE(R.string.claudedroid_diag_storage, "Shared storage"),
        SPACE(R.string.claudedroid_diag_space, "Free space");

        final int title;
        /** For the report, which is always in English. */
        final String reportName;

        Check(int title, String reportName) {
            this.title = title;
            this.reportName = reportName;
        }
    }

    static final class Result {
        final State state;
        /** For the screen, in the app's language. */
        final String text;

        Result(State state, String text) {
            this.state = state;
            this.text = text;
        }
    }

    private static final String LOG_TAG = "ClaudedroidDiagnostics";
    private static final long COMMAND_TIMEOUT_MS = 30_000;
    private static final int INTERNET_TIMEOUT_MS = 8000;
    static final long MB = 1024L * 1024;
    /** Claude Code is about 350 MB, and an update keeps the old one until the new one works. */
    private static final long SPACE_PROBLEM = 300 * MB, SPACE_WARNING = 1024 * MB;

    private ClaudedroidDiagnostics() {}

    // ---------------------------------------------------------------- checks

    /** Runs a check. Some take seconds: not on the main thread. */
    static Result run(Context context, Check check) {
        switch (check) {
            case CLAUDE: return checkClaude(context);
            case ACCOUNT: return checkAccount(context);
            case INTERNET: return checkInternet(context);
            case SYSTEM: return checkSystem(context);
            case BATTERY:
                return PermissionUtils.checkIfBatteryOptimizationsDisabled(context)
                    ? result(context, State.OK, R.string.claudedroid_diag_battery_ok)
                    : result(context, State.PROBLEM, R.string.claudedroid_diag_battery_bad);
            case CHILDREN:
                return areChildrenSafe(context) ? result(context, State.OK, R.string.claudedroid_diag_children_ok)
                    : result(context, State.WARNING, R.string.claudedroid_diag_children_bad);
            case NOTIFICATIONS:
                return NotificationManagerCompat.from(context).areNotificationsEnabled()
                    ? result(context, State.OK, R.string.claudedroid_diag_notifications_ok)
                    : result(context, State.WARNING, R.string.claudedroid_diag_notifications_bad);
            case STORAGE:
                return ClaudedroidStorage.isAvailable()
                    ? result(context, State.OK, R.string.claudedroid_diag_storage_ok)
                    : result(context, State.WARNING, R.string.claudedroid_diag_storage_bad);
            default:
                long free = freeBytes();
                return result(context, spaceState(free), R.string.claudedroid_diag_space_free,
                    android.text.format.Formatter.formatFileSize(context, free));
        }
    }

    /** Android's own setting for this, that no screen has before Android 14 (Developer options). */
    private static final String CHILDREN_SETTING = "settings_enable_monitor_phantom_procs";
    /** Turns off Android's limit on the programs an app starts. Android 12 has it in another place. */
    static final String CHILDREN_COMMAND = "settings put global " + CHILDREN_SETTING + " false; "
        + "/system/bin/device_config put activity_manager max_phantom_processes 2147483647";

    /** Since Android 12, what an app starts (Claude Code, ffmpeg...) can be closed while the app is not on screen. */
    static boolean areChildrenSafe(Context context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return true;
        try {
            String value = android.provider.Settings.Global.getString(context.getContentResolver(), CHILDREN_SETTING);
            return "false".equalsIgnoreCase(value) || "0".equals(value);
        } catch (RuntimeException e) { // a phone that does not let apps read it
            return false;
        }
    }

    /** With root or Shizuku, if the user turned them on. False: it has to be done from a computer. Not on the main thread. */
    static boolean allowChildren(Context context) {
        try {
            if (ClaudedroidPower.isShizukuOn(context) && ClaudedroidPower.shizukuState(context) == ClaudedroidPower.SHIZUKU_READY)
                ClaudedroidPower.ShizukuShell.run(context, CHILDREN_COMMAND, 20);
            else if (ClaudedroidPower.isRootOn(context)) ClaudedroidPowerService.exec(20, "su", "-c", CHILDREN_COMMAND);
            else return false;
        } catch (Exception e) {
            Logger.logDebug(LOG_TAG, "Could not allow child processes: " + e.getMessage());
        }
        return areChildrenSafe(context);
    }

    private static Result result(Context context, State state, int text, Object... arguments) {
        return new Result(state, ClaudedroidLocale.getString(context, text, arguments));
    }

    private static Result checkClaude(Context context) {
        if (ClaudedroidInstaller.get().isRunning()) return result(context, State.WARNING, R.string.claudedroid_diag_claude_installing);
        if (!ClaudedroidInstaller.isInstalled()) return result(context, State.PROBLEM, R.string.claudedroid_not_installed);
        String version = command(context, "exec claude --version");
        // "2.1.348 (Claude Code)": anything else is an error message.
        return version != null && !version.isEmpty() && Character.isDigit(version.charAt(0))
            ? new Result(State.OK, version.split("\n", 2)[0].replace(" (Claude Code)", ""))
            : result(context, State.PROBLEM, R.string.claudedroid_diag_claude_bad);
    }

    private static Result checkAccount(Context context) {
        if (ClaudedroidLogin.hasApiKey()) return result(context, State.OK, R.string.claudedroid_diag_account_key);
        if (!ClaudedroidInstaller.isInstalled()) return result(context, State.WARNING, R.string.claudedroid_diag_account_unknown);
        JSONObject[] account = new JSONObject[1];
        CountDownLatch answered = new CountDownLatch(1);
        ClaudedroidLogin.fetchAccount(context, answer -> { // gives up by itself after a while
            account[0] = answer;
            answered.countDown();
        });
        try {
            answered.await(COMMAND_TIMEOUT_MS + 5000, TimeUnit.MILLISECONDS);
        } catch (InterruptedException ignored) {}
        if (account[0] == null) return result(context, State.WARNING, R.string.claudedroid_diag_account_unknown);
        return account[0].optBoolean("loggedIn") ? result(context, State.OK, R.string.claudedroid_diag_account_ok)
            : result(context, State.PROBLEM, R.string.claudedroid_diag_account_bad);
    }

    /** Any answer from Claude's server counts, also an error: what matters is that it can be reached. */
    private static Result checkInternet(Context context) {
        HttpURLConnection connection = null;
        try {
            connection = (HttpURLConnection) new URL("https://api.anthropic.com/").openConnection();
            connection.setConnectTimeout(INTERNET_TIMEOUT_MS);
            connection.setReadTimeout(INTERNET_TIMEOUT_MS);
            connection.setRequestMethod("HEAD");
            connection.getResponseCode();
            return result(context, State.OK, R.string.claudedroid_diag_internet_ok);
        } catch (Exception e) {
            return result(context, State.PROBLEM, R.string.claudedroid_diag_internet_bad);
        } finally {
            if (connection != null) connection.disconnect();
        }
    }

    private static Result checkSystem(Context context) {
        if (!hasBaseSystem()) return result(context, State.PROBLEM, R.string.claudedroid_diag_system_missing);
        String output = ClaudedroidProot.isAvailable() ? command(context, "echo claudedroid-ok") : null;
        return output != null && output.contains("claudedroid-ok") ? result(context, State.OK, R.string.claudedroid_diag_system_ok)
            : result(context, State.PROBLEM, R.string.claudedroid_diag_system_bad);
    }

    static boolean hasBaseSystem() {
        return new File(TermuxConstants.TERMUX_BIN_PREFIX_DIR_PATH, "bash").exists();
    }

    static long freeBytes() {
        try {
            return new StatFs(TermuxConstants.TERMUX_FILES_DIR_PATH).getAvailableBytes();
        } catch (Exception e) {
            return 0;
        }
    }

    static State spaceState(long free) {
        return free < SPACE_PROBLEM ? State.PROBLEM : free < SPACE_WARNING ? State.WARNING : State.OK;
    }

    /** The output of a bash command, or null if it does not start or takes too long. */
    @Nullable
    private static String command(Context context, String command) {
        try {
            Process process = ClaudedroidProcess.startBash(context, true, "-c", command);
            process.getOutputStream().close();
            StringBuilder output = new StringBuilder();
            Thread reader = new Thread(() -> {
                try (BufferedReader in = new BufferedReader(new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8))) {
                    String line;
                    while ((line = in.readLine()) != null) output.append(line).append('\n');
                } catch (Exception ignored) {}
            }, "claudedroid-diagnostics-read");
            reader.start();
            reader.join(COMMAND_TIMEOUT_MS);
            if (reader.isAlive()) {
                ClaudedroidProcess.terminate(process, 1);
                return null;
            }
            return output.toString().trim();
        } catch (Exception e) {
            Logger.logDebug(LOG_TAG, "Could not run a check: " + e.getMessage());
            return null;
        }
    }

    // ---------------------------------------------------------------- an answer that was cut off

    /** Why an answer did not end. */
    enum Cut {
        /** Android closed the app in the background (battery saving, too many processes). */
        SYSTEM(R.string.claudedroid_cut_system),
        MEMORY(R.string.claudedroid_cut_memory),
        /** Claudedroid itself failed. */
        CRASH(R.string.claudedroid_cut_crash),
        /** Swiped away from the recent apps, or "Force stop". */
        USER(R.string.claudedroid_cut_user),
        RESTART(R.string.claudedroid_cut_restart),
        /** The app went on, but Claude Code was killed. */
        CLAUDE(R.string.claudedroid_cut_claude);

        final int text;

        Cut(int text) {
            this.text = text;
        }
    }

    private static final String PREFS = "claudedroid_diagnostics";
    private static final String KEY_BUSY_SINCE = "busy_since";
    /** The conversation of the chat on screen while it answers, and of the answer that was cut. */
    private static final String KEY_BUSY_SESSION = "busy_session", KEY_CUT_SESSION = "cut_session";
    /** The last times an answer went on by itself. */
    private static final String KEY_GO_ON = "go_on";
    private static final int MAX_GO_ON = 3;
    private static final long GO_ON_MS = 3600_000L;
    private static final String KEY_CUT = "cut", KEY_CUT_TIME = "cut_time", KEY_CUT_SEEN = "cut_seen";
    /** After this long a cut is not shown in Diagnostics any more. */
    private static final long CUT_RECENT_MS = 7 * 24 * 3600_000L;

    private static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    /** Claude starts or ends an answer. */
    static void setBusy(Context context, boolean busy) {
        SharedPreferences.Editor editor = prefs(context).edit();
        if (busy) editor.putLong(KEY_BUSY_SINCE, System.currentTimeMillis());
        else editor.remove(KEY_BUSY_SINCE).remove(KEY_BUSY_SESSION);
        editor.apply();
    }

    static void setBusySession(Context context, @Nullable String session) {
        prefs(context).edit().putString(KEY_BUSY_SESSION, session).apply();
    }

    /** The conversation whose answer was cut the last time Android closed the app, or null. */
    @Nullable
    static String cutSession(Context context) {
        return prefs(context).getString(KEY_CUT_SESSION, null);
    }

    /** Whether the phone has a network that reaches the Internet. */
    static boolean isOnline(Context context) {
        android.net.ConnectivityManager manager = (android.net.ConnectivityManager) context.getSystemService(Context.CONNECTIVITY_SERVICE);
        if (manager == null) return true;
        if (android.os.Build.VERSION.SDK_INT < 23) return manager.getActiveNetworkInfo() != null && manager.getActiveNetworkInfo().isConnected();
        android.net.NetworkCapabilities network = manager.getNetworkCapabilities(manager.getActiveNetwork());
        return network != null && network.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_VALIDATED);
    }

    /** One more time that an answer goes on by itself, or false: too many in an hour, something else is wrong. */
    static synchronized boolean takeGoOn(Context context) {
        long now = System.currentTimeMillis();
        StringBuilder recent = new StringBuilder();
        int count = 0;
        for (String time : prefs(context).getString(KEY_GO_ON, "").split(","))
            if (!time.isEmpty() && Math.abs(now - Long.parseLong(time)) < GO_ON_MS) {
                recent.append(time).append(',');
                count++;
            }
        if (count >= MAX_GO_ON) return false;
        prefs(context).edit().putString(KEY_GO_ON, recent.toString() + now).apply();
        return true;
    }

    /** When the app starts: was an answer left in the middle? Before the first {@link #setBusy}. */
    static void findCut(Context context) {
        long busySince = prefs(context).getLong(KEY_BUSY_SINCE, 0);
        prefs(context).edit().putString(KEY_CUT_SESSION, busySince == 0 ? null : prefs(context).getString(KEY_BUSY_SESSION, null)).apply();
        if (busySince == 0) return;
        setBusy(context, false);
        try {
            // Installing a new version closes the app too, and there is nothing to fix.
            if (context.getPackageManager().getPackageInfo(context.getPackageName(), 0).lastUpdateTime > busySince) return;
        } catch (Exception ignored) {}
        Cut cut = null;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) cut = exitReason(context, busySince);
        if (cut == null)
            cut = System.currentTimeMillis() - SystemClock.elapsedRealtime() > busySince ? Cut.RESTART : Cut.SYSTEM;
        saveCut(context, cut);
    }

    /** How the app's last process ended, if it was after since. */
    @RequiresApi(Build.VERSION_CODES.R)
    @Nullable
    private static Cut exitReason(Context context, long since) {
        try {
            ActivityManager manager = (ActivityManager) context.getSystemService(Context.ACTIVITY_SERVICE);
            for (ApplicationExitInfo info : manager.getHistoricalProcessExitReasons(null, 0, 10)) // newest first
                if (context.getPackageName().equals(info.getProcessName()))
                    return info.getTimestamp() >= since ? cutFor(info.getReason()) : null;
        } catch (Exception e) {
            Logger.logDebug(LOG_TAG, "No exit reasons: " + e.getMessage());
        }
        return null;
    }

    @RequiresApi(Build.VERSION_CODES.R)
    static Cut cutFor(int reason) {
        switch (reason) {
            case ApplicationExitInfo.REASON_LOW_MEMORY: return Cut.MEMORY;
            case ApplicationExitInfo.REASON_CRASH:
            case ApplicationExitInfo.REASON_CRASH_NATIVE:
            case ApplicationExitInfo.REASON_ANR:
            case ApplicationExitInfo.REASON_INITIALIZATION_FAILURE: return Cut.CRASH;
            case ApplicationExitInfo.REASON_USER_REQUESTED:
            case ApplicationExitInfo.REASON_USER_STOPPED: return Cut.USER;
            default: return Cut.SYSTEM;
        }
    }

    static void saveCut(Context context, Cut cut) {
        prefs(context).edit().putString(KEY_CUT, cut.name()).putLong(KEY_CUT_TIME, System.currentTimeMillis())
            .putBoolean(KEY_CUT_SEEN, false).apply();
    }

    /** The cut the user was not told about yet, or null. It counts as told from now on. */
    @Nullable
    static Cut takeUnseenCut(Context context) {
        if (prefs(context).getBoolean(KEY_CUT_SEEN, true)) return null;
        prefs(context).edit().putBoolean(KEY_CUT_SEEN, true).apply();
        return recentCut(context);
    }

    /** The last cut, if it was in the last days, or null. */
    @Nullable
    static Cut recentCut(Context context) {
        if (System.currentTimeMillis() - cutTime(context) > CUT_RECENT_MS) return null;
        try {
            return Cut.valueOf(prefs(context).getString(KEY_CUT, ""));
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    static long cutTime(Context context) {
        return prefs(context).getLong(KEY_CUT_TIME, 0);
    }
}
