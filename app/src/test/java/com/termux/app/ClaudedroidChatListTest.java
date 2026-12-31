package com.termux.app;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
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

import java.io.File;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;

/** v3.6: the side menu's chats, moved by the user, archived and searched. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28, application = android.app.Application.class)
public class ClaudedroidChatListTest {

    private static final String GENERAL = ClaudedroidProjects.GENERAL;

    private final Context mContext = RuntimeEnvironment.getApplication();
    private ClaudedroidChat mChat;

    @Before
    public void setUp() throws Exception {
        ClaudedroidChats.flush();
        ClaudedroidProjects.getChatFile(GENERAL).delete(); // of an earlier test
        ClaudedroidProjects.deleteHistory(GENERAL);
        startApp();
    }

    private void startApp() throws Exception {
        ClaudedroidChats.flush();
        Field instance = ClaudedroidChat.class.getDeclaredField("sInstance");
        instance.setAccessible(true);
        instance.set(null, null);
        mChat = ClaudedroidChat.get(mContext);
    }

    private static void save(String file, String title, long date) throws Exception {
        File directory = ClaudedroidProjects.getHistoryDirectory(GENERAL);
        directory.mkdirs();
        ClaudedroidTheme.writeFile(new File(directory, file + ".json"), new JSONObject()
            .put("title", title).put("renamed", true).put("date", date)
            .put("items", new JSONArray().put(new JSONObject().put("type", "USER").put("text", "about " + title))).toString());
    }

    private static void saveABC() throws Exception {
        save("1", "a", 1000);
        save("2", "b", 2000);
        save("3", "c", 3000);
    }

    private String titles(boolean archived) {
        List<String> titles = new ArrayList<>();
        for (ClaudedroidChats.Saved chat : mChat.getChats(GENERAL, archived)) titles.add(chat.title);
        return String.join(" ", titles);
    }

    private ClaudedroidChats.Saved chat(String title) {
        for (boolean archived : new boolean[]{false, true})
            for (ClaudedroidChats.Saved chat : mChat.getChats(GENERAL, archived)) if (chat.title.equals(title)) return chat;
        throw new AssertionError("There is no " + title);
    }

    /** A message in the open chat. Claude Code is not installed here: it only counts as sent. */
    private void send() throws Exception {
        assertFalse(mChat.send("hello", new ArrayList<>(), new ArrayList<>()));
    }

    private void receive(String json) throws Exception {
        Method method = ClaudedroidChat.class.getDeclaredMethod("handle", JSONObject.class);
        method.setAccessible(true);
        method.invoke(mChat, new JSONObject(json));
    }

    /** v3.7: the pinned ones go first, move among themselves and are never archived to make room. */
    @Test
    public void pinnedChatsGoFirst() throws Exception {
        saveABC();
        assertTrue(mChat.setPinned(chat("a"), true));
        assertEquals("a c b", titles(false));
        assertFalse(mChat.move(chat("a"), false)); // the only pinned one
        assertFalse(mChat.move(chat("c"), true)); // the first of the others
        assertTrue(mChat.setPinned(chat("b"), true));
        assertEquals("b a c", titles(false));
        assertTrue(mChat.move(chat("a"), true));
        assertEquals("a b c", titles(false));

        // The open one too, wherever it goes after.
        assertNull(mChat.openChat(chat("c")));
        assertTrue(mChat.setPinned(chat("c"), true));
        startApp();
        assertEquals(3, mChat.getPinned().size());
        mChat.clear();
        for (int i = 10; i < 70; i++) save(String.valueOf(i), "n" + i, 5000 + i);
        send();
        mChat.clear();
        assertEquals(3, mChat.getPinned().size());
        assertTrue(mChat.countArchived() > 0);

        assertTrue(mChat.setPinned(chat("a"), false));
        assertFalse(chat("a").pinned);
        // Archived, it is not pinned any more, nor when it is back.
        assertTrue(mChat.setArchived(chat("b"), true));
        assertTrue(mChat.setArchived(chat("b"), false));
        assertFalse(chat("b").pinned);
        assertEquals("c", mChat.getPinned().get(0).title);
    }

    @Test
    public void chatsAreMoved() throws Exception {
        saveABC();
        assertEquals("c b a", titles(false));
        assertTrue(mChat.move(chat("a"), true));
        assertEquals("c a b", titles(false));
        assertTrue(mChat.move(chat("a"), true));
        assertEquals("a c b", titles(false));
        assertFalse(mChat.move(chat("a"), true)); // it is the first
        assertFalse(mChat.move(chat("b"), false)); // and the last
        assertTrue(mChat.move(chat("a"), false));
        startApp();
        assertEquals("c a b", titles(false));

        // Opening a chat does not move it; the open one can be moved too, and it keeps its place when it is left.
        assertNull(mChat.openChat(chat("b")));
        assertTrue(mChat.isOpen(chat("b")));
        assertEquals("c a b", titles(false));
        assertTrue(mChat.move(chat("b"), true));
        assertEquals("c b a", titles(false));
        startApp();
        assertEquals("c b a", titles(false));
        mChat.clear();
        assertEquals("c b a", titles(false));

        // A message takes it to the top, as always.
        assertNull(mChat.openChat(chat("a")));
        send();
        assertEquals("a c b", titles(false));
        assertTrue(mChat.move(chat("c"), true));
        assertEquals("c a b", titles(false));
    }

    /** Chats with the same date (restored, imported): each tap still moves one place. */
    @Test
    public void equalDatesMoveOnePlace() throws Exception {
        for (int i = 1; i <= 4; i++) save(String.valueOf(i), "x" + i, 5000);
        List<ClaudedroidChats.Saved> chats = mChat.getChats(GENERAL, false);
        assertTrue(mChat.move(chats.get(3), true));
        assertEquals(chats.get(0).title + " " + chats.get(1).title + " " + chats.get(3).title + " " + chats.get(2).title, titles(false));
        assertTrue(mChat.move(chats.get(0), false));
        assertEquals(chats.get(1).title + " " + chats.get(0).title + " " + chats.get(3).title + " " + chats.get(2).title, titles(false));
    }

    @Test
    public void chatsAreArchived() throws Exception {
        saveABC();
        assertTrue(mChat.setArchived(chat("b"), true));
        assertEquals("c a", titles(false));
        assertEquals("b", titles(true));
        assertEquals(1, mChat.countArchived());

        // Opened only to read it, it goes back with the archived ones.
        assertNull(mChat.openChat(chat("b")));
        assertEquals("c a", titles(false));
        assertEquals("b", titles(true));
        assertEquals(1, mChat.countArchived());
        startApp();
        assertEquals("b", titles(true));
        mChat.clear();
        assertEquals("c a", titles(false));
        assertEquals("b", titles(true));

        // With a message, it is in use again.
        assertNull(mChat.openChat(chat("b")));
        send();
        assertEquals("b c a", titles(false));
        assertEquals("", titles(true));
        assertEquals(0, mChat.countArchived());

        // The open one leaves the screen, but not in the middle of an answer.
        receive("{type:system,subtype:status,status:requesting}");
        assertFalse(mChat.setArchived(chat("b"), true));
        assertEquals("b c a", titles(false));
        receive("{type:result,subtype:success,result:ok}");
        assertTrue(mChat.setArchived(chat("b"), true));
        assertTrue(mChat.getItems().isEmpty());
        assertEquals("c a", titles(false));
        assertEquals("b", titles(true));

        // Back in the list, where it is seen.
        assertTrue(mChat.setArchived(chat("a"), true));
        assertTrue(mChat.setArchived(chat("a"), false));
        assertEquals("a c", titles(false));

        // An archived one can be deleted, and all of them with the rest.
        assertTrue(mChat.delete(chat("b")));
        assertEquals("", titles(true));
        assertTrue(mChat.setArchived(chat("a"), true));
        assertTrue(mChat.deleteAllChats());
        assertEquals("", titles(false) + titles(true));
    }

    @Test
    public void deletedChatsWaitInTheTrashAndComeBack() throws Exception {
        saveABC();
        assertEquals(0, mChat.countTrash());
        assertTrue(mChat.delete(chat("b"))); // to the trash, not gone
        assertEquals("c a", titles(false));
        assertEquals(1, mChat.countTrash());
        ClaudedroidChats.Saved trashed = mChat.getTrashChats().get(0);
        assertEquals("b", trashed.title);
        assertTrue("it remembers when it was deleted", trashed.deleted > 0);

        assertTrue(mChat.restoreFromTrash(trashed)); // back among the others
        assertEquals(0, mChat.countTrash());
        assertEquals("c b a", titles(false));

        assertTrue(mChat.delete(chat("b")));
        assertTrue(mChat.deleteForever(mChat.getTrashChats().get(0)));
        assertEquals("gone for good", 0, mChat.countTrash());
    }

    @Test
    public void oldTrashIsRemovedByItself() throws Exception {
        File trash = ClaudedroidProjects.getTrashDirectory(GENERAL);
        //noinspection ResultOfMethodCallIgnored
        trash.mkdirs();
        long day = 24L * 60 * 60 * 1000;
        for (Object[] one : new Object[][]{{"9", "old", System.currentTimeMillis() - 40 * day}, {"10", "recent", System.currentTimeMillis() - 2 * day}})
            ClaudedroidTheme.writeFile(new File(trash, one[0] + ".json"), new JSONObject().put("title", one[1]).put("deleted", one[2])
                .put("items", new JSONArray().put(new JSONObject().put("type", "USER").put("text", "x"))).toString());
        assertEquals(2, mChat.countTrash());
        ClaudedroidChats.purgeTrash(mContext);
        assertEquals(1, mChat.countTrash());
        assertEquals("recent", mChat.getTrashChats().get(0).title);
    }

    /** The list keeps the newest 50; the others are archived, not lost. */
    @Test
    public void oldChatsAreArchived() throws Exception {
        for (int i = 1; i <= 52; i++) save(String.valueOf(i), "n" + i, i * 1000);
        assertNull(mChat.openChat(chat("n30")));
        mChat.clear();
        assertEquals("n2 n1", titles(true));
        assertEquals(50, mChat.getChats(GENERAL, false).size());
        assertNull(mChat.openChat(chat("n1")));
        mChat.clear();
        assertEquals("n2 n1", titles(true));
        assertTrue(mChat.setArchived(chat("n1"), false)); // it stays: it goes before the others
        assertNull(mChat.openChat(chat("n30")));
        mChat.clear();
        assertTrue(titles(false).startsWith("n1 n52 n51 "));
        assertEquals("n3 n2", titles(true));
    }

    @Test
    public void renamedInItsPlace() throws Exception {
        saveABC();
        mChat.rename(chat("b"), " B ");
        assertEquals("c B a", titles(false));
        assertNull(mChat.openChat(chat("a")));
        mChat.rename(chat("a"), "A");
        assertEquals("c B A", titles(false));
        assertTrue(mChat.export(chat("A")).startsWith("# A\n"));
        assertTrue(mChat.export(chat("B")).startsWith("# B\n"));
    }

    /** The words are searched as they are read, without Markdown's marks. */
    @Test
    public void searchIgnoresMarkdown() {
        assertEquals("Elegiste verde oscuro con rm -rf y más", ClaudedroidText.searchable("Elegiste **verde\noscuro** con `rm -rf` y ~~más~~"));
        assertEquals("Título Cita 5 # 3", ClaudedroidText.searchable("## Título\n> Cita\n5 # 3"));
        assertEquals("2 3 a_b", ClaudedroidText.searchable("2 * 3 a_b"));
        ClaudedroidChats.Saved chat = new ClaudedroidChats.Saved(GENERAL, new File("x"), "t", 1, 1, false, false, "t\nElegiste **verde oscuro**.", false);
        for (String query : new String[]{"elegiste verde", "ELEGISTE **verde", "oscuro."})
            assertTrue(query, chat.contains(ClaudedroidText.fold(ClaudedroidText.searchable(query))));
        assertFalse(chat.contains("rojo"));
    }

    /** The web page: the chats in the same order, without the archived ones. */
    @Test
    public void webPageList() throws Exception {
        saveABC();
        mChat.setArchived(chat("c"), true);
        mChat.move(chat("a"), true);
        assertNull(mChat.openChat(chat("b")));
        JSONArray chats = ClaudedroidWebState.chats(mContext, mChat, "").getJSONArray("projects").getJSONObject(0).getJSONArray("chats");
        assertEquals(2, chats.length());
        assertEquals("a", chats.getJSONObject(0).getString("title"));
        assertFalse(chats.getJSONObject(0).getBoolean("open"));
        assertEquals("open", chats.getJSONObject(1).getString("key"));
        assertNull(mChat.openChat(GENERAL, chats.getJSONObject(0).getString("key")));
        assertTrue(mChat.isOpen(chat("a")));
    }
}
