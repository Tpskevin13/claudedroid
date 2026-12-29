package com.termux.app;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.SharedPreferences;
import android.speech.tts.TextToSpeech;
import android.speech.tts.Voice;
import android.widget.Toast;

import androidx.annotation.Nullable;

import com.termux.R;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * Claudedroid: the voices the phone has for the narration of the videos, and the one the user chose
 * by hearing them. Some work without Internet; the most natural ones are made by the maker of the
 * voice (Google's, on most phones), which gets the text.
 */
final class ClaudedroidVoices {

    private static final String KEY_VOICE = "narration_voice";

    private ClaudedroidVoices() {}

    private static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences("claudedroid_video", Context.MODE_PRIVATE);
    }

    /** The phone's text-to-speech, ready to use, or null. It waits: not for the screen's thread. */
    @Nullable
    static TextToSpeech open(Context context) throws InterruptedException {
        CountDownLatch ready = new CountDownLatch(1);
        boolean[] works = new boolean[1];
        TextToSpeech speech = new TextToSpeech(context.getApplicationContext(), status -> {
            works[0] = status == TextToSpeech.SUCCESS;
            ready.countDown();
        });
        if (ready.await(15, TimeUnit.SECONDS) && works[0]) return speech;
        speech.shutdown();
        return null;
    }

    /** The ones that speak that language and can be used now, the best first. */
    static List<Voice> of(TextToSpeech speech, Locale locale) {
        List<Voice> all = new ArrayList<>();
        try {
            if (speech.getVoices() != null) all.addAll(speech.getVoices());
        } catch (RuntimeException ignored) {
            // some engines do not know how to say which ones they have
        }
        return sort(all, locale);
    }

    static List<Voice> sort(List<Voice> all, Locale locale) {
        List<Voice> voices = new ArrayList<>();
        for (Voice voice : all) {
            boolean missing = voice.getFeatures() != null && voice.getFeatures().contains(TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED);
            // The one named only "language" is a copy of another one.
            if (!missing && voice.getLocale().getLanguage().equals(locale.getLanguage()) && !voice.getName().endsWith("-language")) voices.add(voice);
        }
        Collections.sort(voices, (one, two) -> {
            int by = Integer.compare(distance(one.getLocale(), locale), distance(two.getLocale(), locale));
            if (by == 0) by = Boolean.compare(one.isNetworkConnectionRequired(), two.isNetworkConnectionRequired());
            if (by == 0) by = Integer.compare(two.getQuality(), one.getQuality());
            return by == 0 ? one.getName().compareTo(two.getName()) : by;
        });
        return voices;
    }

    /** For someone in Argentina, the Spanish of the Americas is nearer than the one of Spain. */
    private static int distance(Locale voice, Locale wanted) {
        if (voice.getCountry().equals(wanted.getCountry())) return 0;
        return "es".equals(wanted.getLanguage()) && "ES".equals(voice.getCountry()) ? 2 : 1;
    }

    /** @param asked its name, or empty: the user's, or the first one */
    @Nullable
    static Voice choose(Context context, List<Voice> voices, String asked) {
        String chosen = asked.isEmpty() ? prefs(context).getString(KEY_VOICE, "") : asked;
        for (Voice voice : voices) if (voice.getName().equals(chosen)) return voice;
        return voices.isEmpty() || !asked.isEmpty() ? null : voices.get(0);
    }

    static void setChosen(Context context, String name) {
        prefs(context).edit().putString(KEY_VOICE, name).apply();
    }

    /** "2 · Latin America · with Internet, more natural": their own names mean nothing to anyone. */
    static String describe(Context context, List<Voice> voices, Voice voice) {
        Locale locale = voice.getLocale();
        // The Spanish of the Americas is made as "United States": there it would be taken for an English accent.
        String country = "es".equals(locale.getLanguage()) && "US".equals(locale.getCountry()) ? context.getString(R.string.claudedroid_voice_latin)
            : locale.getDisplayCountry(new Locale(ClaudedroidLocale.current(context)));
        return context.getString(R.string.claudedroid_voice_name, voices.indexOf(voice) + 1) + (country.isEmpty() ? "" : " · " + country)
            + (voice.isNetworkConnectionRequired() ? " · " + context.getString(R.string.claudedroid_voice_online) : "");
    }

    /** The list, where touching one lets it be heard. */
    static void pick(Activity activity, Runnable onChosen) {
        Locale locale = ClaudedroidLocale.voice(activity);
        new Thread(() -> {
            TextToSpeech speech = null;
            try {
                speech = open(activity);
            } catch (InterruptedException ignored) {
            }
            TextToSpeech ready = speech;
            List<Voice> voices = ready == null ? new ArrayList<>() : of(ready, locale);
            activity.runOnUiThread(() -> {
                if (activity.isFinishing() || activity.isDestroyed() || voices.isEmpty()) {
                    if (ready != null) ready.shutdown();
                    if (voices.isEmpty()) Toast.makeText(activity, R.string.claudedroid_speech_failed, Toast.LENGTH_LONG).show();
                    return;
                }
                show(activity, ready, voices, onChosen);
            });
        }, "claudedroid-voices").start();
    }

    private static void show(Activity activity, TextToSpeech speech, List<Voice> voices, Runnable onChosen) {
        String[] names = new String[voices.size()];
        for (int i = 0; i < names.length; i++) names[i] = describe(activity, voices, voices.get(i));
        int[] chosen = {Math.max(0, voices.indexOf(choose(activity, voices, "")))};
        new AlertDialog.Builder(activity)
            .setTitle(R.string.claudedroid_voice_title)
            .setSingleChoiceItems(names, chosen[0], (dialog, which) -> {
                chosen[0] = which;
                speech.setVoice(voices.get(which));
                speech.speak(activity.getString(R.string.claudedroid_voice_sample), TextToSpeech.QUEUE_FLUSH, null, "claudedroid-sample");
            })
            .setPositiveButton(R.string.claudedroid_voice_use, (dialog, which) -> {
                setChosen(activity, voices.get(chosen[0]).getName());
                onChosen.run();
            })
            .setNegativeButton(android.R.string.cancel, null)
            .setOnDismissListener(dialog -> speech.shutdown())
            .show();
    }
}
