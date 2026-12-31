package com.termux.app;

import android.content.Context;
import android.content.res.Configuration;

import androidx.annotation.Nullable;

import com.termux.R;

import java.util.Locale;

/**
 * Claudedroid: the app language, chosen in the setup and in Settings. Without a choice the app
 * follows the phone's language. To add one: values-xx/claudedroid_strings.xml, {@link #ALL},
 * {@link #nameOf}, {@link #voice}, resourceConfigurations in build.gradle and claudedroid_web.html.
 *
 * Every Claudedroid screen wraps its context with {@link #wrap} (attachBaseContext), and the
 * notifications and chat messages take their texts from {@link #wrap} too.
 */
final class ClaudedroidLocale {

    /** The languages of the app, with the names their folders have in res (values-xx). */
    static final String[] ALL = {"en", "es", "pt", "zh"};

    private static final String PREFS = "claudedroid";
    private static final String KEY_LANGUAGE = "language";

    private ClaudedroidLocale() {}

    /** One of {@link #ALL}, or null (the phone's language). */
    @Nullable
    static String getChosen(Context context) {
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_LANGUAGE, null);
    }

    static void set(Context context, String language) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY_LANGUAGE, language).apply();
    }

    /** The language of the texts on the screen. They say it themselves: without a choice, Android picks them. */
    static String current(Context context) {
        return getString(context, R.string.claudedroid_language_code);
    }

    /** Its name in the language itself, so that anyone finds theirs whatever the app is in. */
    static String nameOf(String language) {
        switch (language) {
            case "es": return "Español";
            case "pt": return "Português";
            case "zh": return "简体中文";
            default: return "English";
        }
    }

    /** The app's language for the phone's voice and dictation, with the phone's country if it speaks the same (es-AR, en-GB...). */
    static Locale voice(Context context) {
        String language = current(context);
        Locale phone = Locale.getDefault();
        if (language.equals(phone.getLanguage())) return phone;
        switch (language) {
            case "es": return new Locale("es", "ES");
            case "pt": return new Locale("pt", "BR");
            case "zh": return Locale.SIMPLIFIED_CHINESE;
            default: return Locale.US;
        }
    }

    /** A context whose texts are in the chosen language. */
    static Context wrap(Context base) {
        String language = getChosen(base);
        if (language == null) return base;
        // Only the language: with the rest in it, the screen's size would not change when the phone is turned.
        Configuration configuration = new Configuration();
        configuration.fontScale = 0; // before Android 8 it starts as 1, and would win over the phone's
        configuration.setLocale(new Locale(language));
        return base.createConfigurationContext(configuration);
    }

    /** A date in the app's language, with the parts of a skeleton ("EEEEMMMMd") in the order of that language. */
    static String date(Context context, String skeleton, long time) {
        Locale locale = locale(context);
        return new java.text.SimpleDateFormat(android.text.format.DateFormat.getBestDateTimePattern(locale, skeleton), locale).format(new java.util.Date(time));
    }

    /** The same with the hour ("Saturday 11:00"), or only the hour with an empty skeleton. */
    static String dateTime(Context context, String skeleton, long time) {
        String hour = java.text.DateFormat.getTimeInstance(java.text.DateFormat.SHORT, locale(context)).format(new java.util.Date(time));
        return skeleton.isEmpty() ? hour : date(context, skeleton, time) + " " + hour;
    }

    /** The app's language; with the country's customs when the phone speaks the same. */
    private static Locale locale(Context context) {
        Locale locale = wrap(context).getResources().getConfiguration().locale, phone = Locale.getDefault();
        return locale.getLanguage().equals(phone.getLanguage()) ? phone : locale;
    }

    static String getString(Context context, int resId, Object... args) {
        return wrap(context).getString(resId, args);
    }
}
