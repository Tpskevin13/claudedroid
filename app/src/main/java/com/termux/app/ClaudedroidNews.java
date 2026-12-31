package com.termux.app;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.SharedPreferences;

import com.termux.BuildConfig;
import com.termux.R;

/**
 * Claudedroid: the first time a new version opens, what is new in it (claudedroid_news_text,
 * written for each version). Not after a fresh install: the tour explains everything then.
 */
final class ClaudedroidNews {

    private static final String PREFS = "claudedroid_news";
    /** The versionCode whose news were seen (0: none yet, a fresh install or older than v1.8). */
    private static final String KEY_SEEN = "seen_version";

    private ClaudedroidNews() {}

    private static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    static void markSeen(Context context) {
        prefs(context).edit().putInt(KEY_SEEN, BuildConfig.VERSION_CODE).apply();
    }

    static void showIfUpdated(Activity activity) {
        int seen = prefs(activity).getInt(KEY_SEEN, 0);
        if (seen >= BuildConfig.VERSION_CODE) return;
        markSeen(activity);
        if (seen == 0) return; // the tour was seen before this existed: nothing to tell yet
        // Written for each version in claudedroid_strings.xml, in the app's language: no network needed.
        new AlertDialog.Builder(activity)
            .setTitle(activity.getString(R.string.claudedroid_news_title, BuildConfig.VERSION_NAME))
            .setMessage(io.noties.markwon.Markwon.create(activity).toMarkdown(activity.getString(R.string.claudedroid_news_text).replace("\n- ", "\n\n- ")))
            .setPositiveButton(R.string.claudedroid_news_ok, null)
            .show();
    }
}
