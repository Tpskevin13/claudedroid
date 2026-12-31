package com.termux.app;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;

import com.termux.R;

/**
 * Claudedroid: once, after a few days and a few opens, invites the user to leave a review on the
 * web page (in the app's language). Not on the first day, and never a second time: one gentle ask.
 */
final class ClaudedroidReview {

    private static final String PREFS = "claudedroid_review";
    private static final String KEY_FIRST = "first", KEY_OPENS = "opens", KEY_INVITED = "invited";
    private static final long AFTER_MS = 3L * 24 * 60 * 60 * 1000; // a few days of having it
    private static final int AFTER_OPENS = 5;
    private static final String BASE = "https://tpskevin13.github.io/claudedroid/";

    private ClaudedroidReview() {}

    private static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    /** Counts this open; once enough days and opens have passed, asks a single time. */
    static void maybeInvite(Activity activity) {
        SharedPreferences prefs = prefs(activity);
        if (prefs.getBoolean(KEY_INVITED, false)) return;
        long now = System.currentTimeMillis();
        long first = prefs.getLong(KEY_FIRST, 0);
        if (first == 0) {
            prefs.edit().putLong(KEY_FIRST, now).putInt(KEY_OPENS, 1).apply();
            return;
        }
        int opens = prefs.getInt(KEY_OPENS, 0) + 1;
        prefs.edit().putInt(KEY_OPENS, opens).apply();
        if (opens < AFTER_OPENS || now - first < AFTER_MS) return;
        prefs.edit().putBoolean(KEY_INVITED, true).apply(); // once, whatever they choose
        new AlertDialog.Builder(activity)
            .setTitle(R.string.claudedroid_review_title)
            .setMessage(R.string.claudedroid_review_text)
            .setPositiveButton(R.string.claudedroid_review_go, (d, w) -> open(activity))
            .setNegativeButton(R.string.claudedroid_review_later, null)
            .show();
    }

    /** The reviews page in the app's language (English has no subfolder). */
    private static void open(Context context) {
        String language = ClaudedroidLocale.current(context);
        String url = BASE + ("en".equals(language) ? "" : language + "/") + "reviews.html";
        try {
            context.startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        } catch (Exception ignored) {
            // No browser: nothing to do.
        }
    }
}
