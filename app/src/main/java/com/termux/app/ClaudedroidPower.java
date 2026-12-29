package com.termux.app;

import android.content.ComponentName;
import android.content.Context;
import android.content.ServiceConnection;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.IBinder;
import android.os.SystemClock;

import androidx.annotation.Nullable;
import androidx.annotation.RequiresApi;

import com.termux.BuildConfig;
import com.termux.shared.logger.Logger;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import rikka.shizuku.Shizuku;

/**
 * Claudedroid: advanced access (Settings > Advanced access). Two tools for Claude Code, each off
 * by default: root_shell (su, for rooted phones) and shizuku_shell (the permissions of adb,
 * through the Shizuku app, no root needed). They are served by {@link ClaudedroidPhone}'s server.
 *
 * Every command asks, with no "always allow". This class enforces it itself: it only runs a
 * command that the user has just approved in the chat (see {@link #approve}), so neither a rule in
 * Claude Code's settings nor another program that finds the server's token can skip the question.
 */
final class ClaudedroidPower {

    private static final String LOG_TAG = "ClaudedroidPower";
    private static final String PREFS = "claudedroid_power";
    private static final String KEY_ROOT = "root", KEY_SHIZUKU = "shizuku";

    /** The tools are "mcp__power__…" in Claude Code. */
    static final String SERVER = "power";
    static final String PATH = "/power";
    private static final String TOOL_PREFIX = "mcp__" + SERVER + "__";
    private static final String ROOT_TOOL = "root_shell", SHIZUKU_TOOL = "shizuku_shell";

    static final String SHIZUKU_PACKAGE = "moe.shizuku.privileged.api";
    static final String SHIZUKU_URL = "https://shizuku.rikka.app/";
    static final int SHIZUKU_REQUEST = 1846;

    /** An approval is for the call that follows it, not for later. */
    private static final long APPROVAL_MS = 60_000;
    private static final int DEFAULT_TIMEOUT = 45, MAX_TIMEOUT = 300;

    static final String INSTRUCTIONS = "Shell commands on this Android phone with more permissions than the Claudedroid app has. "
        + "root_shell runs as root (su); shizuku_shell runs as the adb shell user, through Shizuku. "
        + "Use them only when the user's request needs them; use Bash for everything else. If both are there, prefer shizuku_shell when it is enough. "
        + "They run Android's own /system/bin/sh, not the Linux environment of Bash: use pm, am, settings, dumpsys, input, getprop…, and real paths. "
        + "The user reads each command before it runs, unless they chose to allow everything: keep commands short, one purpose each, and say in the chat what each one is for. "
        + "Before anything that can lose data, uninstall system apps or stop the phone from starting (writing to partitions, /system, /data, modules), "
        + "explain the risk and how to undo it, and wait for the user's answer.";

    private static final class Approval {
        final String tool, command;
        final long until = SystemClock.elapsedRealtime() + APPROVAL_MS;

        Approval(String tool, String command) {
            this.tool = tool;
            this.command = command;
        }
    }

    private static final List<Approval> sApprovals = new ArrayList<>();

    private ClaudedroidPower() {}

    // ---------------------------------------------------------------- options

    private static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    static boolean isRootOn(Context context) {
        return prefs(context).getBoolean(KEY_ROOT, false);
    }

    static void setRootOn(Context context, boolean on) {
        set(context, KEY_ROOT, on);
    }

    static boolean isShizukuOn(Context context) {
        return prefs(context).getBoolean(KEY_SHIZUKU, false);
    }

    static void setShizukuOn(Context context, boolean on) {
        set(context, KEY_SHIZUKU, on);
        if (!on && isShizukuSupported()) ShizukuShell.stop(context);
    }

    private static void set(Context context, String key, boolean on) {
        prefs(context).edit().putBoolean(key, on).apply();
        synchronized (sApprovals) {
            sApprovals.clear();
        }
        ClaudedroidChat.restart(); // the tools come and go with Claude Code's next start
    }

    // ---------------------------------------------------------------- the user's OK

    static boolean isTool(@Nullable String toolName) {
        return toolName != null && toolName.startsWith(TOOL_PREFIX);
    }

