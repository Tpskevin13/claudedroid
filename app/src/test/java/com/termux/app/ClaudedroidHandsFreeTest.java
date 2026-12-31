package com.termux.app;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

import android.Manifest;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.Bundle;
import android.os.Looper;
import android.speech.RecognitionService;
import android.speech.SpeechRecognizer;
import android.speech.tts.TextToSpeech;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import com.termux.R;
import com.termux.shared.termux.TermuxConstants;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowPackageManager;
import org.robolectric.shadows.ShadowSpeechRecognizer;
import org.robolectric.shadows.ShadowTextToSpeech;
import org.robolectric.util.ReflectionHelpers;

import java.io.File;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;

/** v4.1: the conversation by voice, from beginning to end. It never began since v3.7, and nothing noticed. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28, application = android.app.Application.class, qualifiers = "en")
public class ClaudedroidHandsFreeTest {

    private final android.app.Application mContext = RuntimeEnvironment.getApplication();
    private final File mInstalled = new File(TermuxConstants.TERMUX_HOME_DIR_PATH, ".claudedroid/installed");
    private boolean mWasInstalled;
    private ActivityController<ClaudedroidChatActivity> mScreen;
    private ClaudedroidChatActivity mActivity;
    private ClaudedroidChat mChat;

    @Before
    public void setUp() throws Exception {
        mWasInstalled = mInstalled.exists();
        if (!mWasInstalled) ClaudedroidTheme.writeFile(mInstalled, "1");
        ClaudedroidChats.flush();
        ClaudedroidProjects.getChatFile(ClaudedroidProjects.GENERAL).delete();
        ComponentName service = new ComponentName("com.example.voice", "Voice");
        ShadowPackageManager packages = shadowOf(mContext.getPackageManager());
        packages.addServiceIfNotPresent(service);
        packages.addIntentFilterForService(service, new IntentFilter(RecognitionService.SERVICE_INTERFACE));
        shadowOf(mContext).grantPermissions(Manifest.permission.RECORD_AUDIO);
        ClaudedroidLocale.set(mContext, "en");
        ClaudedroidTutorial.setDone(mContext, true);
        ReflectionHelpers.setStaticField(ClaudedroidChat.class, "sRestoring", false); // another test may leave it
        ReflectionHelpers.setStaticField(ClaudedroidChat.class, "sInstance", null);
        mScreen = Robolectric.buildActivity(ClaudedroidChatActivity.class, new Intent(mContext, ClaudedroidChatActivity.class)).create().start().resume().visible();
        mActivity = mScreen.get();
        mChat = ClaudedroidChat.get(mContext);
    }

    @After
    public void tearDown() {
        busy(false);
        mScreen.pause().stop().destroy();
        ClaudedroidSpeech.stop();
        ReflectionHelpers.setStaticField(ClaudedroidSpeech.class, "sSpeech", null);
        ReflectionHelpers.setStaticField(ClaudedroidSpeech.class, "sReady", false);
        ClaudedroidChats.flush();
        ClaudedroidProjects.getChatFile(ClaudedroidProjects.GENERAL).delete();
        ReflectionHelpers.setStaticField(ClaudedroidChat.class, "sInstance", null);
        if (!mWasInstalled) mInstalled.delete();
    }

    @Test
    public void aWholeConversation() {
        mActivity.mHandsFree.start();
        assertBar(R.string.claudedroid_hands_free_listening);

        // What is said is sent by itself (it waits its turn here: there is no Claude Code).
        busy(true);
        say("what time is it");
        assertBar(R.string.claudedroid_hands_free_waiting);
        assertEquals("", mActivity.typedText());

        // The answer is read, and then it listens again.
        mChat.getItems().add(new ClaudedroidChat.Item(ClaudedroidChat.Type.ASSISTANT, "It is **three**."));
        busy(false);
        mActivity.onBusyChanged(false);
        assertBar(R.string.claudedroid_hands_free_speaking);
        TextToSpeech speech = ShadowTextToSpeech.getLastTextToSpeechInstance();
        shadowOf(speech).getOnInitListener().onInit(TextToSpeech.SUCCESS);
        idle(0);
        assertEquals("It is three.", shadowOf(speech).getLastSpokenText());
        shadowOf(speech).getUtteranceProgressListener().onDone(ReflectionHelpers.getStaticField(ClaudedroidSpeech.class, "sLast"));
        idle(500);
        assertBar(R.string.claudedroid_hands_free_listening);
        assertTrue(microphone());

        // Until the user says so.
        say("Stop");
        assertFalse(mActivity.mHandsFree.isOn());
        assertEquals(View.GONE, bar().getVisibility());
        assertEquals("", mActivity.typedText());
    }

    @Test
    public void silenceAndFailures() {
        mActivity.mHandsFree.start();
        for (int i = 0; i < 2; i++) {
            recognizer().triggerOnError(SpeechRecognizer.ERROR_SPEECH_TIMEOUT);
            idle(500);
            assertBar(R.string.claudedroid_hands_free_listening);
        }
        recognizer().triggerOnError(SpeechRecognizer.ERROR_SPEECH_TIMEOUT);
        idle(500);
        assertBar(R.string.claudedroid_hands_free_paused);
        bar().performClick();
        assertBar(R.string.claudedroid_hands_free_listening);
        recognizer().triggerOnError(SpeechRecognizer.ERROR_NETWORK);
        assertBar(R.string.claudedroid_voice_network);

        // Ended while it was about to listen again: it stays ended.
        bar().performClick();
        recognizer().triggerOnError(SpeechRecognizer.ERROR_SPEECH_TIMEOUT);
        mActivity.mHandsFree.stop();
        idle(500);
        assertFalse(mActivity.mHandsFree.isOn());
        assertFalse(microphone());
    }

    /** Google's recognition starts over after a pause, and its result has only the last piece. */
    @Test
    public void piecesBetweenPauses() {
        assertEquals("cuánto es ocho por siete contesta con una palabra",
            all("cuanto", "cuánto es", "cuánto es ocho por siete", "contesta", "contesta con una", "contesta con una palabra", "contesta con una palabra"));
        assertEquals("the words since then, or all of them", "Uno dos tres. Cuatro cinco", all("uno dos tres", "cuatro", "Uno dos tres. Cuatro cinco"));
        assertEquals("with the same first word", "hola qué tal estás hola", all("hola qué tal estás", "hola"));
        assertEquals("a word that is understood better is not another piece", "what time is it", all("wood", "what time", "what time is", "what time is it"));
        assertEquals("one that changes its first word", "crea un archivo nuevo", all("creo un archivo", "crea un archivo", "crea un archivo nuevo"));
        assertEquals("你好 今天天气怎么样", all("你好", "你好", "你好 今天天气怎么样"));

        mActivity.mHandsFree.start();
        busy(true);
        Bundle partial = new Bundle();
        partial.putStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION, new ArrayList<>(Collections.singletonList("how much is two plus two")));
        recognizer().triggerOnPartialResults(partial);
        say("one word");
        assertEquals("how much is two plus two one word", ((ClaudedroidChat.Queued) mChat.getQueue().get(0)).text);
    }

    private static String all(String... words) {
        ClaudedroidVoiceInput.Pieces pieces = new ClaudedroidVoiceInput.Pieces();
        String all = "";
        for (String heard : words) all = pieces.add(heard);
        return all;
    }

    private void busy(boolean busy) {
        ReflectionHelpers.setField(mChat, "mBusy", busy);
    }

    private void say(String words) {
        Bundle results = new Bundle();
        results.putStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION, new ArrayList<>(Collections.singletonList(words)));
        recognizer().triggerOnResults(results);
        idle(0);
    }

    private static ShadowSpeechRecognizer recognizer() {
        idle(0);
        return shadowOf(ShadowSpeechRecognizer.getLatestSpeechRecognizer());
    }

    private boolean microphone() {
        return ReflectionHelpers.getField(ReflectionHelpers.getField(mActivity, "mVoice"), "mListening");
    }

    private static void idle(int ms) {
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms));
    }

    private ViewGroup bar() {
        return mActivity.findViewById(R.id.claudedroid_chat_hands_free);
    }

    private void assertBar(int text) {
        assertEquals(View.VISIBLE, bar().getVisibility());
        assertEquals(mActivity.getString(text), ((TextView) bar().getChildAt(1)).getText().toString());
    }
}
