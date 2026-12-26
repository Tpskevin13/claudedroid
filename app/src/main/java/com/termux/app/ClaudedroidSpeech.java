package com.termux.app;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.speech.tts.TextToSpeech;
import android.speech.tts.UtteranceProgressListener;
import android.widget.Toast;

import androidx.annotation.Nullable;

import com.termux.R;

import java.util.ArrayList;
import java.util.List;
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
    /** Called once when the reading ends, or cannot be done; not when it is stopped. */
    @Nullable private static Runnable sOnEnd;
    /** The id of the last piece of what is being read. */
    private static String sLast = "";
    private static int sPieces;

    private ClaudedroidSpeech() {}

    static void speak(Context context, String markdown) {
        speak(context, markdown, null);
    }

    static void speak(Context context, String markdown, @Nullable Runnable onEnd) {
        String text = plain(markdown);
        sOnEnd = onEnd;
        if (text.isEmpty()) {
            ended();
            return;
        }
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
            sSpeech.setOnUtteranceProgressListener(new UtteranceProgressListener() {
                @Override public void onStart(String id) {}
                @Override public void onDone(String id) { onPieceEnded(id); }
                @Override public void onError(String id) { onPieceEnded(id); }
            });
            setLanguage(app);
            if (pending != null) say(pending);
            return;
        }
        sSpeech.shutdown();
        sSpeech = null; // the next time tries again: the user may install a voice
        if (pending != null) Toast.makeText(app, ClaudedroidLocale.getString(app, R.string.claudedroid_speech_failed), Toast.LENGTH_LONG).show();
        ended();
    }

    /** From the voice's own thread. */
    private static void onPieceEnded(String id) {
        new Handler(Looper.getMainLooper()).post(() -> {
            if (id.equals(sLast)) ended();
        });
    }

    private static void ended() {
        Runnable onEnd = sOnEnd;
        sOnEnd = null;
        if (onEnd != null) onEnd.run();
    }

    static void setOnEnd(@Nullable Runnable onEnd) {
        sOnEnd = onEnd;
    }

    static boolean isSpeaking() {
        return sSpeech != null && sSpeech.isSpeaking();
    }

    static void stop() {
        sPending = null;
        sOnEnd = null;
        sLast = "";
        if (sSpeech != null) sSpeech.stop();
    }

    private static void say(String text) {
        // The voice takes a limited length at a time: by paragraphs, one after the other.
        List<String> pieces = new ArrayList<>();
        for (String part : text.split("\n{2,}")) {
            String chunk = part.trim();
            while (!chunk.isEmpty()) {
                int max = TextToSpeech.getMaxSpeechInputLength() - 1;
                int space = chunk.length() > max ? chunk.lastIndexOf(' ', max) : -1; // between two words
                String piece = chunk.length() > max ? chunk.substring(0, space > 0 ? space : max) : chunk;
                chunk = chunk.substring(piece.length()).trim();
                pieces.add(piece);
            }
        }
        sLast = "claudedroid-" + (sPieces += pieces.size());
        boolean failed = pieces.isEmpty();
        for (int i = 0; i < pieces.size(); i++)
            failed |= sSpeech.speak(pieces.get(i), i == 0 ? TextToSpeech.QUEUE_FLUSH : TextToSpeech.QUEUE_ADD, null,
                "claudedroid-" + (sPieces - pieces.size() + i + 1)) != TextToSpeech.SUCCESS;
        if (failed) ended();
    }

    /** The app's language (Settings > Language) if the voice has it. */
    private static void setLanguage(Context context) {
        if (sSpeech == null) return;
        Locale locale = ClaudedroidLocale.voice(context);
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
