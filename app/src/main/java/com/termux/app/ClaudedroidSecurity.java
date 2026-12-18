package com.termux.app;

import android.app.Activity;
import android.app.KeyguardManager;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Build;
import android.os.SystemClock;
import android.view.WindowManager;

/**
 * Settings > Security: locks Claudedroid with the phone's own lock (fingerprint, face, PIN,
 * pattern or password), so nobody who picks up the phone can ask Claude to do things, plus
 * privacy options for the screen and the notifications.
 *
 * Every screen that shows the chat or a shell calls {@link #onResume} and {@link #onPause}: when
 * the app was left for longer than the chosen time, {@link ClaudedroidLockActivity} covers it
 * until the phone's lock is passed.
 */
final class ClaudedroidSecurity {

    private static final String PREFS = "claudedroid_security";
    private static final String KEY_LOCK = "lock";
    private static final String KEY_TIMEOUT = "lock_timeout_ms";
    private static final String KEY_HIDE = "hide_screen";
    private static final String KEY_NOTIFICATION_BUTTONS = "notification_buttons";
    private static final String KEY_PRIVATE_NOTIFICATIONS = "private_notifications";

    /** Lock again after: right away, 1, 5 or 15 minutes away from the app. */
    static final long[] TIMEOUTS = {0, 60_000, 5 * 60_000, 15 * 60_000};

    /** Going from one Claudedroid screen to another takes a moment: not "leaving the app". */
    private static final long SWITCH_MS = 1_500;

    /** Unlocked in this run of the app. */
    private static boolean sUnlocked;
    /** When the last protected screen was left (elapsedRealtime), 0 while one is shown. */
    private static long sLeftAt;

    private ClaudedroidSecurity() {}

    private static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    // ---------------------------------------------------------------- options

    static boolean isLockOn(Context context) {
        return prefs(context).getBoolean(KEY_LOCK, false);
    }

    /**
     * Turning the lock on also turns on the safer notification options: Allow from a notification
     * works on a locked phone, so anyone could approve a command there. The user can change them.
     */
    static void setLockOn(Context context, boolean on) {
        SharedPreferences.Editor editor = prefs(context).edit().putBoolean(KEY_LOCK, on);
        if (on) editor.putBoolean(KEY_NOTIFICATION_BUTTONS, false).putBoolean(KEY_PRIVATE_NOTIFICATIONS, true);
        editor.apply();
        if (on) unlocked(); // the one turning it on is the owner
    }

    static long getTimeout(Context context) {
        return prefs(context).getLong(KEY_TIMEOUT, 0);
    }

    static void setTimeout(Context context, long ms) {
        prefs(context).edit().putLong(KEY_TIMEOUT, ms).apply();
    }

    /** Blank preview in recent apps and no screenshots. */
    static boolean isScreenHidden(Context context) {
        return prefs(context).getBoolean(KEY_HIDE, false);
    }

    static void setScreenHidden(Context context, boolean hidden) {
        prefs(context).edit().putBoolean(KEY_HIDE, hidden).apply();
    }

    /** Allow / Deny buttons in the permission notification. */
    static boolean hasNotificationButtons(Context context) {
        return prefs(context).getBoolean(KEY_NOTIFICATION_BUTTONS, true);
    }

    static void setNotificationButtons(Context context, boolean on) {
        prefs(context).edit().putBoolean(KEY_NOTIFICATION_BUTTONS, on).apply();
    }

    /** On the lock screen, notifications do not show what Claude wrote. */
    static boolean arePrivateNotifications(Context context) {
        return prefs(context).getBoolean(KEY_PRIVATE_NOTIFICATIONS, false);
    }

    static void setPrivateNotifications(Context context, boolean on) {
        prefs(context).edit().putBoolean(KEY_PRIVATE_NOTIFICATIONS, on).apply();
    }

    /** The phone has a fingerprint, face, PIN, pattern or password: the lock can use it. */
    static boolean isPhoneLocked(Context context) {
        KeyguardManager keyguard = (KeyguardManager) context.getSystemService(Context.KEYGUARD_SERVICE);
        if (keyguard == null) return false;
        return Build.VERSION.SDK_INT >= Build.VERSION_CODES.M ? keyguard.isDeviceSecure() : keyguard.isKeyguardSecure();
    }

    // ---------------------------------------------------------------- protected screens

    static void onResume(Activity activity) {
        if (isScreenHidden(activity)) activity.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        else activity.getWindow().clearFlags(WindowManager.LayoutParams.FLAG_SECURE);

        // Without a lock on the phone (removed later) there is nothing to ask for.
        if (!isLockOn(activity) || !isPhoneLocked(activity)) {
            sLeftAt = 0;
            return;
        }
        long away = sLeftAt == 0 ? 0 : SystemClock.elapsedRealtime() - sLeftAt;
        if (sUnlocked && away <= Math.max(getTimeout(activity), SWITCH_MS)) {
            sLeftAt = 0;
            return;
        }
        sUnlocked = false;
        activity.startActivity(new Intent(activity, ClaudedroidLockActivity.class)
            .addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT));
        activity.overridePendingTransition(0, 0);
    }

    static void onPause(Activity activity) {
        if (!activity.isChangingConfigurations()) sLeftAt = SystemClock.elapsedRealtime();
    }

    /** The phone's lock was passed. */
    static void unlocked() {
        sUnlocked = true;
        sLeftAt = 0;
    }
}
