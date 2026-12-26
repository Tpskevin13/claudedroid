package com.termux.app;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import android.content.Context;
import android.view.View;
import android.widget.EditText;
import android.widget.TextView;

import com.termux.R;

import org.json.JSONObject;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.Shadows;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.util.ReflectionHelpers;

import java.lang.reflect.Method;
import java.util.List;

/** v3.9: what Claude changed in a chat, and looking for words in it. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28, application = android.app.Application.class)
public class ClaudedroidChangesTest {

    private final Context mContext = RuntimeEnvironment.getApplication();
    private ClaudedroidChat mChat;

    @Before
    public void setUp() {
        ClaudedroidProjects.getChatFile(ClaudedroidProjects.GENERAL).delete();
        startApp();
    }

    private void startApp() {
        ClaudedroidChats.flush();
        ReflectionHelpers.setStaticField(ClaudedroidChat.class, "sInstance", null);
        mChat = ClaudedroidChat.get(mContext);
    }

    private void receive(String json) throws Exception {
        Method method = ClaudedroidChat.class.getDeclaredMethod("handle", JSONObject.class);
        method.setAccessible(true);
        method.invoke(mChat, new JSONObject(json));
    }

    private void tool(String id, String name, String input) throws Exception {
        receive("{type:assistant,uuid:u" + id + ",message:{id:m" + id + ",content:[{type:tool_use,id:" + id + ",name:" + name + ",input:" + input + "}]}}");
    }

    private void result(String id, String result) throws Exception {
        receive("{type:user,message:{content:[{type:tool_result,tool_use_id:" + id + ",content:'ok'}]},tool_use_result:" + result + "}");
    }

    private List<ClaudedroidChanges.Changed> changes() {
        return ClaudedroidChanges.list(mChat.getItems());
    }

    private void say(ClaudedroidChat.Type type, String text) {
        mChat.getItems().add(new ClaudedroidChat.Item(type, text));
    }

    @Test
    public void filesOfAChat() throws Exception {
        tool("a", "Write", "{file_path:'/p/new.txt',content:'one\\ntwo\\n'}");
        assertTrue("not until it is done", changes().isEmpty());
        result("a", "{type:create,filePath:'/p/new.txt',content:'one\\ntwo\\n',structuredPatch:[]}");
        tool("b", "Edit", "{file_path:'/p/old.txt',old_string:'x',new_string:'y'}");
        result("b", "{filePath:'/p/old.txt',structuredPatch:[{oldStart:3,oldLines:2,newStart:3,newLines:3,lines:[' same','-x','+y','+z']}]}");
        tool("c", "Edit", "{file_path:'/p/new.txt',old_string:'two',new_string:'three'}");
        result("c", "{filePath:'/p/new.txt',structuredPatch:[{oldStart:1,newStart:1,lines:[' one','-two','+three']}]}");

        List<ClaudedroidChanges.Changed> files = changes();
        assertEquals(2, files.size());
        assertEquals("the last one changed goes first", "/p/new.txt", files.get(0).path);
        assertTrue(files.get(0).created);
        assertEquals(3, files.get(0).added);
        assertEquals(1, files.get(0).removed);
        assertEquals("@@\n+one\n+two\n\n\n@@ -1 +1 @@\n one\n-two\n+three\n\n\n", files.get(0).diff());
        assertFalse(files.get(1).created);
        assertEquals(2, files.get(1).added);

        ReflectionHelpers.callInstanceMethod(mChat, "save");
        startApp();
        assertEquals("the same after closing the app", files.get(0).diff(), changes().get(0).diff());
        assertTrue(changes().get(0).created);
    }

    @Test
    public void whatFailedOrChangedNothing() throws Exception {
        tool("a", "Edit", "{file_path:'/p/a',old_string:'x',new_string:'y'}");
        receive("{type:user,message:{content:[{type:tool_result,tool_use_id:a,is_error:true,content:'not found'}]}}");
        tool("b", "Write", "{file_path:'/p/b',content:'same'}");
        result("b", "{type:update,filePath:'/p/b',content:'same',structuredPatch:[]}");
        mChat.getItems().get(1).toolInput = null; // only what it says it did
        tool("c", "Read", "{file_path:'/p/c'}");
        result("c", "{type:text,file:{filePath:'/p/c'}}");
        assertTrue(changes().isEmpty());
    }

    /** Chats from before v3.9 only have what the tool was asked. */
    @Test
    public void olderChats() {
        ClaudedroidChat.Item edit = new ClaudedroidChat.Item(ClaudedroidChat.Type.TOOL, "/p/a");
        edit.tool = "MultiEdit";
        edit.output = "ok";
        edit.toolInput = "{file_path:'/p/a',edits:[{old_string:'x',new_string:'y'},{old_string:'',new_string:'z'}]}";
        mChat.getItems().add(edit);
        ClaudedroidChat.Item cut = new ClaudedroidChat.Item(ClaudedroidChat.Type.TOOL, "/p/b");
        cut.tool = "Write";
        cut.output = "ok";
        cut.toolInput = "{\"file_path\":\"/p/b\",\"content\":\"it is cut";
        mChat.getItems().add(cut);
        assertEquals(1, changes().size());
        assertEquals(2, changes().get(0).added);
        assertEquals(1, changes().get(0).removed);
    }

    @Test
    public void changesOfASubagent() throws Exception {
        tool("agent", "Task", "{prompt:'do it'}");
        receive("{type:user,parent_tool_use_id:agent,message:{content:[{type:tool_result,tool_use_id:x,content:'ok'}]},"
            + "tool_use_result:{type:create,filePath:'/p/s',content:'one',structuredPatch:[]}}");
        assertEquals("/p/s", changes().get(0).path);
    }

    @Test
    public void whatWasUndoneIsNotThere() throws Exception {
        say(ClaudedroidChat.Type.USER, "first");
        tool("a", "Write", "{file_path:'/p/a',content:'1'}");
        result("a", "{type:create,filePath:'/p/a',content:'1',structuredPatch:[]}");
        say(ClaudedroidChat.Type.USER, "second");
        ClaudedroidChat.Item second = mChat.getItems().get(2);
        second.uuid = "uuid";
        tool("b", "Write", "{file_path:'/p/b',content:'1'}");
        result("b", "{type:create,filePath:'/p/b',content:'1',structuredPatch:[]}");
        receive("{type:result,subtype:success,result:ok}");
        ReflectionHelpers.setField(mChat, "mProcess", new Process() {
            @Override public java.io.OutputStream getOutputStream() { return new java.io.ByteArrayOutputStream(); }
            @Override public java.io.InputStream getInputStream() { return null; }
            @Override public java.io.InputStream getErrorStream() { return null; }
            @Override public int waitFor() { return 0; }
            @Override public int exitValue() { return 0; }
            @Override public void destroy() {}
        });
        ReflectionHelpers.setField(mChat, "mStdin", new java.io.ByteArrayOutputStream());
        java.util.Map<String, ?> replies = ReflectionHelpers.getField(mChat, "mReplies");
        assertTrue(mChat.rewind(second, true, (response, error) -> {}));
        receive("{type:control_response,response:{subtype:success,request_id:'" + replies.keySet().iterator().next() + "',response:{canRewind:true}}}");
        assertEquals("it was only asked", 2, changes().size());
        assertTrue(mChat.rewind(second, false, (response, error) -> assertNotNull(response)));
        receive("{type:control_response,response:{subtype:success,request_id:'" + replies.keySet().iterator().next() + "',response:{canRewind:true}}}");
        assertEquals(1, changes().size());
        assertEquals("/p/a", changes().get(0).path);
        ReflectionHelpers.setField(mChat, "mProcess", null);
        startApp();
        assertEquals(1, changes().size());
    }

    @Test
    public void longChangesAreCutAtALine() throws Exception {
        StringBuilder text = new StringBuilder();
        for (int i = 0; i < 2000; i++) text.append("line ").append(i).append("\\n");
        tool("a", "Write", "{file_path:'/p/a',content:'x'}");
        result("a", "{type:create,filePath:'/p/a',content:'" + text + "',structuredPatch:[]}");
        ClaudedroidChanges.Changed file = changes().get(0);
        assertEquals("all of them are counted", 2000, file.added);
        assertTrue(file.diff().length() < 8100);
        assertTrue(file.diff().trim().endsWith("@@ … @@"));
    }

    // ---------------------------------------------------------------- looking for words

    @Test
    public void wordsAsPeopleSearchThem() {
        String text = ClaudedroidText.spaced("Qué\nraro. QUE\u00a0raro, qué");
        assertEquals("que raro. que raro, que", text);
        assertEquals(3, ClaudedroidText.count(text, "que"));
        assertEquals(2, ClaudedroidText.count(text, "que raro"));
        assertEquals(0, ClaudedroidText.count(text, ""));
        assertEquals(10, ClaudedroidText.indexOf(text, "que", 1));
        assertEquals("not so many: the last one", 20, ClaudedroidText.indexOf(text, "que", 7));
        assertEquals(-1, ClaudedroidText.indexOf(text, "nada", 0));
    }

    @Test
    public void arrowsGoThroughTheChat() throws Exception {
        ClaudedroidTutorial.setDone(mContext, true);
        for (int i = 0; i < 100; i++) say(ClaudedroidChat.Type.USER, "message " + i); // more than a page
        mChat.getItems().get(2).text.append(" perro");
        say(ClaudedroidChat.Type.ASSISTANT, "El **Perro** y otro perro.");
        say(ClaudedroidChat.Type.THINKING, "perro");
        ActivityController<ClaudedroidChatActivity> screen = Robolectric.buildActivity(ClaudedroidChatActivity.class).setup();
        ClaudedroidChatActivity activity = screen.get();
        TextView count = activity.findViewById(R.id.claudedroid_chat_search_count);
        assertEquals(View.VISIBLE, activity.findViewById(R.id.claudedroid_chat_search_button).getVisibility());

        activity.findViewById(R.id.claudedroid_chat_search_button).performClick();
        assertTrue(activity.mSearch.isOpen());
        ((EditText) activity.findViewById(R.id.claudedroid_chat_search_input)).setText("PERRO");
        Shadows.shadowOf(android.os.Looper.getMainLooper()).idleFor(1, java.util.concurrent.TimeUnit.SECONDS);
        assertEquals("the last one first", "3/3", count.getText().toString());
        View up = activity.findViewById(R.id.claudedroid_chat_search_up), down = activity.findViewById(R.id.claudedroid_chat_search_down);
        up.performClick();
        assertEquals("2/3", count.getText().toString());
        up.performClick();
        assertEquals("1/3", count.getText().toString());
        up.performClick();
        assertEquals("round again", "3/3", count.getText().toString());
        down.performClick();
        assertEquals("1/3", count.getText().toString());

        ((EditText) activity.findViewById(R.id.claudedroid_chat_search_input)).setText("gato");
        Shadows.shadowOf(android.os.Looper.getMainLooper()).idleFor(1, java.util.concurrent.TimeUnit.SECONDS);
        assertEquals("0", count.getText().toString());
        assertFalse(up.isEnabled());
        activity.onBackPressed();
        assertFalse("Back closes it, not the chat", activity.mSearch.isOpen());
        assertFalse(activity.isFinishing());
        assertEquals(View.VISIBLE, activity.findViewById(R.id.claudedroid_chat_top_bar).getVisibility());

        activity.mSearch.open("perro"); // from the side menu
        assertEquals("1/3", count.getText().toString());
        mChat.clear();
        assertFalse("another chat", activity.mSearch.isOpen());
        assertEquals(View.GONE, activity.findViewById(R.id.claudedroid_chat_search_button).getVisibility());
        screen.pause().stop().destroy();
    }

    @Test
    public void noChangesNoRow() {
        assertNull(ClaudedroidChanges.summary(null, changes()));
    }
}
