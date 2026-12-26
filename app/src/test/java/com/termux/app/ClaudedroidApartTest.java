package com.termux.app;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNotSame;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import android.app.Notification;
import android.app.NotificationManager;
import android.content.Context;
import android.os.Looper;
import android.service.notification.StatusBarNotification;

import org.json.JSONObject;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.Shadows;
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

/** v3.9: a chat that is working goes on by itself while another one is on screen. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28, application = android.app.Application.class)
public class ClaudedroidApartTest {

    private final Context mContext = RuntimeEnvironment.getApplication();
    private final List<ClaudedroidChat> mShown = new ArrayList<>();

    private static final class FakeProcess extends Process {
        final ByteArrayOutputStream stdin = new ByteArrayOutputStream();
        boolean ended;
        @Override public OutputStream getOutputStream() { return stdin; }
        @Override public InputStream getInputStream() { return new ByteArrayInputStream(new byte[0]); }
        @Override public InputStream getErrorStream() { return new ByteArrayInputStream(new byte[0]); }
        @Override public int waitFor() { return 0; }
        @Override public int exitValue() { return 0; }
        @Override public void destroy() { ended = true; }
    }

    private final ClaudedroidChat.Listener mScreen = new ClaudedroidChat.Listener() {
        @Override public void onItemAdded(ClaudedroidChat.Item item) {}
        @Override public void onItemChanged(ClaudedroidChat.Item item) {}
        @Override public void onBusyChanged(boolean busy) {}
        @Override public void onCleared(ClaudedroidChat chat) { mShown.add(chat); }
        @Override public void onModelsChanged() {}
    };

    @Before
    public void setUp() throws Exception {
        forgetAll();
        for (ClaudedroidProjects.Project project : ClaudedroidProjects.list(mContext)) {
            ClaudedroidProjects.getChatFile(project.id).delete();
            ClaudedroidProjects.deleteHistory(project.id);
        }
        ClaudedroidProjects.setCurrent(mContext, ClaudedroidProjects.GENERAL);
    }

    @After
    public void forgetAll() throws Exception {
        ((List<?>) field("sApart").get(null)).clear();
        field("sInstance").set(null, null);
        field("sRestoring").set(null, false);
        ClaudedroidChats.flush();
    }

    private static Field field(String name) throws Exception {
        Field field = ClaudedroidChat.class.getDeclaredField(name);
        field.setAccessible(true);
        return field;
    }

    private static void receive(ClaudedroidChat chat, String json) throws Exception {
        Method method = ClaudedroidChat.class.getDeclaredMethod("handle", JSONObject.class);
        method.setAccessible(true);
        method.invoke(chat, new JSONObject(json));
    }

    private ClaudedroidChat front() {
        return ClaudedroidChat.get(mContext);
    }

    /** Claude Code runs for this chat, and gets a message. */
    private static FakeProcess ask(ClaudedroidChat chat, String text) throws Exception {
        FakeProcess process = new FakeProcess();
        field("mProcess").set(chat, process);
        field("mStdin").set(chat, process.stdin);
        assertTrue(chat.send(text, new ArrayList<>(), new ArrayList<>()));
        return process;
    }

    private static void answer(ClaudedroidChat chat, String text) throws Exception {
        receive(chat, "{type:assistant,uuid:u,message:{id:'m-" + text + "',content:[{type:text,text:'" + text + "'}]}}");
        receive(chat, "{type:result,subtype:success,result:ok}");
    }

    private static String written(ClaudedroidChat chat, FakeProcess process) throws Exception {
        ((ExecutorService) field("mWriter").get(chat)).submit(() -> {}).get(10, TimeUnit.SECONDS);
        return process.stdin.toString("UTF-8");
    }

    private static String texts(ClaudedroidChat chat) {
        StringBuilder texts = new StringBuilder();
        for (ClaudedroidChat.Item item : chat.getItems()) texts.append(item.text).append('|');
        return texts.toString();
    }

    private static List<String> titles(List<ClaudedroidChats.Saved> chats) {
        List<String> titles = new ArrayList<>();
        for (ClaudedroidChats.Saved chat : chats) titles.add(chat.title);
        return titles;
    }

    private ClaudedroidChats.Saved listed(String title) {
        for (ClaudedroidProjects.Project project : ClaudedroidProjects.list(mContext))
            for (boolean archived : new boolean[]{false, true})
                for (ClaudedroidChats.Saved chat : front().getChats(project.id, archived)) if (chat.title.equals(title)) return chat;
        return null;
    }

    private static void waitFor(long seconds) {
        Shadows.shadowOf(Looper.getMainLooper()).idleFor(seconds, TimeUnit.SECONDS);
    }

    private ClaudedroidProjects.Project project(String name) {
        for (ClaudedroidProjects.Project project : ClaudedroidProjects.list(mContext)) if (project.name.equals(name)) return project;
        return ClaudedroidProjects.create(mContext, name);
    }

    private StatusBarNotification notification(ClaudedroidChat chat) {
        NotificationManager manager = (NotificationManager) mContext.getSystemService(Context.NOTIFICATION_SERVICE);
        for (StatusBarNotification one : manager.getActiveNotifications())
            if (chat.getStableId() != null && chat.getStableId().equals(one.getTag())) return one;
        return null;
    }

    @Test
    public void newChatWhileClaudeAnswers() throws Exception {
        ClaudedroidChat first = front();
        first.setListener(mScreen);
        FakeProcess process = ask(first, "uno");

        ClaudedroidChat second = first.clear();
        assertNotSame(first, second);
        assertSame(second, front());
        assertEquals(1, mShown.size());
        assertSame("the screen is told which chat it shows now", second, mShown.get(0));
        assertTrue(second.getItems().isEmpty());
        assertFalse("Claude goes on", process.ended);
        assertTrue(first.isBusy());
        assertEquals(1, ClaudedroidChat.getApart().size());
        assertEquals(ClaudedroidChat.Doing.WORKING, ClaudedroidChat.doing(listed("uno")));

        answer(first, "listo");
        assertTrue(ClaudedroidChat.getApart().isEmpty());
        StatusBarNotification notified = notification(first);
        assertNotNull("the answer is notified", notified);
        assertEquals("listo", notified.getNotification().extras.getString(Notification.EXTRA_TEXT));
        assertEquals("uno", notified.getNotification().extras.getString(Notification.EXTRA_SUB_TEXT));

        waitFor(10);
        assertFalse("Claude can go on by itself for a moment", process.ended);
        waitFor(40);
        assertTrue(process.ended || field("mProcess").get(first) == null);
        ClaudedroidChats.Saved kept = listed("uno");
        assertTrue(kept.original.contains("listo"));
        assertNull(second.openChat(kept));
        assertTrue(texts(front()).startsWith("uno|listo|"));
        assertNull("opening it takes its notification away", notification(front()));
    }

    @Test
    public void backToTheChatThatWorks() throws Exception {
        ClaudedroidChat first = front();
        FakeProcess process = ask(first, "uno");
        ClaudedroidChat second = first.clear();
        ask(second, "dos");
        assertEquals(2, ClaudedroidChat.countBusy());

        assertNull(second.openChat(listed("uno")));
        assertSame("the same one, not its file", first, front());
        assertFalse(process.ended);
        assertTrue(second.isBusy());
        assertEquals(ClaudedroidChat.Doing.WORKING, ClaudedroidChat.doing(listed("dos")));
        answer(first, "listo");
        answer(second, "hecho");
        waitFor(60);
        assertEquals(2, front().getChats(ClaudedroidProjects.GENERAL, false).size());
        assertTrue(listed("uno").original.contains("listo"));
        assertTrue(listed("dos").original.contains("hecho"));
    }

    @Test
    public void anotherProjectWhileClaudeAnswers() throws Exception {
        ClaudedroidProjects.Project other = project("Otro");
        ClaudedroidChat first = front();
        FakeProcess process = ask(first, "uno");
        first.switchProject(other);
        ClaudedroidChat second = front();
        assertNotSame(first, second);
        assertEquals(other.id, second.getProject().id);
        assertTrue("no copies: it is still the open one of its project", ClaudedroidChats.getHistory(ClaudedroidProjects.GENERAL).isEmpty());
        receive(first, "{type:assistant,uuid:u,message:{id:m1,content:[{type:text,text:'a medias'}]}}");

        second.switchProject(first.getProject());
        assertSame(first, front());
        assertFalse(process.ended);
        assertEquals("uno|a medias|", texts(front()));
        assertEquals(ClaudedroidProjects.GENERAL, ClaudedroidProjects.current(mContext).id);
    }

    @Test
    public void onlyAFewAtOnce() throws Exception {
        int max = ClaudedroidChat.maxWorking(mContext);
        for (int i = 0; i < max; i++) {
            ask(front(), "chat " + i);
            front().clear();
        }
        assertTrue(front().isFull());
        FakeProcess process = new FakeProcess();
        field("mProcess").set(front(), process);
        field("mStdin").set(front(), process.stdin);
        assertFalse(front().send("uno más", new ArrayList<>(), new ArrayList<>()));
        assertTrue("the message stays, with the reason", texts(front()).startsWith("uno más|" + ClaudedroidChat.fullText(mContext)));
        assertEquals("", written(front(), process));

        answer(ClaudedroidChat.getApart().get(0), "listo");
        assertFalse(front().isFull());
        assertTrue(front().send("ahora sí", new ArrayList<>(), new ArrayList<>()));
    }

    @Test
    public void whatWaitedIsSentApart() throws Exception {
        ClaudedroidChat first = front();
        FakeProcess process = ask(first, "uno");
        first.sendOrQueue("dos", new ArrayList<>(), new ArrayList<>());
        first.clear();
        answer(first, "listo");
        waitFor(60);
        assertTrue("it went on with the message that waited", first.isBusy());
        assertTrue(written(first, process).contains("dos"));
        assertEquals(1, ClaudedroidChat.getApart().size());
    }

    /** "/clear" typed while Claude answered, and then the chat was left. */
    @Test
    public void clearThatWaitedInAChatApart() throws Exception {
        ClaudedroidChat first = front();
        ask(first, "uno");
        first.sendOrQueue("/clear", new ArrayList<>(), new ArrayList<>());
        ClaudedroidChat second = first.clear();
        ask(second, "dos");
        answer(first, "listo");
        assertSame("what is on screen does not change", second, front());
        waitFor(60);
        assertTrue(listed("uno").original.contains("listo"));
        assertEquals(2, front().getChats(ClaudedroidProjects.GENERAL, false).size());
    }

    @Test
    public void permissionOfAChatApart() throws Exception {
        ClaudedroidChat first = front();
        first.setListener(mScreen);
        FakeProcess process = ask(first, "uno");
        ClaudedroidChat second = first.clear();
        receive(first, "{type:control_request,request_id:r1,request:{subtype:can_use_tool,tool_name:Bash,input:{command:'ls'}}}");
        assertEquals(ClaudedroidChat.Doing.WAITING, ClaudedroidChat.doing(listed("uno")));
        assertNotNull(notification(first));
        assertNull(notification(second));
        JSONObject web = ClaudedroidWebState.state(mContext, second, -1);
        assertTrue(web.getJSONArray("others").getJSONObject(0).getBoolean("waiting"));

        ClaudedroidChat.answerAny("r1", true);
        assertTrue(written(first, process).contains("\"behavior\":\"allow\""));
        assertEquals(ClaudedroidChat.Doing.WORKING, first.getDoing());
        assertNull(notification(first));
    }

    /** A window with the whole command was open when the chat on screen changed. */
    @Test
    public void lateAnswerGoesToItsChat() throws Exception {
        ClaudedroidChat first = front();
        FakeProcess process = ask(first, "uno");
        receive(first, "{type:control_request,request_id:r1,request:{subtype:can_use_tool,tool_name:Bash,input:{command:'ls'}}}");
        ClaudedroidChat.Item permission = first.findPermission("r1");
        ClaudedroidChat second = first.clear();
        second.answerPermission(permission, true);
        assertTrue(written(first, process).contains("\"behavior\":\"allow\""));
    }

    @Test
    public void menuChangesReachTheChatApart() throws Exception {
        ClaudedroidChat first = front();
        ask(first, "uno");
        ClaudedroidChat second = first.clear();
        ask(second, "dos");
        second.rename(listed("uno"), "Con nombre");
        assertTrue(second.setPinned(listed("Con nombre"), true));
        assertFalse("not while Claude answers in it", second.delete(listed("Con nombre")));
        assertFalse(second.setArchived(listed("Con nombre"), true));
        answer(first, "listo"); // it saves itself: nothing of that is lost
        waitFor(60);
        ClaudedroidChats.Saved kept = listed("Con nombre");
        assertTrue(kept.pinned);
        assertTrue(kept.original.contains("listo"));
        assertTrue(second.setArchived(kept, true));
        assertTrue(listed("Con nombre").archived);
        assertTrue(second.delete(listed("Con nombre")));
        assertNull(listed("Con nombre"));
    }

    /** What runs in the background no longer ends when the chat is left; archiving it does end it. */
    @Test
    public void commandsGoOnApart() throws Exception {
        ClaudedroidChat first = front();
        FakeProcess process = ask(first, "uno");
        receive(first, "{type:system,subtype:background_tasks_changed,tasks:[{task_id:t1,task_type:local_bash,description:servidor}]}");
        answer(first, "listo");
        assertTrue(first.hasTasks());
        ClaudedroidChat second = first.clear();
        assertFalse(process.ended);
        assertTrue(ClaudedroidChat.hasAnyTasks());
        assertFalse(second.hasTasks());
        assertEquals(1, ClaudedroidChat.getAllTasks().size());
        assertTrue(second.setArchived(listed("uno"), true));
        assertFalse(ClaudedroidChat.isAnyWorking());
        assertTrue(listed("uno").archived);
    }

    @Test
    public void replyFromANotificationOfAClosedChat() throws Exception {
        ClaudedroidChat first = front();
        ask(first, "uno");
        ClaudedroidChat second = first.clear();
        ask(second, "dos");
        answer(first, "listo");
        String id = first.getStableId();
        waitFor(60);
        assertTrue("it is only a file now", ClaudedroidChat.getApart().isEmpty());

        ClaudedroidChat found = ClaudedroidChat.find(mContext, ClaudedroidProjects.GENERAL, id);
        assertNotSame(first, found);
        assertTrue(texts(found).startsWith("uno|listo|"));
        assertSame(second, front());
        ask(found, "y ahora");
        answer(found, "también");
        waitFor(60);
        assertTrue(listed("uno").original.contains("también"));
        assertNull(ClaudedroidChat.find(mContext, ClaudedroidProjects.GENERAL, "borrado"));
    }

    @Test
    public void restoringWaitsForAllOfThem() throws Exception {
        ClaudedroidChat first = front();
        ask(first, "uno");
        ClaudedroidChat second = first.clear();
        assertFalse(ClaudedroidChat.stopToRestore(mContext));
        answer(first, "listo");
        assertTrue(ClaudedroidChat.stopToRestore(mContext));
        assertTrue(listed("uno").original.contains("listo"));

        // The copy brings another chat: what was open does not write over it.
        File open = ClaudedroidProjects.getChatFile(ClaudedroidProjects.GENERAL);
        ClaudedroidTheme.writeFile(open, "{title:restaurado,date:5,items:[{type:USER,text:restaurado}]}");
        second.setMode("plan");
        assertEquals("busy", second.openChat(listed("uno")));
        ClaudedroidChat.reload(mContext);
        assertEquals("restaurado|", texts(front()));
        assertFalse(ClaudedroidChat.isRestoring());
    }

    @Test
    public void projectRemovedWithAChatApart() throws Exception {
        ClaudedroidProjects.Project other = project("Otro");
        front().switchProject(other);
        ClaudedroidChat first = front();
        ask(first, "uno");
        first.switchProject(ClaudedroidProjects.general(mContext));
        assertFalse(ClaudedroidChat.leaveProject(mContext, other.id, ClaudedroidProjects.general(mContext)));
        answer(first, "listo");
        assertTrue(ClaudedroidChat.leaveProject(mContext, other.id, ClaudedroidProjects.general(mContext)));
        waitFor(60);
        assertNull(field("mProcess").get(first));
    }

    /** The web page asks for what is new: the chat that comes back on screen is drawn whole. */
    @Test
    public void webPageFollowsTheChatOnScreen() throws Exception {
        ClaudedroidChat first = front();
        ask(first, "uno");
        long before = ClaudedroidChat.getVersion();
        ClaudedroidChat second = first.clear();
        long shown = ClaudedroidChat.getVersion();
        assertTrue(shown > before);
        receive(first, "{type:assistant,uuid:u,message:{id:m1,content:[{type:text,text:'a medias'}]}}");
        assertNull(second.openChat(listed("uno")));
        JSONObject state = ClaudedroidWebState.state(mContext, front(), shown);
        assertEquals(state.getJSONArray("ids").length(), state.getJSONObject("items").length());
    }
}
