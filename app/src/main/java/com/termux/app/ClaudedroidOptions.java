package com.termux.app;

import android.content.Context;
import android.content.SharedPreferences;

/** Chat options of Settings: text size, usage line, Enter to send, screen on and vibration. */
final class ClaudedroidOptions {

    private static final String PREFS = "claudedroid_options";
    private static final String KEY_TEXT_SIZE = "text_size";
    private static final String KEY_USAGE = "usage";
    private static final String KEY_ENTER_SENDS = "enter_sends";
    private static final String KEY_KEEP_SCREEN_ON = "keep_screen_on";
    private static final String KEY_VIBRATE = "vibrate";
    private static final String KEY_SPEAK = "speak";
    private static final String KEY_WRAP_LINES = "wrap_lines";
    private static final String KEY_ALLOW_ALL = "allow_all";
    private static final String KEY_GO_ON = "go_on";
    private static final String KEY_PLAN_BACK_ALERT = "plan_back_alert";
    private static final String KEY_PLAN_BACK_CONTINUE = "plan_back_continue";

    /** Message text in sp: small, normal, large. */
    static final int[] TEXT_SIZES = {14, 16, 18};

    /** What the line under the project name shows. */
    static final String USAGE_NONE = "none", USAGE_TOKENS = "tokens", USAGE_COST = "cost", USAGE_BOTH = "both";
    static final String[] USAGES = {USAGE_NONE, USAGE_TOKENS, USAGE_COST, USAGE_BOTH};

    private ClaudedroidOptions() {}

    private static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    static int getTextSize(Context context) {
        return prefs(context).getInt(KEY_TEXT_SIZE, 16);
    }

    static void setTextSize(Context context, int sp) {
        prefs(context).edit().putInt(KEY_TEXT_SIZE, sp).apply();
    }

    static String getUsage(Context context) {
        return prefs(context).getString(KEY_USAGE, USAGE_NONE);
    }

    static void setUsage(Context context, String usage) {
        prefs(context).edit().putString(KEY_USAGE, usage).apply();
    }

    static boolean isEnterSends(Context context) {
        return prefs(context).getBoolean(KEY_ENTER_SENDS, false);
    }

    static void setEnterSends(Context context, boolean on) {
        prefs(context).edit().putBoolean(KEY_ENTER_SENDS, on).apply();
    }

    static boolean isKeepScreenOn(Context context) {
        return prefs(context).getBoolean(KEY_KEEP_SCREEN_ON, false);
    }

    static void setKeepScreenOn(Context context, boolean on) {
        prefs(context).edit().putBoolean(KEY_KEEP_SCREEN_ON, on).apply();
    }

    /** Every "Allow or deny" is allowed without showing it. Off unless the user turns it on. */
    static boolean isAllowAll(Context context) {
        return prefs(context).getBoolean(KEY_ALLOW_ALL, false);
    }

    static void setAllowAll(Context context, boolean on) {
        prefs(context).edit().putBoolean(KEY_ALLOW_ALL, on).apply();
        if (on) ClaudedroidChat.allowPending(); // what was waiting already
    }

    /** When Android closes Claude in the middle of an answer, the answer goes on by itself. */
    static boolean isGoOn(Context context) {
        return prefs(context).getBoolean(KEY_GO_ON, true);
    }

    static void setGoOn(Context context, boolean on) {
        prefs(context).edit().putBoolean(KEY_GO_ON, on).apply();
    }

    /** Tell the user when a used-up plan limit comes back. */
    static boolean isPlanBackAlert(Context context) {
        return prefs(context).getBoolean(KEY_PLAN_BACK_ALERT, true);
    }

    static void setPlanBackAlert(Context context, boolean on) {
        prefs(context).edit().putBoolean(KEY_PLAN_BACK_ALERT, on).apply();
        ClaudedroidPlan.scheduleBack(context);
    }

    /** Go on with the stopped answer by itself once the plan is back (off by default). */
    static boolean isPlanBackContinue(Context context) {
        return prefs(context).getBoolean(KEY_PLAN_BACK_CONTINUE, false);
    }

    static void setPlanBackContinue(Context context, boolean on) {
        prefs(context).edit().putBoolean(KEY_PLAN_BACK_CONTINUE, on).apply();
        ClaudedroidPlan.scheduleBack(context);
    }

    static boolean isVibrate(Context context) {
        return prefs(context).getBoolean(KEY_VIBRATE, false);
    }

    static void setVibrate(Context context, boolean on) {
        prefs(context).edit().putBoolean(KEY_VIBRATE, on).apply();
    }

    /** Every answer is read aloud when it ends (while the chat is on screen). */
    static boolean isSpeak(Context context) {
        return prefs(context).getBoolean(KEY_SPEAK, false);
    }

    static void setSpeak(Context context, boolean on) {
        prefs(context).edit().putBoolean(KEY_SPEAK, on).apply();
        if (!on) ClaudedroidSpeech.stop();
    }

    /** The file editor: a long line goes on below, or sideways. */
    static boolean isWrapLines(Context context) {
        return prefs(context).getBoolean(KEY_WRAP_LINES, true);
    }

    static void setWrapLines(Context context, boolean on) {
        prefs(context).edit().putBoolean(KEY_WRAP_LINES, on).apply();
    }

    /** Changes that need the chat screen built again (text size, the keyboard's Enter key). */
    static String layoutStamp(Context context) {
        return getTextSize(context) + "/" + isEnterSends(context);
    }
}
