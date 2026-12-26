package com.termux.app;

import android.app.ActivityManager;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.BatteryManager;
import android.os.Build;
import android.os.PowerManager;
import android.provider.AlarmClock;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.IOException;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

/**
 * Claudedroid: what Claude does with the phone without touching its screen ({@link ClaudedroidPhone}
 * has the server and what does): the battery, the clipboard, sharing a file and setting an alarm.
 * No accessibility service is needed, and all of them ask first.
 */
final class ClaudedroidDevice {

    private static final List<String> TOOLS = Arrays.asList("battery", "copy", "share_file", "set_alarm");
    /** More than this does not fit in Android's clipboard. */
    private static final int MAX_COPY = 100_000;

    private ClaudedroidDevice() {}

    static boolean has(String name) {
        return TOOLS.contains(name);
    }

    /** It opens something on the phone's screen: another app must not be there for another chat. */
    static boolean usesScreen(String name) {
        return "share_file".equals(name) || "set_alarm".equals(name);
    }

    static void addTools(JSONArray tools) throws JSONException {
        JSONObject text = new JSONObject().put("type", "string");
        tools.put(ClaudedroidPhone.tool("battery", "The phone's battery: charge, whether it is charging, temperature and battery saver.", new JSONObject(), true));
        tools.put(ClaudedroidPhone.tool("copy", "Copies a text to the phone's clipboard, for the user to paste it. It replaces what was there.",
            new JSONObject().put("text", text), false, "text"));
        tools.put(ClaudedroidPhone.tool("share_file", "Opens Android's share menu with a file of the phone, for the user to choose where to send it.",
            new JSONObject().put("path", text), false, "path"));
        tools.put(ClaudedroidPhone.tool("set_alarm", "Sets an alarm in the phone's clock app, the next time it is that hour (24-hour clock).",
            new JSONObject().put("hour", new JSONObject().put("type", "integer").put("minimum", 0).put("maximum", 23))
                .put("minute", new JSONObject().put("type", "integer").put("minimum", 0).put("maximum", 59))
                .put("label", text), false, "hour", "minute"));
    }

    static JSONObject run(Context context, String name, JSONObject arguments) throws JSONException {
        switch (name) {
            case "battery": return ClaudedroidPhone.ok(battery(context));
            case "copy": return copy(context, arguments.optString("text"));
            case "share_file": return share(context, arguments.optString("path"));
            case "set_alarm": return alarm(context, arguments);
            default: return ClaudedroidPhone.error("Unknown tool " + name + ".");
        }
    }

