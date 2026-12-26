package com.termux.app;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.speech.RecognizerIntent;
import android.view.View;
import android.widget.EditText;
import android.widget.ImageButton;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;

/** v3.7: saved messages with blanks, and the words that end a conversation by voice. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28, application = android.app.Application.class)
public class ClaudedroidSnippetsTest {

    @Test
    public void blanksAreFound() {
        assertEquals(Arrays.asList("archivo", "qué buscar"), ClaudedroidSnippets.blanks("Revisá {archivo}, buscá {qué buscar} en {archivo}"));
        assertEquals(Arrays.asList("文件"), ClaudedroidSnippets.blanks("检查 {文件}"));
        // Code is not a blank.
        for (String code : new String[]{"{}", "{ }", "{\"a\": 1}", "echo ${HOME}", "{{name}}", "a { color: red }", "{a.b}", "if (x) {\n y \n}"})
            assertEquals(code, Collections.emptyList(), ClaudedroidSnippets.blanks(code));
    }

    @Test
    public void blanksAreFilled() {
        Map<String, String> values = new HashMap<>();
        values.put("a", "x$1\\y {b}"); // what is written in one is not looked at again
        values.put("b", "");
        assertEquals("1 x$1\\y {b} 2 {b} 3 x$1\\y {b}", ClaudedroidSnippets.fill("1 {a} 2 {b} 3 {a}", values));
    }

    @Test
    public void theVoiceEndsTheConversation() {
        String[] words = {"terminar", "adiós"};
        assertTrue(ClaudedroidHandsFree.isEnd(" Terminar. ", words));
        assertTrue(ClaudedroidHandsFree.isEnd("¡Adiós!", words));
        assertFalse(ClaudedroidHandsFree.isEnd("terminar la función", words));
    }

    /** A draft that was in the box is not part of what was said, and it is not lost with it. */
    @Test
    public void theDraftIsNotWhatWasSaid() {
        Activity activity = Robolectric.buildActivity(Activity.class).create().get();
        shadowOf(activity.getApplication()).grantPermissions(Manifest.permission.RECORD_AUDIO);
        EditText box = new EditText(activity);
        ClaudedroidVoiceInput voice = new ClaudedroidVoiceInput(activity, box, new ImageButton(activity), new View(activity));
        box.setText("a draft");
        voice.listen();
        voice.onActivityResult(Activity.RESULT_OK, new Intent().putStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS, new ArrayList<>(Arrays.asList("terminar"))));
        assertEquals("a draft terminar", box.getText().toString());
        assertEquals("terminar", voice.heard());
        voice.forget();
        assertEquals("a draft", box.getText().toString().trim());
    }
}
