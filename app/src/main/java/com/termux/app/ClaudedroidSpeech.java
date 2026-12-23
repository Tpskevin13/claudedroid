package com.termux.app;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.speech.tts.TextToSpeech;
import android.widget.Toast;

import androidx.annotation.Nullable;

import com.termux.R;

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
            // Afterwards: without a voice, some phones answer before the constructor returns.
            sSpeech = new TextToSpeech(app, status -> new Handler(Looper.getMainLooper()).post(() -> onReady(app, status)));
            return;
        }
        if (!sReady) {
            sPending = text;
            return;
        }
        setLanguage(context);
        say(text);
    }

    private static void onReady(Context app, int status) {
        if (sSpeech == null) return;
        sReady = status == TextToSpeech.SUCCESS;
        String pending = sPending;
        sPending = null;
        if (sReady) {
            setLanguage(app);
            if (pending != null) say(pending);
            return;
        }
        sSpeech.shutdown();
        sSpeech = null; // the next time tries again: the user may install a voice
        if (pending != null) Toast.makeText(app, ClaudedroidLocale.getString(app, R.string.claudedroid_speech_failed), Toast.LENGTH_LONG).show();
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
                int space = chunk.length() > max ? chunk.lastIndexOf(' ', max) : -1; // between two words
                String piece = chunk.length() > max ? chunk.substring(0, space > 0 ? space : max) : chunk;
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
