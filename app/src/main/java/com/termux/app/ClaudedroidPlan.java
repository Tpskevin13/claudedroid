package com.termux.app;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Build;

import androidx.annotation.Nullable;

import com.termux.R;

import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Date;
import java.util.List;

/**
 * Claudedroid: how much of the plan's limits (5 hours and a week) is used. Claude Code tells it with
 * each answer, so nothing has to be asked. It is the account's, the same for every chat, and it is
 * kept for the next time the app opens. With an API key there are no limits, and nothing shows.
 */
final class ClaudedroidPlan {

    static final String HOURS = "five_hour", WEEK = "seven_day";
    private static final String PREFS = "claudedroid_plan";
    /** From here on the chip is red, and the user is told (once each, until the limit starts over). */
    private static final int NEAR = 80, ALMOST = 95;
    /** The reset time of the same window can change a little from one answer to the next. */
    private static final long SAME_WINDOW_MS = 10 * 60_000;

    private ClaudedroidPlan() {}

    private static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    /** What is used of a limit, 0-100, or -1 when it is not known (or it started over since then). */
    static int used(Context context, String window) {
        long resets = prefs(context).getLong(window + "_resets", 0);
        return resets > System.currentTimeMillis() ? prefs(context).getInt(window, -1) : -1;
    }

    /** Another account, or none. */
    static void forget(Context context) {
        prefs(context).edit().clear().apply();
    }

    /**
     * Claude Code's "rate_limit_info".
     *
     * @return what to tell the user now: the limits that have just gone over 80% or 95%.
     */
    static List<String> read(Context context, @Nullable JSONObject info) {
        List<String> warnings = new ArrayList<>();
        if (info == null) return warnings;
        JSONObject windows = info.optJSONObject("unifiedWindows");
        String type = info.optString("rateLimitType");
        for (String window : new String[]{HOURS, WEEK}) {
            JSONObject one = windows != null ? windows.optJSONObject(window) : type.startsWith(window) ? info : null; // older versions only say one
            if (one == null) continue;
            double used = one.optDouble("utilization", -1);
            boolean rejected = "rejected".equals(one.optString("status")) || "rejected".equals(info.optString("status")) && type.startsWith(window); // or seven_day_opus
            long resets = one.optLong("resetsAt") * 1000;
            if (resets <= 0 || used < 0 && !rejected) continue;
            if (windows != null || used <= 1) used *= 100; // a fraction, except in some older versions
            int percent = rejected || used >= 100 ? 100 : (int) Math.min(99, Math.round(used)); // 100 is "reached"
            if (save(context, window, percent, resets)) warnings.add(text(context, window));
        }
        scheduleBack(context);
        return warnings;
    }

    /** The "rate_limits" of Claude Code's "get_usage", asked when the user opens the details: more recent than the last answer. */
    static void readUsage(Context context, @Nullable JSONObject limits) {
        for (String window : new String[]{HOURS, WEEK}) {
            JSONObject one = limits == null ? null : limits.optJSONObject(window);
            long resets = one == null || one.isNull("utilization") ? 0 : resetsAt(one);
            if (resets > 0) save(context, window, (int) Math.max(0, Math.min(100, Math.round(one.optDouble("utilization")))), resets);
        }
        scheduleBack(context);
    }

    /** When a limit of "get_usage" renews ("2027-01-02T14:00:00.5+00:00"), or 0. */
    static long resetsAt(JSONObject window) {
        String resets = window.optString("resets_at");
        if (resets.length() < 19) return 0;
        java.text.SimpleDateFormat iso = new java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", java.util.Locale.ROOT);
        iso.setTimeZone(java.util.TimeZone.getTimeZone("UTC"));
        Date date = iso.parse(resets.substring(0, 19), new java.text.ParsePosition(0));
        return date == null ? 0 : date.getTime();
    }

    /** Whether it has just gone over one of the two marks. */
    private static boolean save(Context context, String window, int percent, long resets) {
        SharedPreferences prefs = prefs(context);
        boolean same = Math.abs(prefs.getLong(window + "_resets", 0) - resets) < SAME_WINDOW_MS;
        int told = same ? prefs.getInt(window + "_told", 0) : 0;
        int mark = percent >= ALMOST ? ALMOST : percent >= NEAR ? NEAR : 0;
        prefs.edit().putInt(window, percent).putLong(window + "_resets", resets).putInt(window + "_told", Math.max(told, mark)).apply();
        return mark > told;
    }