    /** The name in the chat: "Root" or "Shizuku". */
    static String label(String toolName) {
        return toolName.endsWith(ROOT_TOOL) ? "Root" : "Shizuku";
    }

    /** The user allowed this command in the chat: it can run once, now. */
    static void approve(String toolName, @Nullable JSONObject input) {
        if (!isTool(toolName) || input == null) return;
        synchronized (sApprovals) {
            sApprovals.add(new Approval(toolName.substring(TOOL_PREFIX.length()), input.optString("command")));
        }
    }

    static boolean takeApproval(String tool, String command) {
        long now = SystemClock.elapsedRealtime();
        synchronized (sApprovals) {
            for (Iterator<Approval> it = sApprovals.iterator(); it.hasNext(); ) {
                Approval approval = it.next();
                if (approval.until < now) it.remove();
                else if (approval.tool.equals(tool) && approval.command.equals(command)) {
                    it.remove();
                    return true;
                }
            }
        }
        return false;
    }

    // ---------------------------------------------------------------- Claude Code

    /** The server for Claude Code's config, or null when both are off. */
    @Nullable
    static JSONObject serverConfig(Context context) throws JSONException {
        return isRootOn(context) || isShizukuOn(context) ? ClaudedroidPhone.configFor(PATH) : null;
    }

    static JSONArray tools() throws JSONException {
        JSONArray tools = new JSONArray();
        Context context = ClaudedroidChat.appContext();
        if (context == null) return tools;
        String asks = ClaudedroidOptions.isAllowAll(context) ? "The user allowed them all without being asked: be careful with what cannot be undone." : "The user approves each one.";
        if (isRootOn(context)) tools.put(tool(ROOT_TOOL, "Runs a command as root (su) in Android's shell. " + asks));
        if (isShizukuOn(context)) tools.put(tool(SHIZUKU_TOOL,
            "Runs a command with adb's permissions (shell user, through Shizuku) in Android's shell. " + asks));
        return tools;
    }

    private static JSONObject tool(String name, String description) throws JSONException {
        return ClaudedroidPhone.tool(name, description, new JSONObject()
            .put("command", new JSONObject().put("type", "string").put("description", "the command, for /system/bin/sh"))
            .put("timeout_seconds", new JSONObject().put("type", "number")
                .put("description", "default " + DEFAULT_TIMEOUT + ", at most " + MAX_TIMEOUT)), false, "command");
    }

    static JSONObject call(String name, @Nullable JSONObject arguments) throws JSONException {
        Context context = ClaudedroidChat.appContext();
        boolean root = ROOT_TOOL.equals(name);
        if (!root && !SHIZUKU_TOOL.equals(name)) return ClaudedroidPhone.error("Unknown tool " + name + ".");
        if (!root && Build.VERSION.SDK_INT < Build.VERSION_CODES.N) return ClaudedroidPhone.error("Shizuku needs Android 7.");
        if (context == null || !(root ? isRootOn(context) : isShizukuOn(context)))
            return ClaudedroidPhone.error("It is off in Claudedroid (Settings > Advanced access).");
        String command = arguments == null ? "" : arguments.optString("command");
        if (command.trim().isEmpty()) return ClaudedroidPhone.error("command is empty.");
        if (!takeApproval(name, command))
            return ClaudedroidPhone.error("Not run: the user has to approve this exact command in the Claudedroid chat. "
                + "If a permission rule allows this tool without asking, it has to be removed.");
        int timeout = Math.max(1, Math.min(MAX_TIMEOUT, arguments.optInt("timeout_seconds", DEFAULT_TIMEOUT)));
        try {
            String output = root ? ClaudedroidPowerService.exec(timeout, "su", "-c", command) : ShizukuShell.run(context, command, timeout);
            JSONObject result = ClaudedroidPhone.ok(output);
            return output.endsWith("[exit code 0]") ? result : result.put("isError", true);
        } catch (Exception e) {
            Logger.logStackTraceWithMessage(LOG_TAG, name + " failed", e);
            return ClaudedroidPhone.error("Could not run it: " + e.getMessage());
        }
    }

    // ---------------------------------------------------------------- root

    static final int ROOT_OK = 0, ROOT_DENIED = 1, ROOT_NONE = 2;

