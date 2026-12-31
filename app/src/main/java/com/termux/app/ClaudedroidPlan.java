package com.termux.app;

import android.content.Context;
import android.content.SharedPreferences;

import androidx.annotation.Nullable;

import com.termux.R;

import org.json.JSONObject;

import java.text.DateFormat;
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
        return warnings;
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

    /** "5 h 17% · week 28%", or null when nothing is known. */
    @Nullable
    static String summary(Context context) {
        int hours = used(context, HOURS), week = used(context, WEEK);
        StringBuilder text = new StringBuilder();
        if (hours >= 0) text.append(ClaudedroidLocale.getString(context, R.string.claudedroid_plan_hours, hours));
        if (week >= 0) text.append(text.length() > 0 ? " · " : "").append(ClaudedroidLocale.getString(context, R.string.claudedroid_plan_week, week));
        return text.length() > 0 ? text.toString() : null;
    }

    /** "5-hour limit: 85% used · resets 14:30". */
    private static String text(Context context, String window) {
        String name = ClaudedroidLocale.getString(context, WEEK.equals(window) ? R.string.claudedroid_limit_week : R.string.claudedroid_limit_5h);
        int used = used(context, window);
        return (used >= 100 ? ClaudedroidLocale.getString(context, R.string.claudedroid_limit_reached, name)
            : ClaudedroidLocale.getString(context, R.string.claudedroid_limit_near, name, used))
            + " · " + ClaudedroidLocale.getString(context, R.string.claudedroid_limit_resets, resetTime(prefs(context).getLong(window + "_resets", 0)));
    }

    /** A reset time: the hour today, or the day and hour. */
    static String resetTime(long millis) {
        boolean today = android.text.format.DateUtils.isToday(millis);
        return today ? DateFormat.getTimeInstance(DateFormat.SHORT).format(new Date(millis))
            : DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(new Date(millis));
    }
}