    /** The limit that is nearest to its end, when there is one near it, or null. */
    @Nullable
    static String near(Context context) {
        String nearest = used(context, WEEK) > used(context, HOURS) ? WEEK : HOURS;
        return used(context, nearest) >= NEAR ? text(context, nearest) : null;
    }

    /** "55% of your plan left": of the limit that has less left. With none left, when it is back. Null when nothing is known. */
    @Nullable
    static String summary(Context context) {
        String window = used(context, WEEK) > used(context, HOURS) ? WEEK : HOURS;
        int used = used(context, window);
        if (used < 0) return null;
        return used >= 100 ? ClaudedroidLocale.getString(context, R.string.claudedroid_plan_used_up, resetTime(context, prefs(context).getLong(window + "_resets", 0)))
            : ClaudedroidLocale.getString(context, R.string.claudedroid_plan_left, 100 - used);
    }

    /** "5-hour limit: 15% left · Renews: 14:30". */
    private static String text(Context context, String window) {
        String name = ClaudedroidLocale.getString(context, WEEK.equals(window) ? R.string.claudedroid_limit_week : R.string.claudedroid_limit_5h);
        int used = used(context, window);
        return (used >= 100 ? ClaudedroidLocale.getString(context, R.string.claudedroid_limit_reached, name)
            : ClaudedroidLocale.getString(context, R.string.claudedroid_limit_near, name, 100 - used))
            + " · " + ClaudedroidLocale.getString(context, R.string.claudedroid_limit_resets, resetTime(context, prefs(context).getLong(window + "_resets", 0)));
    }

    // ------------------------------------------------ the plan comes back

    static final String ACTION_BACK = "com.claudedroid.PLAN_BACK";
    private static final int BACK_REQUEST = 19;

    /** When the plan is used up, the moment it comes back (the later of the two limits that are full), or 0. */
    static long blockedUntil(Context context) {
        long when = 0;
        SharedPreferences prefs = prefs(context);
        for (String window : new String[]{HOURS, WEEK}) {
            long resets = prefs.getLong(window + "_resets", 0);
            if (prefs.getInt(window, -1) >= 100 && resets > System.currentTimeMillis()) when = Math.max(when, resets);
        }
        return when;
    }

    /** Wakes the app when a used-up limit comes back, to tell the user (and go on, if that is on). */
    static void scheduleBack(Context context) {
        AlarmManager alarms = (AlarmManager) context.getSystemService(Context.ALARM_SERVICE);
        if (alarms == null) return;
        PendingIntent alarm = backIntent(context);
        long when = blockedUntil(context);
        boolean wanted = ClaudedroidOptions.isPlanBackAlert(context) || ClaudedroidOptions.isPlanBackContinue(context);
        if (when <= 0 || !wanted) {
            alarms.cancel(alarm);
            return;
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) alarms.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, when, alarm);
        else alarms.setExact(AlarmManager.RTC_WAKEUP, when, alarm);
    }

    private static PendingIntent backIntent(Context context) {
        Intent intent = new Intent(context, ClaudedroidScheduleReceiver.class).setAction(ACTION_BACK);
        int flags = PendingIntent.FLAG_UPDATE_CURRENT | (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M ? PendingIntent.FLAG_IMMUTABLE : 0);
        return PendingIntent.getBroadcast(context, BACK_REQUEST, intent, flags);
    }

    /** The alarm fired: a used-up limit renewed. Tells the user; the chat goes on by itself on the next open if that is on. */
    static void back(Context context) {
        boolean wasUsedUp = false;
        SharedPreferences prefs = prefs(context);
        for (String window : new String[]{HOURS, WEEK})
            if (prefs.getInt(window, -1) >= 100 && prefs.getLong(window + "_resets", 0) <= System.currentTimeMillis() + SAME_WINDOW_MS) wasUsedUp = true;
        if (!wasUsedUp) return;
        if (ClaudedroidOptions.isPlanBackAlert(context)) ClaudedroidNotifications.notifyPlanBack(context);
    }

    /** A reset time: the hour today, "Saturday 11:00" this week, or the date and hour. */
    static String resetTime(Context context, long millis) {
        boolean today = android.text.format.DateUtils.isToday(millis), thisWeek = millis - System.currentTimeMillis() < 6 * android.text.format.DateUtils.DAY_IN_MILLIS;
        return ClaudedroidLocale.dateTime(context, today ? "" : thisWeek ? "EEEE" : "dMMM", millis);
    }
}
