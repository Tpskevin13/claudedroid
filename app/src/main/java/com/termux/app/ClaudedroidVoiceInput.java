package com.termux.app;

import android.Manifest;
import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Bundle;
import android.speech.RecognitionListener;
import android.speech.RecognizerIntent;
import android.speech.SpeechRecognizer;
import android.view.View;
import android.widget.EditText;
import android.widget.ImageButton;
import android.widget.Toast;

import androidx.annotation.Nullable;

import com.termux.R;

import java.util.ArrayList;

/**
 * Claudedroid: voice input for the chat's microphone button. Uses Android's speech recognition
 * (the one the keyboard's microphone uses): the words appear in the message box as you speak,
 * and the orange circle behind the button pulses with your voice. Tap again to stop. If the
 * phone has no speech recognition service, it opens the system voice dialog instead.
 */
final class ClaudedroidVoiceInput implements RecognitionListener {

    static final int PERMISSION_REQUEST_CODE = 1702;
    static final int SPEECH_REQUEST_CODE = 1703;
    private static final long PAUSE_MS = 2000;

    private final Activity mActivity;
    private final EditText mInput;
    private final ImageButton mButton;
    private final View mPulse;

    @Nullable private SpeechRecognizer mRecognizer;
    private boolean mListening;
    /** What the message box had before listening; the recognized words are added after it. */
    private String mBaseText = "";
    private final Pieces mPieces = new Pieces();
    /** Called after the words were recognized (the widget's panel sends them then), or null. */
    @Nullable private Runnable mOnResult;
    /** Told instead of the user when there were no words (hands-free), or null. */
    @Nullable private OnNothing mOnNothing;

    /**
     * Some phones' recognition (Google's) starts over after each pause: what it says next has only
     * the words since then, and so does its result. This puts the pieces together.
     */
    static final class Pieces {
        /** The pieces that ended, and the one under way. */
        private String mEnded = "", mNow = "";

        void clear() {
            mEnded = mNow = "";
        }

        /** @return all that was said, with these words that just arrived */
        String add(String words) {
            words = words.trim();
            if (words.isEmpty()) return all();
            if (!mEnded.isEmpty() && fold(words).startsWith(fold(mEnded))) mEnded = ""; // it has them all this time
            else if (isAnother(words)) mEnded = all();
            mNow = words;
            return all();
        }

        private String all() {
            return mEnded.isEmpty() ? mNow : mEnded + " " + mNow;
        }

        /** While a piece goes on it grows, or some of its words change; another one begins short, and with other words. */
        private boolean isAnother(String words) {
            if (mNow.isEmpty()) return false;
            String[] before = fold(mNow).split(" "), after = fold(words).split(" ");
            return after.length < before.length && !after[0].equals(before[0]) || after.length < before.length - 2;
        }

        private static String fold(String words) {
            return ClaudedroidText.fold(words).replaceAll("[^\\p{L}\\p{N}]+", " ").trim();
        }
    }

    interface OnNothing {
        /** @param silence nothing was said or understood; otherwise it cannot listen, and the message says why */
        void onNothing(boolean silence, int message);
    }

    ClaudedroidVoiceInput(Activity activity, EditText input, ImageButton button, View pulse) {
        mActivity = activity;
        mInput = input;
        mButton = button;
        mPulse = pulse;
        button.setOnClickListener(v -> toggle());
    }

    private void toggle() {
        if (mListening) {
            if (mRecognizer != null) mRecognizer.stopListening(); // the result arrives in onResults
        } else {
            start();
        }
    }

    void setOnResult(@Nullable Runnable onResult) {
        mOnResult = onResult;
    }

    void setOnNothing(@Nullable OnNothing onNothing) {
        mOnNothing = onNothing;
    }

    /** Whether the phone has a speech recognition service: without it, there is only the system's dialog. */
    static boolean isAvailable(Activity activity) {
        return SpeechRecognizer.isRecognitionAvailable(activity);
    }

    boolean hasPermission() {
        return Build.VERSION.SDK_INT < Build.VERSION_CODES.M
            || mActivity.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED;
    }

