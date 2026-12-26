package com.termux.app;

import android.content.res.ColorStateList;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.Nullable;

import com.termux.R;

import java.util.List;
import java.util.Locale;

/**
 * Claudedroid: a conversation by voice (+ > Hands-free, or holding the microphone). It listens, sends
 * what was said, reads Claude's answer aloud and listens again, until the user ends it (also by
 * voice) or leaves the screen. A bar over the message box says what it is doing. Permissions are
 * never answered by voice: it only says that Claude is asking.
 */
final class ClaudedroidHandsFree extends ClaudedroidChatPart {

    private enum State { OFF, LISTENING, WAITING, SPEAKING, PAUSED }

    /** Times it listens again after hearing nothing (each one beeps on some phones). */
    private static final int MAX_MISSES = 2;

    private final ClaudedroidVoiceInput mVoice;
    private final LinearLayout mBar;
    private final ImageView mIcon;
    private final TextView mText;
    private State mState = State.OFF;
    private int mMisses;
    /** It starts when the user allows the microphone. */
    private boolean mAsked;
    private final Runnable mListen = this::listen;

    ClaudedroidHandsFree(ClaudedroidChatActivity activity, ClaudedroidChat chat, ClaudedroidVoiceInput voice) {
        super(activity, chat);
        mVoice = voice;
        mBar = activity.findViewById(R.id.claudedroid_chat_hands_free);
        int accent = ClaudedroidTheme.accent(activity);
        GradientDrawable background = new GradientDrawable();
        background.setColor((accent & 0xFFFFFF) | 0x26000000);
        background.setCornerRadius(dp(18));
        mBar.setBackground(background);
        mBar.setGravity(Gravity.CENTER_VERTICAL);
        mBar.setPadding(dp(14), dp(2), dp(2), dp(2));
        mBar.setOnClickListener(v -> onBarClicked());
        mIcon = new ImageView(activity);
        mBar.addView(mIcon, new LinearLayout.LayoutParams(dp(22), dp(22)));
        mText = newText(14, R.attr.cdText);
        LinearLayout.LayoutParams text = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1);
        text.setMarginStart(dp(12));
        mBar.addView(mText, text);
        ImageButton end = new ImageButton(activity);
        end.setImageDrawable(small(R.drawable.claudedroid_ic_close, R.attr.cdText));
        end.setBackgroundTintList(ColorStateList.valueOf(0));
        end.setContentDescription(getString(R.string.claudedroid_hands_free_end));
        end.setOnClickListener(v -> stop());
        mBar.addView(end, new LinearLayout.LayoutParams(dp(44), dp(44)));
    }

    boolean isOn() {
        return mState != State.OFF;
    }

    void start() {
        if (isOn() || mActivity.needsInstall()) return;
        if (!ClaudedroidVoiceInput.isAvailable(mActivity)) {
            Toast.makeText(mActivity, R.string.claudedroid_voice_unavailable, Toast.LENGTH_LONG).show();
            return;
        }
        if (!mVoice.hasPermission()) {
            mAsked = true;
            mVoice.askPermission();
            return;
        }
        mActivity.hideKeyboard();
        mVoice.setOnResult(this::onWords);
        mVoice.setOnNothing(this::onNothing);
        mMisses = 0;
        mActivity.getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        if (mChat.isBusy()) show(State.WAITING); // it reads the answer under way
        else listen();
    }

    /** The answer about the microphone. True when it was asked from here. */
    boolean onPermissionResult(boolean granted) {
        if (!mAsked) return false;
        mAsked = false;
        if (granted) start();
        return granted;
    }

    /** Ended by the user. */
    void stop() {
        if (mState == State.SPEAKING) ClaudedroidSpeech.stop();
        leave();
    }

    /** The screen was left: the microphone is not for that. An answer being read goes on to its end. */
    void leave() {
        if (!isOn()) return;
        if (mState == State.SPEAKING) ClaudedroidSpeech.setOnEnd(null);
        show(State.OFF);
        mBar.removeCallbacks(mListen);
        mVoice.setOnResult(null);
        mVoice.setOnNothing(null);
        mVoice.cancel();
        mActivity.onHandsFreeEnded();
    }

    /** What the bar does depends on the moment: interrupts the voice, or stops and starts listening. */
    private void onBarClicked() {
        if (mState == State.LISTENING) {
            mVoice.cancel();
            pause(R.string.claudedroid_hands_free_paused);
        } else if (mState == State.SPEAKING) {
            ClaudedroidSpeech.stop();
            goOn();
        } else if (mState == State.PAUSED) {
            goOn();
        }
    }

    private void goOn() {
        mMisses = 0;
        if (mChat.isBusy()) show(State.WAITING);
        else listen();
    }

    private void listen() {
        if (!isOn()) return;
        show(State.LISTENING);
        mVoice.listen();
    }

    private void onWords() {
        mMisses = 0;
        if (isEnd(mVoice.heard(), mActivity.getResources().getStringArray(R.array.claudedroid_hands_free_end_words))) {
            mVoice.forget(); // a draft that was in the box stays
            stop();
            return;
        }
        show(State.WAITING);
        mChat.setSpoken(true);
        mActivity.send();
        mChat.setSpoken(false);
        // Not sent: Claude Code could not start (the chat says why).
        if (!mChat.isBusy() && isOn() && mState == State.WAITING) pause(R.string.claudedroid_hands_free_paused);
    }

    /** Whether the only thing said is that it is over. */
    static boolean isEnd(String said, String[] words) {
        String only = said.trim().toLowerCase(Locale.ROOT).replaceAll("\\p{P}", "").trim();
        for (String word : words) if (only.equals(word)) return true;
        return false;
    }

    /** @param silence nothing was said, or not understood: it listens again, a couple of times */
    private void onNothing(boolean silence, int message) {
        if (!isOn()) return;
        if (silence && ++mMisses <= MAX_MISSES) mBar.postDelayed(mListen, 300);
        else pause(silence ? R.string.claudedroid_hands_free_paused : message);
    }

    private void pause(int text) {
        show(State.PAUSED);
        mText.setText(text);
    }

    /** Claude is working, whoever asked: a message can be written too. */
    void onWork() {
        if (!isOn()) return;
        mBar.removeCallbacks(mListen);
        if (mState == State.LISTENING) mVoice.cancel();
        show(State.WAITING);
    }

    /** Claude ended: its last words are read, and then it is the user's turn again. */
    void onAnswer() {
        if (!isOn()) return;
        String answer = lastAnswer(mChat.getItems());
        if (answer == null) { // stopped, or without words
            goOn();
            return;
        }
        show(State.SPEAKING);
        // A moment later: the microphone must not hear the end of the voice.
        ClaudedroidSpeech.speak(mActivity, answer, () -> {
            if (mState != State.SPEAKING) return;
            if (mChat.isBusy()) show(State.WAITING);
            else mBar.postDelayed(mListen, 350);
        });
    }

    /** The end of the last turn: what Claude said, or the error. Null when it has neither. */
    @Nullable
    static String lastAnswer(List<ClaudedroidChat.Item> items) {
        for (int i = items.size() - 1; i >= 0; i--) {
            ClaudedroidChat.Item item = items.get(i);
            if (item.type == ClaudedroidChat.Type.USER) return null;
            boolean words = item.type == ClaudedroidChat.Type.ASSISTANT || item.type == ClaudedroidChat.Type.ERROR;
            if (words && item.text.toString().trim().length() > 0) return item.text.toString();
        }
        return null;
    }

    /** Claude waits for a permission or an answer, only on the screen; or it was given one. */
    void onPermission(boolean pending) {
        if (mState != State.WAITING) return;
        if (pending) ClaudedroidSpeech.speak(mActivity, getString(R.string.claudedroid_hands_free_asks));
        mText.setText(pending ? R.string.claudedroid_hands_free_asks : R.string.claudedroid_hands_free_waiting);
    }

    private void show(State state) {
        mState = state;
        mBar.setVisibility(state == State.OFF ? View.GONE : View.VISIBLE);
        mIcon.setImageResource(state == State.SPEAKING ? R.drawable.claudedroid_ic_speak
            : state == State.WAITING ? R.drawable.claudedroid_ic_timer : R.drawable.claudedroid_ic_mic);
        if (state == State.LISTENING) mText.setText(R.string.claudedroid_hands_free_listening);
        else if (state == State.WAITING) mText.setText(mChat.isWaitingForUser() ? R.string.claudedroid_hands_free_asks : R.string.claudedroid_hands_free_waiting);
        else if (state == State.SPEAKING) mText.setText(R.string.claudedroid_hands_free_speaking);
        mBar.setContentDescription(mText.getText());
    }
}
