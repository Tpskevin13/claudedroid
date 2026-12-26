package com.termux.app;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import android.content.Context;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.style.ClickableSpan;
import android.text.style.URLSpan;

import org.json.JSONObject;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.Shadows;
import org.robolectric.annotation.Config;

import java.io.File;
import java.lang.reflect.Method;
import java.util.ArrayList;

/** v3.4: commands left in the background, and files opened from a message. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28, application = android.app.Application.class)
public class ClaudedroidBackgroundTest {

    @Rule public final TemporaryFolder folder = new TemporaryFolder();
    private final Context mContext = RuntimeEnvironment.getApplication();
    private ClaudedroidChat mChat;

    @Before
    public void setUp() throws Exception {
        ClaudedroidProjects.getChatFile(ClaudedroidProjects.GENERAL).delete(); // the chat of an earlier run
        startApp();
    }

    private void startApp() throws Exception {
        java.lang.reflect.Field instance = ClaudedroidChat.class.getDeclaredField("sInstance");
        instance.setAccessible(true);
        instance.set(null, null); // a new one for each test
        mChat = ClaudedroidChat.get(mContext);
    }

    private void receive(String json) throws Exception {
        Method handle = ClaudedroidChat.class.getDeclaredMethod("handle", JSONObject.class);
        handle.setAccessible(true);
        handle.invoke(mChat, new JSONObject(json));
    }

    private static final String RUNNING = "{type:system,subtype:background_tasks_changed,tasks:[{task_id:a1,task_type:local_bash,description:'Dev server'}]}";
    private static final String NONE = "{type:system,subtype:background_tasks_changed,tasks:[]}";
    private static final String REQUESTING = "{type:system,subtype:status,status:requesting}";
    private static final String RESULT = "{type:result,subtype:success}";

    private boolean serviceStarted() {
        return Shadows.shadowOf(RuntimeEnvironment.getApplication()).getNextStartedService() != null;
    }

    /** The same messages Claude Code 2.1.348 sends when a command outlives the answer. */
    @Test
    public void commandKeepsTheAppAliveAfterTheAnswer() throws Exception {
        receive(REQUESTING);
        assertTrue(mChat.isBusy());
        receive(RUNNING);
        receive(RESULT);
        assertFalse(mChat.isBusy());
        assertTrue(mChat.isWorking());
        assertTrue(serviceStarted());

        // It ends: Claude goes on by itself, and the app shows it.
        receive(NONE);
        assertFalse(mChat.isWorking());
        receive(REQUESTING);
        assertTrue(mChat.isBusy());
        receive(RESULT);
        assertFalse(mChat.isWorking());
    }

    /** A command running when Android closes the app counts as cut off. */
    @Test
    public void commandCutOffIsNoticed() throws Exception {
        receive(REQUESTING);
        receive(RUNNING);
        receive(RESULT);
        ClaudedroidDiagnostics.findCut(mContext);
        assertNotNull(ClaudedroidDiagnostics.takeUnseenCut(mContext));
    }

    @Test
    public void settingsDoNotStopCommands() throws Exception {
        receive(RUNNING);
        mChat.restart();
        assertTrue(mChat.hasTasks());
    }

    /** Written while Claude answers: it waits, survives a restart, and is not sent after an error. */
    @Test
    public void messagesWaitTheirTurn() throws Exception {
        receive(REQUESTING);
        assertTrue(mChat.sendOrQueue("and then this", new ArrayList<>(), new ArrayList<>()));
        assertFalse(mChat.sendOrQueue("  ", new ArrayList<>(), new ArrayList<>()));
        assertEquals(1, mChat.getQueue().size());
        assertTrue(mChat.getItems().isEmpty());
        receive("{type:result,subtype:error_during_execution,is_error:true,result:'overloaded'}");
        assertEquals(1, mChat.getQueue().size());

        startApp(); // again
        assertEquals("and then this", mChat.getQueue().get(0).text);
        receive(REQUESTING);
        receive(RESULT);
        assertTrue(mChat.getQueue().isEmpty());
        ClaudedroidChat.Item sent = null;
        for (ClaudedroidChat.Item item : mChat.getItems()) if (item.type == ClaudedroidChat.Type.USER) sent = item;
        assertNotNull(sent);
        assertEquals("and then this", sent.text.toString());
    }

    @Test
    public void runningCommandIsKnown() throws Exception {
        receive(REQUESTING);
        receive("{type:assistant,message:{id:m1,content:[{type:tool_use,id:t1,name:Bash,input:{command:make}}]}}");
        receive("{type:system,subtype:task_started,task_id:a1,tool_use_id:t1,task_type:local_bash,description:Build,is_backgrounded:false}");
        assertTrue(mChat.isRunning("a1"));
        receive("{type:user,message:{content:[{type:tool_result,tool_use_id:t1,content:done}]}}");
        assertFalse(mChat.isRunning("a1"));
        assertFalse(mChat.isRunning(null));
        assertEquals("done", mChat.resultOf("a1"));
    }

    /** A big file written by Claude: its input stays readable (its path, and the diff). */
    @Test
    public void longInputsStayJson() throws Exception {
        StringBuilder content = new StringBuilder();
        for (int i = 0; i < 5000; i++) content.append("line \"").append(i).append("\"\n");
        JSONObject kept = new JSONObject(ClaudedroidToolText.limitInput(new JSONObject().put("file_path", "/a/b.txt").put("content", content.toString())));
        assertEquals("/a/b.txt", kept.getString("file_path"));
        assertTrue(kept.getString("content").length() < 9000);
    }

    @Test
    public void outputTail() {
        assertEquals("ok", ClaudedroidTaskOutput.tail("\u001B[32mok\u001B[0m\n"));
        StringBuilder output = new StringBuilder();
        for (int i = 0; i < 10000; i++) output.append("line ").append(i).append('\n');
        String tail = ClaudedroidTaskOutput.tail(output.toString());
        assertTrue(tail.startsWith("…\nline "));
        assertTrue(tail.endsWith("line 9999"));
    }

    @Test
    public void previewsByContent() throws Exception {
        File binary = folder.newFile("data.bin"), code = folder.newFile("main.xyz");
        java.nio.file.Files.write(binary.toPath(), new byte[]{1, 0, 2});
        java.nio.file.Files.write(code.toPath(), "print(1)".getBytes());
        assertFalse(ClaudedroidWebActivity.canPreview(binary));
        assertTrue(ClaudedroidWebActivity.canPreview(code));
        assertTrue(ClaudedroidWebActivity.canPreview(new File("photo.JPG")));
    }

    @Test
    public void loginErrors() {
        assertTrue(ClaudedroidChat.isLoginError("Invalid API key · Please run /login"));
        assertTrue(ClaudedroidChat.isLoginError("OAuth token has expired"));
        assertTrue(ClaudedroidChat.isLoginError("authentication_error"));
        assertTrue(ClaudedroidChat.isLoginError("401 Unauthorized"));
        assertFalse(ClaudedroidChat.isLoginError("Could not read the author of the commit"));
    }

    // ---------------------------------------------------------------- files

    private String marked(String text) {
        SpannableString spannable = new SpannableString(text);
        ClaudedroidFileLinks.mark(spannable, folder.getRoot(), file -> {});
        StringBuilder found = new StringBuilder();
        for (ClaudedroidFileLinks.FileSpan span : spannable.getSpans(0, text.length(), ClaudedroidFileLinks.FileSpan.class))
            found.append('[').append(text, spannable.getSpanStart(span), spannable.getSpanEnd(span)).append(']');
        return found.toString();
    }

    @Test
    public void filesInTheText() throws Exception {
        folder.newFile("notes.md");
        folder.newFile("LICENSE");
        new File(folder.newFolder("src"), "main.py").createNewFile();
        assertEquals("[notes.md]", marked("I wrote notes.md."));
        assertEquals("[src/main.py]", marked("See (src/main.py:12), please"));
        assertEquals("[src/]", marked("in src/ now"));
        assertEquals("", marked("the src folder, the LICENSE, and/or missing.md e.g. this"));
        assertEquals("", marked("https://example.com/notes.md"));
        String path = new File(folder.getRoot(), "notes.md").getAbsolutePath().replace('\\', '/');
        if (path.startsWith("/")) assertEquals("[" + path + "]", marked("At " + path + " now"));
    }

    /** As Markwon draws `my notes.md`: a hard space at each side, and a name with spaces. */
    @Test
    public void codeWithSpaces() throws Exception {
        folder.newFile("my notes.md");
        SpannableString text = new SpannableString("See \u00a0my notes.md\u00a0 now");
        text.setSpan(new io.noties.markwon.core.spans.CodeSpan(io.noties.markwon.core.MarkwonTheme.create(mContext)), 4, 17, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        ClaudedroidFileLinks.mark(text, folder.getRoot(), file -> {});
        ClaudedroidFileLinks.FileSpan[] spans = text.getSpans(0, text.length(), ClaudedroidFileLinks.FileSpan.class);
        assertEquals(1, spans.length);
        assertEquals("my notes.md", text.subSequence(text.getSpanStart(spans[0]), text.getSpanEnd(spans[0])).toString());
    }

    /** Opening a chat keeps its date (its place in the side menu), also when another one is opened after it. */
    @Test
    public void openingAChatKeepsItsDate() throws Exception {
        java.io.File directory = ClaudedroidProjects.getHistoryDirectory(ClaudedroidProjects.GENERAL);
        directory.mkdirs();
        java.io.File[] old = directory.listFiles();
        if (old != null) for (java.io.File file : old) file.delete(); // chats of an earlier run
        for (int i = 1; i <= 2; i++)
            ClaudedroidTheme.writeFile(new java.io.File(directory, i + ".json"), "{\"title\":\"chat " + i + "\",\"date\":" + i * 1000
                + ",\"items\":[{\"type\":\"USER\",\"text\":\"hi " + i + "\"}]}");
        assertTrue(mChat.openSaved(mChat.getHistory().get(1)));
        assertEquals(1000, mChat.getChats(ClaudedroidProjects.GENERAL, false).get(1).date);
        assertTrue(mChat.openSaved(mChat.getHistory().get(0)));
        assertEquals(2000, mChat.getChats(ClaudedroidProjects.GENERAL, false).get(0).date);
        assertEquals(1000, mChat.getHistory().get(0).date);
        mChat.clear();
        assertEquals(2000, mChat.getHistory().get(0).date);
        assertEquals(1000, mChat.getHistory().get(1).date);
    }

    /** Linkify takes "notes.md" for a web address: the file wins, but not over a link Claude wrote. */
    @Test
    public void guessedLinksAreReplaced() throws Exception {
        folder.newFile("notes.md");
        SpannableString text = new SpannableString("notes.md");
        text.setSpan(new URLSpan("http://notes.md"), 0, 8, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        ClaudedroidFileLinks.mark(text, folder.getRoot(), file -> {});
        ClickableSpan[] spans = text.getSpans(0, 8, ClickableSpan.class);
        assertEquals(1, spans.length);
        assertTrue(spans[0] instanceof ClaudedroidFileLinks.FileSpan);

        text = new SpannableString("notes.md");
        text.setSpan(new URLSpan("https://example.com/notes.md"), 0, 8, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        ClaudedroidFileLinks.mark(text, folder.getRoot(), file -> {});
        assertTrue(text.getSpans(0, 8, ClickableSpan.class)[0] instanceof URLSpan);
    }

    @Test
    public void linksToFiles() throws Exception {
        File root = folder.getRoot();
        File file = folder.newFile("my page.html");
        assertEquals(file, ClaudedroidFileLinks.resolveLink("my%20page.html", root));
        assertEquals(file, ClaudedroidFileLinks.resolveLink("./my page.html#L3", root).getCanonicalFile());
        folder.newFile("a.md");
        assertNotNull(ClaudedroidFileLinks.resolveLink("http://a.md", root));
        assertNull(ClaudedroidFileLinks.resolveLink("https://a.md", root));
        assertTrue(ClaudedroidFileLinks.isPath("gone.html"));
        assertTrue(ClaudedroidFileLinks.isPath("file:///x/gone.html"));
        assertFalse(ClaudedroidFileLinks.isPath("https://example.com"));
        assertFalse(ClaudedroidFileLinks.isPath("mailto:a@b.c"));
        assertFalse(ClaudedroidFileLinks.isPath("http://notes.md"));
    }
}
