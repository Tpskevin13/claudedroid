package com.termux.app;

import android.content.Context;
import android.graphics.Bitmap;
import android.os.Bundle;
import android.speech.tts.TextToSpeech;
import android.speech.tts.UtteranceProgressListener;
import android.speech.tts.Voice;
import android.util.Base64;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * Claudedroid: how Claude sees a video and gives it a voice, with what Android already has: its
 * decoders and its text-to-speech. A server of {@link ClaudedroidPhone} that is always on: it does
 * not touch the screen, and the only thing it writes is a new .wav (and when each word is said).
 */
final class ClaudedroidMediaTools {

    static final String SERVER = "media";
    static final String PATH = "/media";
    static final String INSTRUCTIONS = "Look at videos and measure media files of this phone, and turn text into speech. Claude cannot open a video with Read: use look_at_video.";
    private static final int MAX_TEXT = 3000;
    private static final String NO_VOICE = "This phone has no voice installed. The user can install \"Speech Services by Google\", or give a recording.";

    private ClaudedroidMediaTools() {}

    static String allowedTools() {
        return "mcp__" + SERVER;
    }

    static JSONArray tools() throws JSONException {
        JSONObject path = new JSONObject().put("type", "string").put("description", "full path of the file");
        JSONObject time = new JSONObject().put("type", "number").put("description", "seconds");
        return new JSONArray()
            .put(ClaudedroidPhone.tool("media_info", "Size, duration and sound of a video, sound or picture.", new JSONObject().put("path", path), true, "path"))
            .put(ClaudedroidPhone.tool("look_at_video", "Shows a video as one picture with frames of it, each with its second. from and to: only that part, to see it closer.",
                new JSONObject().put("path", path).put("from", time).put("to", time)
                    .put("frames", new JSONObject().put("type", "integer").put("minimum", 1).put("maximum", 16).put("description", "9 by default")), true, "path"))
            .put(ClaudedroidPhone.tool("narrate", "Reads a text aloud with the phone's voice into a new WAV file, and says how long it lasts. For a video's narration: one file per scene. Next to it writes a .json with when each word is said, for the captions.",
                new JSONObject().put("text", new JSONObject().put("type", "string")).put("path", new JSONObject().put("type", "string").put("description", "where to write it, ending in .wav"))
                    .put("language", new JSONObject().put("type", "string").put("description", "like es-AR; the app's language by default"))
                    .put("voice", new JSONObject().put("type", "string").put("description", "a name from list_voices; by default, the one the user chose in the Videos screen"))
                    .put("pitch", new JSONObject().put("type", "number").put("minimum", 0.7).put("maximum", 1.4))
                    .put("speed", new JSONObject().put("type", "number").put("minimum", 0.5).put("maximum", 2)), false, "text", "path"))
            .put(ClaudedroidPhone.tool("list_voices", "The voices this phone has for narrate, the best first. The ones that need Internet sound more natural, but their maker (Google, on most phones) gets the text: use one only if the user chose it or asked for a natural voice.",
                new JSONObject().put("language", new JSONObject().put("type", "string").put("description", "like es-AR; the app's language by default")), true));
    }

    static JSONObject call(Context context, String name, JSONObject arguments) throws JSONException {
        if (arguments == null) arguments = new JSONObject();
        if ("list_voices".equals(name)) return listVoices(context, arguments);
        String path = arguments.optString("path").trim();
        if (path.isEmpty()) return ClaudedroidPhone.error("path is needed.");
        File file = ClaudedroidPc.toPhone(path);
        if (ClaudedroidDevice.isHidden(file) && !ClaudedroidImages.isAttachment(file.getPath())) return ClaudedroidPhone.error("Hidden files and folders are not allowed.");
        if ("narrate".equals(name)) return narrate(context, arguments, file);
        if (!file.isFile()) return ClaudedroidPhone.error("There is no file " + path + ".");
        ClaudedroidMedia.Info info = ClaudedroidMedia.read(file);
        if (info == null) return ClaudedroidPhone.error("Android cannot read that file: it is not finished, or it is another format. Try ffprobe.");
        switch (name) {
            case "media_info": return ClaudedroidPhone.ok(describe(file, info));
            case "look_at_video": return look(file, info, arguments);
            default: return ClaudedroidPhone.error("Unknown tool " + name + ".");
        }
    }

    static String describe(File file, ClaudedroidMedia.Info info) {
        StringBuilder text = new StringBuilder(info.kind.name().toLowerCase(Locale.ROOT));
        if (info.width > 0) text.append(", ").append(info.width).append("x").append(info.height);
        if (info.fps > 0) text.append(", ").append(info.fps).append(" fps");
        if (info.duration > 0) text.append(String.format(Locale.ROOT, ", %.2f s", info.duration / 1000f));
        if (info.kind == ClaudedroidMedia.Kind.VIDEO) text.append(info.sound ? ", with sound" : ", no sound");
        return text.append(String.format(Locale.ROOT, ", %.1f MB", file.length() / 1e6)).toString();
    }

    private static JSONObject look(File file, ClaudedroidMedia.Info info, JSONObject arguments) throws JSONException {
        if (info.kind != ClaudedroidMedia.Kind.VIDEO) return ClaudedroidPhone.error("That is not a video" + (info.kind == ClaudedroidMedia.Kind.IMAGE ? ": open the picture with Read." : "."));
        long from = Math.max(0, Math.round(arguments.optDouble("from", 0) * 1000));
        long to = Math.min(info.duration, Math.round(arguments.optDouble("to", info.duration / 1000.0) * 1000));
        if (to <= from) return ClaudedroidPhone.error(String.format(Locale.ROOT, "to has to be after from, and the video lasts %.1f s.", info.duration / 1000f));
        Bitmap sheet = ClaudedroidMedia.sheet(file, from, to, Math.max(1, Math.min(16, arguments.optInt("frames", 9))));
        if (sheet == null) return ClaudedroidPhone.error("Android could not take frames of that video. Use ffmpeg for a frame and open it with Read.");
        ByteArrayOutputStream jpeg = new ByteArrayOutputStream();
        sheet.compress(Bitmap.CompressFormat.JPEG, 80, jpeg);
        return new JSONObject().put("content", new JSONArray()
            .put(new JSONObject().put("type", "image").put("mimeType", "image/jpeg").put("data", Base64.encodeToString(jpeg.toByteArray(), Base64.NO_WRAP)))
            .put(new JSONObject().put("type", "text").put("text", describe(file, info))));
    }

