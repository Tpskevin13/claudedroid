package com.termux.app;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

import android.app.AlertDialog;
import android.content.Intent;
import android.os.Looper;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;

import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowAlertDialog;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

/** v3.7: the file editor. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28, application = android.app.Application.class)
public class ClaudedroidEditorTest {

    @Rule public final TemporaryFolder mFolder = new TemporaryFolder();
    private File mFile;

    @Before
    public void setUp() {
        mFile = new File(mFolder.getRoot(), "main.py");
    }

    private void write(String text) throws Exception {
        Files.write(mFile.toPath(), text.getBytes(StandardCharsets.UTF_8));
    }

    private String read() throws Exception {
        return new String(Files.readAllBytes(mFile.toPath()), StandardCharsets.UTF_8);
    }

    private ActivityController<ClaudedroidEditorActivity> open() {
        return Robolectric.buildActivity(ClaudedroidEditorActivity.class,
            new Intent(RuntimeEnvironment.getApplication(), ClaudedroidEditorActivity.class).putExtra("file", mFile.getAbsolutePath())).setup();
    }

    /** The box with the text (the other one is for searching). */
    private static EditText text(ActivityController<ClaudedroidEditorActivity> editor) {
        return find(editor.get().findViewById(android.R.id.content));
    }

    private static EditText find(View view) {
        if (view instanceof EditText) return ((EditText) view).getHint() == null ? (EditText) view : null;
        if (view instanceof ViewGroup) for (int i = 0; i < ((ViewGroup) view).getChildCount(); i++) {
            EditText found = find(((ViewGroup) view).getChildAt(i));
            if (found != null) return found;
        }
        return null;
    }

    private static void press(ActivityController<ClaudedroidEditorActivity> editor, int description) {
        java.util.ArrayList<View> found = new java.util.ArrayList<>();
        editor.get().findViewById(android.R.id.content).findViewsWithText(found, editor.get().getString(description), View.FIND_VIEWS_WITH_CONTENT_DESCRIPTION);
        found.get(0).performClick();
        shadowOf(Looper.getMainLooper()).idle();
    }

    @Test
    public void onlyTextIsEdited() {
        assertEquals("ñ 😀\n", ClaudedroidEditorActivity.decode("ñ 😀\n".getBytes(StandardCharsets.UTF_8)));
        assertNull(ClaudedroidEditorActivity.decode(new byte[]{'a', 0, 'b'}));
        assertNull(ClaudedroidEditorActivity.decode(new byte[]{'a', (byte) 0xF1, 'b'})); // latin1: it would be saved different
        assertNull(ClaudedroidEditorActivity.decode(new byte[300_000]));
        assertNull(ClaudedroidEditorActivity.decode(new String(new char[6000]).replace('\0', 'a').getBytes(StandardCharsets.UTF_8)));
        assertNull(ClaudedroidEditorActivity.decode(null));
    }

    @Test
    public void indentation() {
        assertEquals("  ", ClaudedroidEditorActivity.step("a:\n    b\n  c", "a.py"));
        assertEquals("\t", ClaudedroidEditorActivity.step("a:\n\tb", "a.py"));
        assertEquals("    ", ClaudedroidEditorActivity.step("a\n/*\n * b\n */\n", "a.py"));
        assertEquals("  ", ClaudedroidEditorActivity.step("", "a.js"));
        assertEquals("        ", ClaudedroidEditorActivity.step("            a", "a.js"));
    }

    @Test
    public void questions() {
        String text = "a\n\nb\nc\nd";
        assertEquals("In `~/x.py`: ", ClaudedroidEditorActivity.question("In %1$s:", "In %1$s, %2$d-%3$d:", "~/x.py", text, 2, 2));
        assertEquals("In `~/x.py`, 3-4:\n\n```py\nb\nc\n```\n\n", ClaudedroidEditorActivity.question("In %1$s:", "In %1$s, %2$d-%3$d:", "~/x.py", text, 1, 7));
        assertEquals("In `~/.env`, 1-1:\n\n```\na\n```\n\n", ClaudedroidEditorActivity.question("In %1$s:", "In %1$s, %2$d-%3$d:", "~/.env", text, 0, 1));
        String big = new String(new char[5000]).replace('\0', 'a');
        assertEquals("In `~/x`, 1-1: ", ClaudedroidEditorActivity.question("In %1$s:", "In %1$s, %2$d-%3$d:", "~/x", big, 0, 5000));
    }

    @Test
    public void aFileIsWrittenAndSaved() throws Exception {
        write("def f():\r\n    pass\r\n");
        assertTrue(mFile.setExecutable(true));
        ActivityController<ClaudedroidEditorActivity> editor = open();
        EditText text = text(editor);
        assertEquals("def f():\n    pass\n", text.getText().toString());
        text.getText().insert(8, "\n"); // the new line is one step inside
        assertEquals("def f():\n    \n    pass\n", text.getText().toString());
        text.setSelection(13);
        press(editor, R_INDENT);
        text.getText().insert(17, "x");
        press(editor, R_SAVE);
        assertEquals("def f():\r\n        x\r\n    pass\r\n", read()); // with the same kind of lines
        assertTrue(mFile.canExecute());
        assertEquals(1, mFolder.getRoot().list().length); // nothing else is left there
    }

    private static final int R_INDENT = com.termux.R.string.claudedroid_editor_indent, R_UNINDENT = com.termux.R.string.claudedroid_editor_unindent,
        R_SAVE = com.termux.R.string.claudedroid_editor_save;

    @Test
    public void linesAreIndented() throws Exception {
        write("a\nb\n\nc\nd");
        ActivityController<ClaudedroidEditorActivity> editor = open();
        EditText text = text(editor);
        text.setSelection(2, 7); // from b to the start of the line of d
        press(editor, R_INDENT);
        assertEquals("a\n    b\n\n    c\nd", text.getText().toString());
        press(editor, R_UNINDENT);
        assertEquals("a\nb\n\nc\nd", text.getText().toString());
        press(editor, R_UNINDENT); // nothing to take off
        assertEquals("a\nb\n\nc\nd", text.getText().toString());
    }

    /** Claude can change the file while it is open here. */
    @Test
    public void theOtherChangesAreNotLost() throws Exception {
        write("a");
        ActivityController<ClaudedroidEditorActivity> editor = open();
        EditText text = text(editor);
        write("from Claude");
        editor.pause().resume(); // nothing written here: it shows the new one
        assertEquals("from Claude", text.getText().toString());

        text.setText("mine");
        write("from Claude again");
        editor.pause().resume();
        assertEquals("mine", text.getText().toString());
        press(editor, R_SAVE);
        assertEquals("from Claude again", read());
        AlertDialog dialog = ShadowAlertDialog.getLatestAlertDialog();
        assertNotNull(dialog);
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).performClick(); // mine
        shadowOf(Looper.getMainLooper()).idle();
        assertEquals("mine", read());
    }

    @Test
    public void whatWasNotSavedComesBack() throws Exception {
        write("a");
        ActivityController<ClaudedroidEditorActivity> editor = open();
        text(editor).setText("not saved");
        editor.pause().stop(); // and Android closes the app
        assertEquals("a", read());
        editor = open();
        assertEquals("not saved", text(editor).getText().toString());
        press(editor, R_SAVE);
        assertEquals("not saved", read());
        editor.pause().stop();
        assertEquals("not saved", text(open()).getText().toString());
        write("b");
        assertEquals("b", text(open()).getText().toString()); // the draft is gone
    }

    @Test
    public void newFiles() throws Exception {
        File folder = mFolder.getRoot();
        for (String bad : new String[]{"", " ", "../a", "a/../../b", "a/", ".."}) assertNull(bad, ClaudedroidFiles.newFile(mFolder.newFolder(), bad));
        assertFalse(new File(folder, "a").exists() || new File(folder, "b").exists()); // nothing out of the folder it was asked for
        assertEquals(new File(folder, ".env"), ClaudedroidFiles.newFile(folder, " .env "));
        assertEquals(new File(folder, "src/a..b.py"), ClaudedroidFiles.newFile(folder, "src/a..b.py"));
        write("x");
        assertEquals(mFile, ClaudedroidFiles.newFile(folder, "main.py")); // the one there was, as it was
        assertEquals("x", read());
        assertNull(ClaudedroidFiles.newFile(folder, "src")); // a folder
        assertArrayEquals(new String[]{"a..b.py"}, new File(folder, "src").list());
    }
}