    private static String battery(Context context) {
        Intent now = context.registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
        if (now == null) return "Android does not say.";
        int level = now.getIntExtra(BatteryManager.EXTRA_LEVEL, -1), scale = now.getIntExtra(BatteryManager.EXTRA_SCALE, 100);
        int status = now.getIntExtra(BatteryManager.EXTRA_STATUS, 0), plugged = now.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0);
        StringBuilder text = new StringBuilder("Charge: ").append(level < 0 || scale <= 0 ? "unknown" : Math.round(100f * level / scale) + "%");
        text.append(status == BatteryManager.BATTERY_STATUS_FULL ? ", full" : status == BatteryManager.BATTERY_STATUS_CHARGING ? ", charging" : ", not charging");
        text.append(plugged == BatteryManager.BATTERY_PLUGGED_USB ? " (USB)" : plugged == BatteryManager.BATTERY_PLUGGED_AC ? " (charger)"
            : plugged == BatteryManager.BATTERY_PLUGGED_WIRELESS ? " (wireless)" : plugged == 0 ? " (unplugged)" : " (plugged in)");
        BatteryManager manager = (BatteryManager) context.getSystemService(Context.BATTERY_SERVICE);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P && status == BatteryManager.BATTERY_STATUS_CHARGING && manager != null) {
            long left = manager.computeChargeTimeRemaining();
            if (left > 0) text.append("\nFull in about ").append(Math.max(1, left / 60_000)).append(" min");
        }
        int temperature = now.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0);
        if (temperature != 0) text.append(String.format(Locale.US, "\nTemperature: %.1f °C", temperature / 10f));
        if (now.getIntExtra(BatteryManager.EXTRA_HEALTH, 0) == BatteryManager.BATTERY_HEALTH_OVERHEAT) text.append(" (too hot)");
        PowerManager power = (PowerManager) context.getSystemService(Context.POWER_SERVICE);
        if (power != null) text.append("\nBattery saver: ").append(power.isPowerSaveMode() ? "on" : "off");
        return text.toString();
    }

    private static JSONObject copy(Context context, String text) throws JSONException {
        if (text.isEmpty()) return ClaudedroidPhone.error("text is empty.");
        if (text.length() > MAX_COPY) return ClaudedroidPhone.error("Too long for the clipboard (" + MAX_COPY + " characters at most). Write a file and use share_file.");
        ClipboardManager clipboard = (ClipboardManager) context.getSystemService(Context.CLIPBOARD_SERVICE);
        if (clipboard == null) return ClaudedroidPhone.error("This phone has no clipboard.");
        clipboard.setPrimaryClip(ClipData.newPlainText("Claude", text));
        return ClaudedroidPhone.ok("Copied (" + text.length() + " characters).");
    }

    private static JSONObject share(Context context, String path) throws JSONException {
        if (path.trim().isEmpty()) return ClaudedroidPhone.error("path is needed.");
        File file = ClaudedroidPc.toPhone(path);
        if (!file.isFile()) return ClaudedroidPhone.error("There is no file " + path + " (only files are shared: compress a folder first).");
        // Accounts, keys and tokens live in hidden files: a link to one counts too.
        if (isHidden(file)) return ClaudedroidPhone.error("Hidden files are not shared: they can have passwords or keys.");
        Intent send;
        try {
            send = ClaudedroidFiles.sendIntent(context, file, Intent.ACTION_SEND);
        } catch (IllegalArgumentException e) {
            return ClaudedroidPhone.error("Android does not let the app share that file. Copy it to the home folder first.");
        }
        return open(context, Intent.createChooser(send, file.getName()), "The share menu is open with " + file.getName() + ": the user chooses where it goes.");
    }

    static boolean isHidden(File file) {
        try {
            for (File at = file.getCanonicalFile(); at != null; at = at.getParentFile()) if (at.getName().startsWith(".")) return true;
            return false;
        } catch (IOException e) {
            return true;
        }
    }

    private static JSONObject alarm(Context context, JSONObject arguments) throws JSONException {
        int hour = arguments.optInt("hour", -1), minute = arguments.optInt("minute", -1);
        if (hour < 0 || hour > 23 || minute < 0 || minute > 59) return ClaudedroidPhone.error("hour (0-23) and minute (0-59) are needed.");
        Intent alarm = new Intent(AlarmClock.ACTION_SET_ALARM).putExtra(AlarmClock.EXTRA_HOUR, hour).putExtra(AlarmClock.EXTRA_MINUTES, minute)
            .putExtra(AlarmClock.EXTRA_SKIP_UI, true); // the user approved it already
        String label = arguments.optString("label").trim();
        if (!label.isEmpty()) alarm.putExtra(AlarmClock.EXTRA_MESSAGE, label);
        if (alarm.resolveActivity(context.getPackageManager()) == null) return ClaudedroidPhone.error("This phone has no clock app that sets alarms for others.");
        return open(context, alarm, String.format(Locale.US, "Asked the clock app for an alarm at %02d:%02d. It does not answer: tell the user to check it there.", hour, minute));
    }

    /** Android ignores, without an error, what an app opens from the background: only from the screen, or with the accessibility service. */
    private static JSONObject open(Context context, Intent intent, String done) throws JSONException {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && ClaudedroidPhoneService.get() == null && !isInFront())
            return ClaudedroidPhone.error("Android only allows it with Claudedroid on screen. Ask the user to open Claudedroid, and try again.");
        try {
            context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        } catch (RuntimeException e) { // no such app, or it does not let others in
            return ClaudedroidPhone.error("Android did not open it: " + e.getMessage());
        }
        return ClaudedroidPhone.ok(done);
    }

    private static boolean isInFront() {
        ActivityManager.RunningAppProcessInfo state = new ActivityManager.RunningAppProcessInfo();
        ActivityManager.getMyMemoryState(state);
        return state.importance == ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND;
    }
}
