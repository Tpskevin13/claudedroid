package com.termux.app;

import android.content.Context;
import android.widget.EditText;

import org.json.JSONArray;
import org.json.JSONException;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Claudedroid: the messages the user saved to send again. They can have blanks, filled in each time:
 * "Review {file} and look for {problem}".
 */
final class ClaudedroidSnippets {

    private static final String KEY = "phrases";
    /** Words in braces. Not what is code: ${name}, {{name}}, {"a": 1}. */
    private static final Pattern BLANK = Pattern.compile("(?<![$\\{])\\{([\\p{L}\\p{N}][\\p{L}\\p{N} _-]{0,39})\\}(?!\\})");

    private ClaudedroidSnippets() {}

    /** Texts the user saved to send again ("Review this file", "Explain the error"...). */
    static List<String> list(Context context) {
        List<String> phrases = new ArrayList<>();
        try {
            JSONArray array = new JSONArray(context.getSharedPreferences(ClaudedroidChat.PREFS, Context.MODE_PRIVATE).getString(KEY, "[]"));
            for (int i = 0; i < array.length(); i++) phrases.add(array.optString(i));
        } catch (JSONException ignored) {}
        return phrases;
    }

    static void add(Context context, String phrase) {
        List<String> phrases = list(context);
        if (phrase.trim().isEmpty() || phrases.contains(phrase)) return;
        phrases.add(0, phrase);
        save(context, phrases);
    }

    static void remove(Context context, String phrase) {
        List<String> phrases = list(context);
        phrases.remove(phrase);
        save(context, phrases);
    }

    private static void save(Context context, List<String> phrases) {
        context.getSharedPreferences(ClaudedroidChat.PREFS, Context.MODE_PRIVATE).edit().putString(KEY, new JSONArray(phrases).toString()).apply();
        ClaudedroidWidget.changed(context); // its suggestions
    }

    // ---------------------------------------------------------------- blanks

    /** The names of a message's blanks, in order, each one once. */
    static List<String> blanks(String phrase) {
        List<String> names = new ArrayList<>();
        Matcher blank = BLANK.matcher(phrase);
        while (blank.find()) if (!names.contains(blank.group(1))) names.add(blank.group(1));
        return names;
    }

    /** The message with its blanks filled in. The ones left empty stay as they are, to be seen. */
    static String fill(String phrase, Map<String, String> values) {
        Matcher blank = BLANK.matcher(phrase);
        StringBuffer filled = new StringBuffer();
        while (blank.find()) {
            String value = values.get(blank.group(1));
            blank.appendReplacement(filled, Matcher.quoteReplacement(value == null || value.isEmpty() ? blank.group() : value));
        }
        return blank.appendTail(filled).toString();
    }

    /** Puts a message in a box with its first blank selected, to type over it (without blanks, the cursor at the end). */
    static void putIn(EditText input, String phrase) {
        input.setText(phrase);
        Matcher blank = BLANK.matcher(phrase);
        if (blank.find()) input.setSelection(blank.start(), blank.end());
        else input.setSelection(input.length());
    }
}