    // ---------------------------------------------------------------- the voice

    /** One at a time: the voice is one. */
    private static synchronized JSONObject narrate(Context context, JSONObject arguments, File file) throws JSONException {
        String text = arguments.optString("text").trim();
        if (text.isEmpty() || text.length() > MAX_TEXT) return ClaudedroidPhone.error("text has to have between 1 and " + MAX_TEXT + " characters: one file per scene.");
        if (!file.getName().toLowerCase(Locale.ROOT).endsWith(".wav")) return ClaudedroidPhone.error("path has to end in .wav.");
        //noinspection ResultOfMethodCallIgnored
        if (file.getParentFile() != null) file.getParentFile().mkdirs();
        File words = new File(file.getPath().substring(0, file.getPath().length() - 4) + ".json");
        CountDownLatch done = new CountDownLatch(1);
        boolean[] works = new boolean[1];
        int[] rate = new int[1];
        JSONArray times = new JSONArray();
        TextToSpeech speech = null;
        try {
            speech = ClaudedroidVoices.open(context);
            if (speech == null) return ClaudedroidPhone.error(NO_VOICE);
            Locale language = language(context, arguments);
            if (speech.setLanguage(language) < TextToSpeech.LANG_AVAILABLE)
                return ClaudedroidPhone.error("The phone's voice does not speak " + language.toLanguageTag() + ". The user can download it in Android's settings, Text-to-speech.");
            String asked = arguments.optString("voice").trim();
            Voice voice = ClaudedroidVoices.choose(context, ClaudedroidVoices.of(speech, language), asked);
            if (voice != null) speech.setVoice(voice);
            else if (!asked.isEmpty()) return ClaudedroidPhone.error("There is no voice " + asked + " in that language: see list_voices.");
            speech.setSpeechRate((float) Math.max(0.5, Math.min(2, arguments.optDouble("speed", 1))));
            speech.setPitch((float) Math.max(0.7, Math.min(1.4, arguments.optDouble("pitch", 1))));
            speech.setOnUtteranceProgressListener(new UtteranceProgressListener() {
                @Override public void onStart(String id) {}
                @Override public void onBeginSynthesis(String id, int hertz, int format, int channels) { rate[0] = hertz; }
                /** Not all the voices tell. */
                @Override public void onRangeStart(String id, int start, int end, int frame) {
                    if (rate[0] <= 0 || start < 0 || end > text.length() || start >= end) return;
                    try {
                        times.put(new JSONObject().put("word", text.substring(start, end)).put("at", Math.round(frame * 1000.0 / rate[0]) / 1000.0));
                    } catch (JSONException ignored) {
                    }
                }
                @Override public void onDone(String id) {
                    works[0] = true;
                    done.countDown();
                }
                @Override public void onError(String id) { done.countDown(); }
            });
            if (speech.synthesizeToFile(text, new Bundle(), file, "claudedroid-narration") != TextToSpeech.SUCCESS || !done.await(90, TimeUnit.SECONDS) || !works[0])
                return ClaudedroidPhone.error("The phone's voice could not write that file." + (voice != null && voice.isNetworkConnectionRequired() ? " That voice needs Internet." : ""));
            ClaudedroidTheme.writeFile(words, new JSONObject().put("text", text).put("words", times).toString());
            ClaudedroidMedia.Info info = ClaudedroidMedia.read(file);
            return ClaudedroidPhone.ok("Written" + (info == null ? "" : String.format(Locale.ROOT, ": it lasts %.2f s", info.duration / 1000f)) + (voice == null ? "." : ", with " + voice.getName() + "."));
        } catch (InterruptedException e) {
            return ClaudedroidPhone.error("Interrupted.");
        } finally {
            if (speech != null) speech.shutdown();
        }
    }

    private static Locale language(Context context, JSONObject arguments) {
        String asked = arguments.optString("language").trim();
        return asked.isEmpty() ? ClaudedroidLocale.voice(context) : Locale.forLanguageTag(asked);
    }

    private static synchronized JSONObject listVoices(Context context, JSONObject arguments) throws JSONException {
        TextToSpeech speech = null;
        try {
            speech = ClaudedroidVoices.open(context);
            if (speech == null) return ClaudedroidPhone.error(NO_VOICE);
            List<Voice> voices = ClaudedroidVoices.of(speech, language(context, arguments));
            Voice chosen = ClaudedroidVoices.choose(context, voices, "");
            StringBuilder text = new StringBuilder();
            for (Voice voice : voices) {
                text.append(voice.getName()).append(" (").append(voice.getLocale().toLanguageTag()).append(voice.isNetworkConnectionRequired() ? ", with Internet" : "").append(')')
                    .append(voice.equals(chosen) ? " <- the one narrate uses" : "").append('\n');
            }
            return ClaudedroidPhone.ok(text.length() == 0 ? "No voice for that language." : text.toString().trim());
        } catch (InterruptedException e) {
            return ClaudedroidPhone.error("Interrupted.");
        } finally {
            if (speech != null) speech.shutdown();
        }
    }
}
