package com.termux.app;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.InputStream;
import java.io.OutputStream;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.TimeUnit;

/** v3.6: what the chat does with Claude Code's messages, as 2.1.348 sends them. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28, application = android.app.Application.class)
public class ClaudedroidChatTest {

    private final Context mContext = RuntimeEnvironment.getApplication();
    private ClaudedroidChat mChat;
    private FakeProcess mProcess;

    /** Claude Code, as far as the chat can see: it keeps what it is told and never answers. */
    private static final class FakeProcess extends Process {
        final ByteArrayOutputStream stdin = new ByteArrayOutputStream();
        @Override public OutputStream getOutputStream() { return stdin; }
        @Override public InputStream getInputStream() { return new ByteArrayInputStream(new byte[0]); }
        @Override public InputStream getErrorStream() { return new ByteArrayInputStream(new byte[0]); }
        @Override public int waitFor() { return 0; }
        int exit;
        @Override public int exitValue() { return exit; }
        @Override public void destroy() {}
    }

    @Before
    public void setUp() throws Exception {
        ClaudedroidChats.flush();
        ClaudedroidProjects.getChatFile(ClaudedroidProjects.GENERAL).delete(); // the chat of an earlier run
        File[] history = ClaudedroidProjects.getHistoryDirectory(ClaudedroidProjects.GENERAL).listFiles();
        if (history != null) for (File file : history) file.delete();
        startApp();
    }

    private void startApp() throws Exception {
        set(null, "sInstance", null); // a new one for each test
        mChat = ClaudedroidChat.get(mContext);
    }

    private static Field field(String name) throws Exception {
        Field field = ClaudedroidChat.class.getDeclaredField(name);
        field.setAccessible(true);
        return field;
    }

    private static void set(Object chat, String name, Object value) throws Exception {
        field(name).set(chat, value);
    }

    private Object call(String name, Class<?> type, Object argument) throws Exception {
        Method method = ClaudedroidChat.class.getDeclaredMethod(name, type);
        method.setAccessible(true);
        return method.invoke(mChat, argument);
    }

    private void checkNetwork() throws Exception {
        Method method = ClaudedroidChat.class.getDeclaredMethod("checkNetwork");
        method.setAccessible(true);
        method.invoke(mChat);
    }

    private void receive(String json) throws Exception {
        call("handle", JSONObject.class, new JSONObject(json));
    }

    /** Claude Code is running. */
    private void run() throws Exception {
        mProcess = new FakeProcess();
        set(mChat, "mProcess", mProcess);
        set(mChat, "mStdin", mProcess.stdin);
    }

    /** What the chat has written to Claude Code. */
    private List<JSONObject> written() throws Exception {
        ((ExecutorService) field("mWriter").get(mChat)).submit(() -> {}).get(10, TimeUnit.SECONDS);
        List<JSONObject> lines = new ArrayList<>();
        for (String line : mProcess.stdin.toString("UTF-8").split("\n")) if (!line.isEmpty()) lines.add(new JSONObject(line));
        return lines;
    }

    private int count(ClaudedroidChat.Type type) {
        int count = 0;
        for (ClaudedroidChat.Item item : mChat.getItems()) if (item.type == type) count++;
        return count;
    }

    private ClaudedroidChat.Item last() {
        return mChat.getItems().get(mChat.getItems().size() - 1);
    }

    private JSONObject saved() throws Exception {
        ClaudedroidChats.flush();
        return new JSONObject(ClaudedroidTheme.readFile(ClaudedroidProjects.getChatFile(ClaudedroidProjects.GENERAL)));
    }

    private static final String REQUESTING = "{type:system,subtype:status,status:requesting}";
    private static final String RESULT = "{type:result,subtype:success,result:ok}";
    private static final String ASK = "{type:control_request,request_id:r1,request:{subtype:can_use_tool,tool_name:Bash,input:{command:'rm x'}}}";

    /** A turn: what the user wrote, and Claude's answer with its uuid. */
    private void turn(String question, String answer) throws Exception {
        run();
        assertTrue(mChat.send(question, new ArrayList<>(), new ArrayList<>()));
        receive("{type:system,subtype:init,session_id:s1}");
        receive("{type:stream_event,event:{type:message_start,message:{id:m-" + answer + "}}}");
        receive("{type:stream_event,event:{type:content_block_start,content_block:{type:text}}}");
        receive("{type:stream_event,event:{type:content_block_delta,delta:{type:text_delta,text:'" + answer + "'}}}");
        receive("{type:assistant,uuid:u-" + answer + ",message:{id:m-" + answer + ",content:[{type:text,text:'" + answer + "'}]}}");
        receive("{type:stream_event,event:{type:content_block_stop}}");
        receive(RESULT);
    }

    @SuppressWarnings("unchecked")
    private String sessionArguments() throws Exception {
        Method method = ClaudedroidChat.class.getDeclaredMethod("sessionArguments");
        method.setAccessible(true);
        return String.join(" ", (List<String>) method.invoke(mChat));
    }

    private String texts() {
        StringBuilder texts = new StringBuilder();
        for (ClaudedroidChat.Item item : mChat.getItems()) texts.append(item.text).append(' ');
        return texts.toString().trim();
    }

    /** v3.7: a copy of the chat from one of its messages, with Claude Code's session cut at the same place. */
    @Test
    public void chatIsCopiedFromAMessage() throws Exception {
        turn("one", "first");
        turn("two", "second");
        assertEquals("--resume s1", sessionArguments());
        assertEquals("one first two second", texts());

        // From an answer: with it.
        assertTrue(mChat.duplicate(mChat.getItems().get(1)));
        assertEquals("one first", texts());
        assertEquals("--resume s1 --fork-session --resume-session-at u-first", sessionArguments());
        assertTrue(mChat.getTitle().endsWith(" one"));
        // It is still a copy after the app is closed; with its own session, no more.
        startApp();
        assertEquals("--resume s1 --fork-session --resume-session-at u-first", sessionArguments());
        receive("{type:system,subtype:init,session_id:s2}");
        assertEquals("--resume s2", sessionArguments());

        // The first chat is in the list, whole.
        List<ClaudedroidChats.Saved> chats = mChat.getHistory();
        assertEquals(1, chats.size());
        assertNull(mChat.openChat(chats.get(0)));
        assertEquals("one first two second", texts());
        assertEquals("--resume s1", sessionArguments());

        // From a message of the user's: without it.
        assertTrue(mChat.duplicate(mChat.getItems().get(2)));
        assertEquals("one first", texts());
        assertEquals("--resume s1 --fork-session --resume-session-at u-first", sessionArguments());
        // A copy of a copy has only one "Copy:", and the whole of it needs no place to end.
        String title = mChat.getTitle();
        assertTrue(mChat.duplicate(mChat.getItems().get(1)));
        assertEquals(title, mChat.getTitle());
        assertEquals("--resume s1 --fork-session --resume-session-at u-first", sessionArguments());
        // Before the first message there is nothing to go on with.
        assertTrue(mChat.duplicate(mChat.getItems().get(0)));
        assertEquals("", texts());
        assertEquals("", sessionArguments());
    }

    /** The chats from before 3.7 do not know the answers' uuids: the copy gets the last messages as text. */
    @Test
    public void oldChatIsCopiedAsText() throws Exception {
        turn("one", "first");
        turn("two", "second");
        for (ClaudedroidChat.Item item : mChat.getItems()) if (item.type == ClaudedroidChat.Type.ASSISTANT) item.uuid = null;
        // Whole, it does not need them.
        assertTrue(mChat.duplicate(last()));
        assertEquals("--resume s1 --fork-session", sessionArguments());
        assertNull(mChat.openChat(mChat.getHistory().get(0)));
        assertTrue(mChat.duplicate(mChat.getItems().get(1)));
        assertEquals("", sessionArguments());
        startApp(); // closed before writing in it
        run();
        assertTrue(mChat.send("three", new ArrayList<>(), new ArrayList<>()));
        String sent = written().get(0).getJSONObject("message").getString("content");
        assertTrue(sent, sent.contains("Claude: first") && sent.endsWith("three"));
        assertFalse(sent, sent.contains("second"));
    }

    /** Claude Code does not have the message where the copy ends (it summarized the conversation): it goes on as text. */
    @Test
    public void copyWithoutItsMessageStartsOver() throws Exception {
        turn("one", "first");
        turn("two", "second");
        assertTrue(mChat.duplicate(mChat.getItems().get(1)));
        run();
        receive("{type:result,subtype:error_during_execution,is_error:true,errors:['No message found with message.uuid of: u-first']}");
        assertEquals("", sessionArguments());
        assertEquals("one first", texts());
    }

    /** An API error comes as an answer, and again as the result: it is shown once. */
    @Test
    public void apiErrorIsShownOnce() throws Exception {
        receive(REQUESTING);
        receive("{type:assistant,is_api_error_message:true,message:{id:m1,model:'<synthetic>',content:[{type:text,text:'API Error: 529 overloaded'}]}}");
        receive("{type:result,subtype:success,is_error:true,result:'API Error: 529 overloaded'}");
        assertEquals(0, count(ClaudedroidChat.Type.ASSISTANT));
        assertEquals(1, count(ClaudedroidChat.Type.ERROR));
        assertEquals("API Error: 529 overloaded", last().text.toString());
        assertFalse(mChat.isBusy());
    }

    @Test
    public void answersAreShownOnce() throws Exception {
        receive(REQUESTING);
        receive("{type:stream_event,event:{type:message_start,message:{id:m1}}}");
        assertFalse(mChat.isWriting());
        receive("{type:stream_event,event:{type:content_block_start,content_block:{type:text,text:''}}}");
        receive("{type:stream_event,event:{type:content_block_delta,delta:{type:text_delta,text:'Hi '}}}");
        assertTrue(mChat.isWriting());
        receive("{type:stream_event,event:{type:content_block_delta,delta:{type:text_delta,text:'there'}}}");
        receive("{type:stream_event,event:{type:content_block_stop}}");
        assertFalse(mChat.isWriting());
        receive("{type:assistant,message:{id:m1,content:[{type:text,text:'Hi there'}]}}");
        receive(RESULT);
        assertEquals(1, mChat.getItems().size());
        assertEquals("Hi there", last().text.toString());
    }

    /** Stopped in the middle of a command: nothing stays "working". */
    @Test
    public void stopClosesWhatWasOpen() throws Exception {
        run();
        receive(REQUESTING);
        receive("{type:assistant,message:{id:m1,content:[{type:tool_use,id:t1,name:Bash,input:{command:'sleep 9'}}]}}");
        receive(ASK);
        mChat.interrupt();
        receive("{type:result,subtype:error_during_execution,is_error:true}");
        ClaudedroidChat.Item tool = mChat.getItems().get(0), permission = mChat.getItems().get(1);
        assertNotNull(tool.output);
        assertTrue(tool.toolError);
        assertEquals(ClaudedroidChat.DENIED, permission.permission);
        assertEquals(ClaudedroidChat.Type.ERROR, last().type);
        assertEquals(1, count(ClaudedroidChat.Type.ERROR)); // "Stopped", without the technical reason
        assertFalse(mChat.isBusy());
        assertFalse(mChat.isWaitingForUser());
    }

    /** What Claude is told about a stopped or refused tool is not what the user reads. */
    @Test
    public void refusalsInTheUsersWords() throws Exception {
        receive(REQUESTING);
        receive("{type:assistant,message:{id:m1,content:[{type:tool_use,id:t1,name:Bash,input:{command:a}},"
            + "{type:tool_use,id:t2,name:Bash,input:{command:b}}]}}");
        receive("{type:user,message:{content:[{type:tool_result,tool_use_id:t1,is_error:true,content:"
            + "\"The user doesn't want to proceed with this tool use. The tool use was rejected. STOP what you are doing\"},"
            + "{type:tool_result,tool_use_id:t2,is_error:true,content:'The user denied this action.'}]}}");
        ClaudedroidChat.Item stopped = mChat.getItems().get(0), denied = mChat.getItems().get(1);
        assertEquals("", stopped.output); // "(it did not finish)"
        assertTrue(stopped.toolError);
        assertEquals(mContext.getString(com.termux.R.string.claudedroid_chat_denied), denied.output);
    }

    /** Claude Code takes a question back (the answer was stopped elsewhere). */
    @Test
    public void questionTakenBack() throws Exception {
        receive(REQUESTING);
        receive(ASK);
        assertTrue(mChat.isWaitingForUser());
        assertNotNull(mChat.findPermission("r1"));
        receive("{type:control_cancel_request,request_id:r1}");
        assertFalse(mChat.isWaitingForUser());
        assertEquals(ClaudedroidChat.DENIED, last().permission);
        receive("{type:control_cancel_request,request_id:other}"); // nothing to do
    }

    /** What it asked before the last message does not count as waiting. */
    @Test
    public void onlyThisAnswerWaits() throws Exception {
        receive(REQUESTING);
        receive(ASK);
        mChat.getItems().add(new ClaudedroidChat.Item(ClaudedroidChat.Type.USER, "go on"));
        assertFalse(mChat.isWaitingForUser());
    }

    @Test
    public void modeFollowsClaudeCode() throws Exception {
        assertEquals("default", mChat.getMode());
        receive("{type:system,subtype:status,status:null,permissionMode:plan}");
        assertEquals("plan", mChat.getMode());
        receive("{type:system,subtype:status,permissionMode:somethingNew}");
        assertEquals("plan", mChat.getMode());
        assertEquals(2, saved().getInt("mode"));

        // The user just changed it: what Claude Code says until it answers is old.
        run();
        mChat.setMode("acceptEdits");
        receive("{type:system,subtype:status,permissionMode:plan}");
        assertEquals("acceptEdits", mChat.getMode());
        JSONObject request = written().get(0);
        assertEquals("set_permission_mode", request.getJSONObject("request").getString("subtype"));
        receive("{type:control_response,response:{subtype:success,request_id:'" + request.getString("request_id") + "'}}");
        receive("{type:system,subtype:status,permissionMode:plan}");
        assertEquals("plan", mChat.getMode());
    }

    @Test
    public void compactingAndRetriesAreTold() throws Exception {
        receive(REQUESTING);
        assertNull(mChat.getActivity());
        receive("{type:system,subtype:api_retry,attempt:2,max_retries:10,error_status:null,error:unknown}");
        String offline = mChat.getActivity();
        assertTrue(offline.contains("2") && offline.contains("10"));
        receive("{type:system,subtype:api_retry,attempt:3,max_retries:10,error_status:529,error:overloaded}");
        assertTrue(mChat.getActivity().contains("529"));
        receive("{type:system,subtype:api_retry,attempt:3,max_retries:10,error_status:401,error:authentication_failed}");
        assertFalse(mChat.getActivity().contains("401"));
        receive("{type:system,subtype:status,status:compacting}");
        assertNotNull(mChat.getActivity());
        receive("{type:system,subtype:compact_boundary,compact_metadata:{trigger:auto,pre_tokens:120000,post_tokens:20000}}");
        assertEquals(ClaudedroidChat.Type.NOTICE, last().type);
        assertTrue(last().text.toString().contains("120k"));
        receive(REQUESTING);
        assertNull(mChat.getActivity());
        receive(RESULT);
        assertNull(mChat.getActivity());
    }

    /** "/clear" starts a new chat; the earlier one stays in the menu, and what was waiting is not lost. */
    @Test
    public void clearCommand() throws Exception {
        assertTrue(ClaudedroidChat.isClear(" /clear "));
        assertFalse(ClaudedroidChat.isClear("/clear the table"));
        receive(REQUESTING);
        receive("{type:assistant,message:{id:m1,content:[{type:text,text:old}]}}");
        receive(RESULT);
        assertTrue(mChat.send("/clear", new ArrayList<>(), new ArrayList<>()));
        assertTrue(mChat.getItems().isEmpty());
        assertEquals(1, mChat.getHistory().size());
        assertEquals("", saved().getString("session_id"));
    }

    /** Claude Code deleted the conversation: a new one gets the last messages, and the one that was sent. */
    @Test
    public void lostSessionStartsOver() throws Exception {
        set(mChat, "mSessionId", "gone");
        mChat.getItems().add(new ClaudedroidChat.Item(ClaudedroidChat.Type.USER, "my name is Ana"));
        mChat.getItems().add(new ClaudedroidChat.Item(ClaudedroidChat.Type.ASSISTANT, "hello Ana"));
        run();
        assertTrue(mChat.send("who am I?", new ArrayList<>(), new ArrayList<>()));
        assertEquals("who am I?", written().get(0).getJSONObject("message").getString("content"));
        receive("{type:result,subtype:error_during_execution,is_error:true,errors:['No conversation found with session ID: gone']}");
        assertEquals("", saved().getString("session_id"));
        assertFalse(mChat.isBusy()); // Claude Code is not installed here: it says so instead of sending it

        run();
        assertTrue(mChat.send("and now?", new ArrayList<>(), new ArrayList<>()));
        String content = written().get(0).getJSONObject("message").getString("content");
        assertTrue(content, content.contains("User: my name is Ana\n\nClaude: hello Ana"));
        assertTrue(content, content.endsWith("\n\nand now?"));
        assertEquals("and now?", last().type == ClaudedroidChat.Type.NOTICE
            ? mChat.getItems().get(mChat.getItems().size() - 2).text.toString() : last().text.toString());
        receive(RESULT);
        assertTrue(mChat.send("bye", new ArrayList<>(), new ArrayList<>())); // only once
        assertEquals("bye", written().get(written().size() - 1).getJSONObject("message").getString("content"));
    }

    /** One bad message (an update, a damaged file) does not take the rest of the chat with it. */
    @Test
    public void damagedMessagesAreSkipped() throws Exception {
        ClaudedroidTheme.writeFile(ClaudedroidProjects.getChatFile(ClaudedroidProjects.GENERAL), "{\"title\":\"x\",\"mode\":77,\"items\":["
            + "{\"type\":\"USER\",\"text\":\"one\"},null,5,{\"type\":\"HOLOGRAM\",\"text\":\"?\"},{\"type\":\"TOOL\",\"tool\":\"Bash\",\"text\":\"ls\"},"
            + "{\"type\":\"ASSISTANT\",\"text\":\"two\"}],\"queue\":[null,{\"text\":\"later\"}]}");
        startApp();
        assertEquals(3, mChat.getItems().size());
        assertNotNull(mChat.getItems().get(1).output); // a tool that was cut is not working any more
        assertEquals("two", last().text.toString());
        assertEquals("plan", mChat.getMode());
        assertEquals(1, mChat.getQueue().size());
    }

    @Test
    public void whatHasMoreToRead() throws Exception {
        assertFalse(permission("{command:'ls',description:'List'}").hasMore());
        assertTrue(permission("{file_path:'/a',content:'text'}").hasMore());
        assertFalse(permission("{file_path:'/a'}").hasMore());
        assertFalse(permission("{x:1,y:2}").hasMore());
        StringBuilder command = new StringBuilder("echo ");
        for (int i = 0; i < 200; i++) command.append("long ");
        assertTrue(permission(new JSONObject().put("command", command.toString()).toString()).hasMore());
    }

    /** From the notification only what is seen whole there can be allowed: also with many short lines. */
    @Test
    public void notificationsOnlyAllowWhatTheyShow() throws Exception {
        permission("{command:'ls'}");
        assertEquals(2, buttons());
        permission(new JSONObject().put("command", "echo 1\necho 2\necho 3\necho 4\necho 5\necho 6\necho 7\necho 8\nrm -rf ~").toString());
        assertEquals(0, buttons());
    }

    private int buttons() {
        android.app.NotificationManager manager = (android.app.NotificationManager) mContext.getSystemService(Context.NOTIFICATION_SERVICE);
        android.app.Notification notification = org.robolectric.Shadows.shadowOf(manager).getNotification(mChat.getStableId(), ClaudedroidNotifications.PERMISSION_ID);
        return notification.actions == null ? 0 : notification.actions.length;
    }

    private ClaudedroidChat.Item permission(String input) throws Exception {
        receive(new JSONObject().put("type", "control_request").put("request_id", "p" + mChat.getItems().size()).put("request",
            new JSONObject().put("subtype", "can_use_tool").put("tool_name", "Some").put("input", new JSONObject(input))).toString());
        return last();
    }

    /** The user's own answer to a question ("Other…"), next to one of its options. */
    @Test
    public void questionsAreAnswered() throws Exception {
        run();
        receive(REQUESTING);
        receive("{type:control_request,request_id:q1,request:{subtype:can_use_tool,tool_name:AskUserQuestion,input:{questions:["
            + "{question:'Color?',options:[{label:Red},{label:Blue}]},{question:'Size?',options:[{label:S},{label:L}]}]}}}");
        ClaudedroidChat.Item question = last();
        assertEquals("Color?", question.text.toString());
        mChat.chooseOption(question, 0, "Green, a dark one");
        assertEquals(ClaudedroidChat.PENDING, question.permission);
        mChat.chooseOption(question, 1, "L");
        assertEquals(ClaudedroidChat.ALLOWED, question.permission);
        JSONObject answer = written().get(0).getJSONObject("response").getJSONObject("response");
        assertEquals("allow", answer.getString("behavior"));
        assertEquals("Green, a dark one", answer.getJSONObject("updatedInput").getJSONObject("answers").getString("Color?"));
        assertEquals("L", answer.getJSONObject("updatedInput").getJSONObject("answers").getString("Size?"));
    }

    /** "Allow everything, always": nothing waits for the user, except a question or a plan. */
    @Test
    public void allowsEverything() throws Exception {
        run();
        receive(REQUESTING);
        receive(ASK);
        assertEquals(ClaudedroidChat.PENDING, last().permission);
        ClaudedroidOptions.setAllowAll(mContext, true); // what was waiting goes on too
        assertEquals(ClaudedroidChat.ALLOWED, last().permission);
        receive(ASK.replace("r1", "r2"));
        List<JSONObject> answers = written();
        assertEquals(2, answers.size());
        JSONObject answer = answers.get(1).getJSONObject("response");
        assertEquals("r2", answer.getString("request_id"));
        assertEquals("allow", answer.getJSONObject("response").getString("behavior"));
        assertEquals("rm x", answer.getJSONObject("response").getJSONObject("updatedInput").getString("command"));

        receive("{type:control_request,request_id:q1,request:{subtype:can_use_tool,tool_name:AskUserQuestion,input:{questions:[{question:'Color?',options:[{label:Red}]}]}}}");
        assertEquals(ClaudedroidChat.PENDING, last().permission);
        receive("{type:control_request,request_id:p1,request:{subtype:can_use_tool,tool_name:ExitPlanMode,input:{plan:'1. Go'}}}");
        assertEquals(ClaudedroidChat.PENDING, last().permission);
        assertEquals(2, written().size());

        ClaudedroidOptions.setAllowAll(mContext, false);
        receive(ASK.replace("r1", "r3"));
        assertEquals(ClaudedroidChat.PENDING, last().permission);
    }

    /** Android kills Claude Code in the middle of an answer: it goes on by itself, but not forever. */
    @Test
    public void goesOnWhenAndroidKillsIt() throws Exception {
        turn("Hi", "Hello");
        for (int i = 0; i < 4; i++) {
            run();
            set(mChat, "mBusy", true);
            mProcess.exit = 137;
            call("onProcessExited", Process.class, mProcess);
        }
        assertEquals(3, count(ClaudedroidChat.Type.NOTICE));
        assertEquals("the fourth time in an hour it stops", ClaudedroidChat.Type.ERROR, last().type);
        run();
        set(mChat, "mBusy", true);
        ClaudedroidOptions.setGoOn(mContext, false);
        call("onProcessExited", Process.class, mProcess); // it ended on its own
        assertEquals(ClaudedroidChat.Type.ERROR, last().type);
        assertEquals(3, count(ClaudedroidChat.Type.NOTICE));
    }

    /** Without Internet it waits for it, and then goes on. */
    @Test
    public void goesOnWhenTheInternetComesBack() throws Exception {
        assertTrue(ClaudedroidChat.isOffline("API Error: Connection refused — a firewall or proxy may be blocking it (ECONNREFUSED)"));
        assertTrue(ClaudedroidChat.isOffline("API Error: Unable to connect to API (ENOTFOUND)"));
        assertFalse(ClaudedroidChat.isOffline("API Error: 529 Overloaded"));
        assertFalse(ClaudedroidChat.isOffline("Invalid API key"));

        String lost = "{\"type\":\"result\",\"subtype\":\"success\",\"is_error\":true,\"result\":\"API Error: Connection refused (ECONNREFUSED)\"}";
        turn("Hi", "Hello");
        run();
        set(mChat, "mBusy", true);
        receive(lost);
        assertTrue("it waits", mChat.isBusy());
        assertEquals(0, count(ClaudedroidChat.Type.ERROR));
        mChat.interrupt();
        assertFalse(mChat.isBusy());
        assertEquals(ClaudedroidChat.Type.ERROR, last().type);

        android.net.ConnectivityManager manager = (android.net.ConnectivityManager) mContext.getSystemService(android.content.Context.CONNECTIVITY_SERVICE);
        android.net.NetworkCapabilities network = org.robolectric.shadows.ShadowNetworkCapabilities.newInstance();
        org.robolectric.Shadows.shadowOf(manager).setNetworkCapabilities(manager.getActiveNetwork(), network);
        set(mChat, "mBusy", true);
        receive(lost);
        checkNetwork();
        assertTrue("still nothing", mChat.isBusy());
        assertEquals(0, count(ClaudedroidChat.Type.NOTICE));
        org.robolectric.Shadows.shadowOf(network).addCapability(android.net.NetworkCapabilities.NET_CAPABILITY_VALIDATED);
        checkNetwork();
        assertEquals(1, count(ClaudedroidChat.Type.NOTICE));
        ClaudedroidOptions.setGoOn(mContext, false);
        set(mChat, "mBusy", true);
        receive(lost);
        assertFalse("it was turned off", mChat.isBusy());
    }

    /** The web page: only what changed, and the dots while Claude thinks. */
    @Test
    public void webPageState() throws Exception {
        JSONObject state = ClaudedroidWebState.state(mContext, mChat, -1);
        assertFalse(state.getBoolean("typing"));
        receive(REQUESTING);
        assertTrue(ClaudedroidWebState.state(mContext, mChat, -1).getBoolean("typing"));
        long before = mChat.getVersion();
        receive(ASK);
        state = ClaudedroidWebState.state(mContext, mChat, before);
        assertFalse(state.getBoolean("typing")); // it waits for the user
        assertEquals(1, state.getJSONObject("items").length());
        assertEquals(0, ClaudedroidWebState.state(mContext, mChat, mChat.getVersion()).getJSONObject("items").length());
        mChat.sendOrQueue("later", new ArrayList<>(), new ArrayList<>());
        assertEquals(new JSONArray().put("later").toString(), ClaudedroidWebState.state(mContext, mChat, -1).getJSONArray("queue").toString());
        assertEquals(0, state.getInt("tasks"));
    }

    /** Claude's task list, one task at a time, and what comes back after closing the app. */
    @Test
    public void taskList() throws Exception {
        ClaudedroidTodos todos = new ClaudedroidTodos();
        assertTrue(todos.apply("TaskCreate", "call1", new JSONObject().put("subject", "Uno").put("activeForm", "Haciendo uno")));
        assertTrue(todos.apply("TaskCreate", "call2", new JSONObject().put("subject", "Dos")));
        todos.created("call2", new JSONObject().put("id", "9"));
        todos.created("otra", new JSONObject().put("id", "7")); // of nobody
        assertTrue(todos.apply("TaskUpdate", "", new JSONObject().put("taskId", "9").put("status", "in_progress")));
        assertTrue(todos.apply("TaskUpdate", "", new JSONObject().put("taskId", "1").put("status", "deleted")));
        ClaudedroidTodos back = new ClaudedroidTodos();
        back.load(todos.toJson());
        assertEquals(1, back.list().size());
        assertEquals("Dos", back.list().get(0).text);
        assertTrue(back.list().get(0).running());
        assertTrue(back.apply("TodoWrite", "", new JSONObject("{\"todos\":[{\"content\":\"A\",\"status\":\"completed\"},null]}")));
        assertEquals(1, back.list().size());
        assertTrue(back.list().get(0).done());
        assertTrue(!back.apply("TodoWrite", "", new JSONObject()) && !back.apply("Bash", "", new JSONObject()));
    }

    /** v4.2: messages with a star, found from any chat. */
    @Test
    public void starredMessagesAreFoundInEveryChat() throws Exception {
        turn("uno", "dos");
        turn("tres", "cuatro");
        ClaudedroidChat.Item question = mChat.getItems().get(0), answer = last();
        mChat.setStarred(answer, true);
        mChat.setStarred(question, true);
        assertTrue(question.starred > answer.starred); // also in the same millisecond

        List<ClaudedroidChats.Star> stars = mChat.getStarred();
        assertEquals(2, stars.size());
        assertEquals("uno", stars.get(0).text); // the last one marked goes first
        assertTrue(stars.get(0).mine);
        assertEquals("cuatro", stars.get(1).text);
        assertFalse(stars.get(1).mine);

        startApp(); // they are saved with the chat
        assertEquals(2, mChat.getStarred().size());
        long at = mChat.getStarred().get(1).at;
        assertEquals("cuatro", mChat.findStarred(at).text.toString());

        mChat.newChat(ClaudedroidProjects.GENERAL);
        mChat = ClaudedroidChat.get(mContext);
        assertTrue(mChat.getItems().isEmpty());
        stars = mChat.getStarred(); // from a chat that is not on screen
        assertEquals(2, stars.size());
        assertNull(mChat.openChat(stars.get(1).chat));
        mChat = ClaudedroidChat.get(mContext);
        assertEquals("cuatro", mChat.findStarred(at).text.toString());

        assertTrue(mChat.duplicate(last())); // a copy does not list them twice
        mChat = ClaudedroidChat.get(mContext);
        assertEquals(2, mChat.getStarred().size());
        assertNull(mChat.findStarred(at));
    }

    @Test
    public void aStarKeepsAnOldMessage() throws Exception {
        List<ClaudedroidChat.Item> items = new ArrayList<>();
        for (int i = 0; i < 1010; i++) items.add(new ClaudedroidChat.Item(ClaudedroidChat.Type.ASSISTANT, "n" + i));
        items.get(2).starred = 5;
        List<ClaudedroidChat.Item> read = ClaudedroidChatItems.read(ClaudedroidChatItems.toJson(items));
        assertEquals(1001, read.size());
        assertEquals("n2", read.get(0).text.toString());
        assertEquals(5, read.get(0).starred);
        assertEquals("n10", read.get(1).text.toString());
        assertEquals(0, read.get(1).starred);
    }
}
