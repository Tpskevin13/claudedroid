package com.termux.app;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.SharedPreferences;

import com.termux.R;

/**
 * Claudedroid: step-by-step help for when Play Protect warns about the app. Google checks apps as
 * they are installed, before this app can run, so this cannot catch the warning itself: it is a
 * help the user can open (from Settings), and it is shown once before the first in-app update.
 */
final class ClaudedroidPlayProtect {

    private static final String PREFS = "claudedroid_play_protect";
    private static final String KEY_SHOWN = "shown";

    private ClaudedroidPlayProtect() {}

    /** The steps on their own, from Settings. */
    static void help(Activity activity) {
        dialog(activity).setPositiveButton(R.string.claudedroid_close, null).show();
    }

    /** Before the first in-app update install, explains Play Protect once, then installs. */
    static void beforeInstall(Activity activity, Runnable install) {
        SharedPreferences prefs = activity.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        if (prefs.getBoolean(KEY_SHOWN, false)) {
            install.run();
            return;
        }
        prefs.edit().putBoolean(KEY_SHOWN, true).apply();
        dialog(activity)
            .setPositiveButton(R.string.claudedroid_play_protect_go, (d, w) -> install.run())
            .setNegativeButton(R.string.claudedroid_chat_cancel, null)
            .show();
    }

    private static AlertDialog.Builder dialog(Activity activity) {
        return new AlertDialog.Builder(activity)
            .setTitle(R.string.claudedroid_play_protect_title)
            .setMessage(R.string.claudedroid_play_protect_text);
    }
}
