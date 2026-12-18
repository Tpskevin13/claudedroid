package com.termux.app;

import android.content.Context;
import android.content.res.Configuration;

import androidx.annotation.Nullable;

import com.termux.R;

import java.util.Locale;

/**
 * Claudedroid: the app language (English or Spanish), chosen in the setup and in Settings.
 * Without a choice the app follows the phone's language.
 *
 * Every Claudedroid screen wraps its context with {@link #wrap} (attachBaseContext), and the
 * notifications and chat messages take their texts from {@link #wrap} too.
 */
final class ClaudedroidLocale {

    static final String ENGLISH = "en", SPANISH = "es";

    private static final String PREFS = "claudedroid";
    private static final String KEY_LANGUAGE = "language";

    private ClaudedroidLocale() {}

    /** "en", "es" or null (phone language). */
    @Nullable
    static String getChosen(Context context) {
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_LANGUAGE, null);
    }

    static void set(Context context, String language) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY_LANGUAGE, language).apply();
    }

    /** The language in use: the chosen one, or the phone's if it is Spanish, otherwise English. */
    static String current(Context context) {
        String chosen = getChosen(context);
        if (chosen != null) return chosen;
        return SPANISH.equals(Locale.getDefault().getLanguage()) ? SPANISH : ENGLISH;
    }

    static int nameOf(String language) {
        return SPANISH.equals(language) ? R.string.claudedroid_language_spanish : R.string.claudedroid_language_english;
    }

    /** A context whose texts are in the chosen language. */
    static Context wrap(Context base) {
        String language = getChosen(base);
        if (language == null) return base;
        Configuration configuration = new Configuration(base.getResources().getConfiguration());
        configuration.setLocale(new Locale(language));
        return base.createConfigurationContext(configuration);
    }

    static String getString(Context context, int resId, Object... args) {
        return wrap(context).getString(resId, args);
    }
}
