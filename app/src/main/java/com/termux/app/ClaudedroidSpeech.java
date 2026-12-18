package com.termux.app;

import android.content.Context;
import android.speech.tts.TextToSpeech;

import androidx.annotation.Nullable;

import java.util.Locale;

/**
 * Claudedroid: reads Claude's answers aloud with the phone's voice (a message's menu > Read aloud,
 * or every answer: Settings > Chat). Markdown and code are left out of what is read.
 */
final class ClaudedroidSpeech {

    @Nullable private static TextToSpeech sSpeech;
    private static boolean sReady;
    /** Asked before the voice was ready: read when it is. */
    @Nullable private static String sPending;

    private ClaudedroidSpeech() {}

    static void speak(Context context, String markdown) {
        String text = plain(markdown);
        if (text.isEmpty()) return;
        if (sSpeech == null) {
            Context app = context.getApplicationContext();
            sPending = text;
            sSpeech = new TextToSpeech(app, status -> {
                sReady = status == TextToSpeech.SUCCESS;
                if (!sReady) return;
                setLanguage(app);
                if (sPending != null) say(sPending);
                sPending = null;
            });
            return;
        }
        if (!sReady) {
            sPending = text;
            return;
        }
        setLanguage(context);
        say(text);
    }

    static boolean isSpeaking() {
        return sSpeech != null && sSpeech.isSpeaking();
    }

    static void stop() {
        sPending = null;
        if (sSpeech != null) sSpeech.stop();
    }

    private static void say(String text) {
        // The voice takes a limited length at a time: by paragraphs, one after the other.
        boolean first = true;
        for (String part : text.split("\n{2,}")) {
            String chunk = part.trim();
            while (!chunk.isEmpty()) {
                int max = TextToSpeech.getMaxSpeechInputLength() - 1;
                String piece = chunk.length() > max ? chunk.substring(0, max) : chunk;
                chunk = chunk.substring(piece.length()).trim();
                sSpeech.speak(piece, first ? TextToSpeech.QUEUE_FLUSH : TextToSpeech.QUEUE_ADD, null, "claudedroid-" + piece.hashCode());
                first = false;
            }
        }
    }

    /** The app's language (Settings > Language) if the voice has it. */
    private static void setLanguage(Context context) {
        if (sSpeech == null) return;
        Locale locale = Locale.forLanguageTag(ClaudedroidLocale.current(context));
        if (sSpeech.isLanguageAvailable(locale) >= TextToSpeech.LANG_AVAILABLE) sSpeech.setLanguage(locale);
    }

    /** What a person would read: no code blocks, no Markdown marks, link texts without addresses. */
    static String plain(String markdown) {
        String text = markdown.replace("\r", "");
        text = text.replaceAll("(?s)```.*?```", "\n");
        text = text.replaceAll("\\[([^\\]]*)\\]\\([^)]*\\)", "$1");
        text = text.replaceAll("`([^`]*)`", "$1");
        text = text.replaceAll("(?m)^\\s{0,3}(#{1,6}|>|[-*+]|\\d+\\.)\\s+", "");
        text = text.replaceAll("[*_~|]", "");
        text = text.replaceAll("https?://\\S+", "");
        return text.replaceAll("[ \\t]+", " ").trim();
    }
}