    /** Asks for root (Magisk, KernelSU… show their own question) and waits. Not on the main thread. */
    static int checkRoot() {
        try {
            return ClaudedroidPowerService.exec(60, "su", "-c", "id -u").equals("0\n[exit code 0]") ? ROOT_OK : ROOT_DENIED;
        } catch (IOException e) {
            return ROOT_NONE; // there is no su
        } catch (InterruptedException e) {
            return ROOT_DENIED;
        }
    }

    // ---------------------------------------------------------------- Shizuku

    static final int SHIZUKU_UNSUPPORTED = 0, SHIZUKU_MISSING = 1, SHIZUKU_STOPPED = 2, SHIZUKU_NO_PERMISSION = 3, SHIZUKU_READY = 4;

    static boolean isShizukuSupported() {
        return Build.VERSION.SDK_INT >= Build.VERSION_CODES.N;
    }

    static int shizukuState(Context context) {
        return isShizukuSupported() ? ShizukuShell.state(context) : SHIZUKU_UNSUPPORTED;
    }

    /** Everything that touches Shizuku's library, which needs Android 7: not loaded before that. */
    @RequiresApi(Build.VERSION_CODES.N)
    static final class ShizukuShell {

        @Nullable private static IClaudedroidPowerService sService;
        @Nullable private static ServiceConnection sConnection;

        static int state(Context context) {
            if (!Shizuku.pingBinder()) {
                try {
                    context.getPackageManager().getPackageInfo(SHIZUKU_PACKAGE, 0);
                    return SHIZUKU_STOPPED;
                } catch (PackageManager.NameNotFoundException e) {
                    return SHIZUKU_MISSING;
                }
            }
            try {
                if (Shizuku.isPreV11()) return SHIZUKU_STOPPED;
                return Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED ? SHIZUKU_READY : SHIZUKU_NO_PERMISSION;
            } catch (RuntimeException e) {
                return SHIZUKU_STOPPED; // it ended in between
            }
        }

        private static Shizuku.UserServiceArgs arguments(Context context) {
            return new Shizuku.UserServiceArgs(new ComponentName(context.getPackageName(), ClaudedroidPowerService.class.getName()))
                .daemon(false) // it ends with the app
                .processNameSuffix("power")
                .debuggable(BuildConfig.DEBUG)
                .version(BuildConfig.VERSION_CODE);
        }

        static String run(Context context, String command, int timeout) throws Exception {
            int state = state(context);
            if (state != SHIZUKU_READY)
                throw new IOException(state == SHIZUKU_NO_PERMISSION ? "Claudedroid is not authorized in the Shizuku app."
                    : "Shizuku is not running. The user has to start it from its app (after each restart of the phone).");
            return service(context).run(command, timeout);
        }

        /** The service in Shizuku's process, started if needed. Not on the main thread. */
        private static synchronized IClaudedroidPowerService service(Context context) throws Exception {
            IClaudedroidPowerService service = sService;
            if (service != null && service.asBinder().pingBinder()) return service;
            CountDownLatch connected = new CountDownLatch(1);
            IClaudedroidPowerService[] found = new IClaudedroidPowerService[1];
            ServiceConnection connection = new ServiceConnection() {
                @Override
                public void onServiceConnected(ComponentName name, IBinder binder) {
                    if (binder != null && binder.pingBinder()) found[0] = IClaudedroidPowerService.Stub.asInterface(binder);
                    connected.countDown();
                }

                @Override
                public void onServiceDisconnected(ComponentName name) {}
            };
            Shizuku.bindUserService(arguments(context), connection);
            boolean answered = connected.await(20, TimeUnit.SECONDS);
            if (!answered || found[0] == null) throw new IOException("Shizuku did not start Claudedroid's service.");
            sConnection = connection;
            sService = found[0];
            return found[0];
        }

        static void stop(Context context) {
            ServiceConnection connection = sConnection;
            sService = null;
            sConnection = null;
            if (connection == null) return;
            try {
                Shizuku.unbindUserService(arguments(context), connection, true);
            } catch (RuntimeException e) {
                Logger.logDebug(LOG_TAG, "unbind: " + e.getMessage()); // Shizuku already ended
            }
        }
    }
}