    void askPermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M)
            mActivity.requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, PERMISSION_REQUEST_CODE);
    }

    /** The words of the last time, without what the box had before. */
    String heard() {
        String text = mInput.getText().toString();
        return text.startsWith(mBaseText) ? text.substring(mBaseText.length()) : text;
    }

    /** Takes those words out of the box, and leaves what it had before. */
    void forget() {
        mInput.setText(mBaseText);
        mInput.setSelection(mInput.length());
    }

    /** Starts listening (the widget's microphone button). */
    void listen() {
        if (!mListening) start();
    }

    private void start() {
        if (!hasPermission()) {
            askPermission();
            return;
        }

        String text = mInput.getText().toString();
        mBaseText = text.isEmpty() || text.endsWith(" ") ? text : text + " ";
        mPieces.clear();

        if (!isAvailable(mActivity)) {
            try {
                mActivity.startActivityForResult(recognizerIntent(), SPEECH_REQUEST_CODE);
            } catch (ActivityNotFoundException e) {
                Toast.makeText(mActivity, R.string.claudedroid_voice_unavailable, Toast.LENGTH_LONG).show();
            }
            return;
        }

        mRecognizer = SpeechRecognizer.createSpeechRecognizer(mActivity);
        mRecognizer.setRecognitionListener(this);
        mRecognizer.startListening(recognizerIntent());
        setListening(true);
    }

    private Intent recognizerIntent() {
        return new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            .putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            // Time to think between two sentences (a phone's service may not heed it).
            .putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, PAUSE_MS)
            .putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, PAUSE_MS)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE, ClaudedroidLocale.voice(mActivity).toLanguageTag());
    }

    /** Call from the activity's onPause: stops listening. */
    void cancel() {
        if (mRecognizer != null) {
            mRecognizer.destroy();
            mRecognizer = null;
        }
        setListening(false);
    }

    void onPermissionResult(boolean granted) {
        if (granted) start();
        else Toast.makeText(mActivity, R.string.claudedroid_voice_permission, Toast.LENGTH_LONG).show();
    }

    /** Result of the system voice dialog (phones without a recognition service). */
    void onActivityResult(int resultCode, @Nullable Intent data) {
        if (resultCode != Activity.RESULT_OK || data == null) return;
        ArrayList<String> results = data.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS);
        if (results != null && !results.isEmpty()) {
            showText(results.get(0));
            if (mOnResult != null) mOnResult.run();
        }
    }

    private void showText(String words) {
        String text = mBaseText + words;
        mInput.setText(text);
        mInput.setSelection(text.length());
    }

    private void setListening(boolean listening) {
        mListening = listening;
        mButton.setBackgroundResource(listening ? R.drawable.claudedroid_mic_listening : R.drawable.claudedroid_mic_background);
        mButton.setImageResource(listening ? R.drawable.claudedroid_ic_mic_on : R.drawable.claudedroid_ic_mic);
        mButton.setContentDescription(mActivity.getString(listening ? R.string.claudedroid_voice_stop : R.string.claudedroid_chat_mic));
        mInput.setHint(listening ? R.string.claudedroid_voice_listening : R.string.claudedroid_chat_hint);
        mPulse.animate().cancel();
        mPulse.animate().alpha(listening ? 1f : 0f).scaleX(1f).scaleY(1f).setDuration(200).start();
    }

    // ---------------------------------------------------------------- RecognitionListener

    @Override
    public void onRmsChanged(float rmsdB) {
        if (!mListening) return;
        // rmsdB goes from about -2 (silence) to 10 (loud): the circle grows up to 80% bigger.
        float level = Math.max(0f, Math.min(1f, (rmsdB + 2f) / 12f));
        float scale = 1f + level * 0.8f;
        mPulse.animate().scaleX(scale).scaleY(scale).setDuration(90).start();
    }

    @Override
    public void onPartialResults(Bundle partialResults) {
        ArrayList<String> words = partialResults.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
        if (words != null && !words.isEmpty() && !words.get(0).isEmpty()) showText(mPieces.add(words.get(0)));
    }

    @Override
    public void onResults(Bundle results) {
        ArrayList<String> words = results.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
        String all = mPieces.add(words == null || words.isEmpty() ? "" : words.get(0));
        if (!all.isEmpty()) showText(all);
        cancel();
        boolean heard = !all.isEmpty();
        if (heard && mOnResult != null) mOnResult.run();
        else if (!heard && mOnNothing != null) mOnNothing.onNothing(true, R.string.claudedroid_voice_no_match);
    }

    @Override
    public void onError(int error) {
        cancel();
        boolean silence = error == SpeechRecognizer.ERROR_NO_MATCH || error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT;
        int message = silence ? R.string.claudedroid_voice_no_match
            : error == SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS ? R.string.claudedroid_voice_permission
            : error == SpeechRecognizer.ERROR_NETWORK || error == SpeechRecognizer.ERROR_NETWORK_TIMEOUT ? R.string.claudedroid_voice_network
            : R.string.claudedroid_voice_failed; // the service is busy, has no such language, or failed
        if (mOnNothing != null) mOnNothing.onNothing(silence, message);
        else Toast.makeText(mActivity, message, silence ? Toast.LENGTH_SHORT : Toast.LENGTH_LONG).show();
    }

    @Override public void onReadyForSpeech(Bundle params) {}
    @Override public void onBeginningOfSpeech() {}
    @Override public void onBufferReceived(byte[] buffer) {}
    @Override public void onEndOfSpeech() {}
    @Override public void onEvent(int eventType, Bundle params) {}
}
