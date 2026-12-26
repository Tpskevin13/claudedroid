package com.termux.app;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

import android.app.Dialog;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Looper;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.TextView;

import com.termux.R;
import com.termux.shared.termux.TermuxConstants;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.After;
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
import org.robolectric.shadows.ShadowDialog;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** v3.7: icons on the home screen that open a chat or a project, and what another app shares. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28, application = android.app.Application.class)
public class ClaudedroidShareTest {

    private static final String GENERAL = ClaudedroidProjects.GENERAL;

    @Rule public final TemporaryFolder mFolder = new TemporaryFolder();
    private final Context mContext = RuntimeEnvironment.getApplication();
    private final File mInstalled = new File(TermuxConstants.TERMUX_HOME_DIR_PATH, ".claudedroid/installed");
    private boolean mWasInstalled;
    private ClaudedroidChat mChat;

    @Before
    public void setUp() throws Exception {
        clean();
        startApp();
        mWasInstalled = mInstalled.exists();
    }

    @After
    public void clean() {
        ClaudedroidChats.flush();
        ClaudedroidProjects.getChatFile(GENERAL).delete();
        ClaudedroidProjects.deleteHistory(GENERAL);
        mContext.getSharedPreferences("claudedroid_draft", Context.MODE_PRIVATE).edit().clear().commit();
        if (!mWasInstalled) mInstalled.delete();
    }

    private void startApp() throws Exception {
        ClaudedroidChats.flush();
        Field instance = ClaudedroidChat.class.getDeclaredField("sInstance");
        instance.setAccessible(true);
        instance.set(null, null);
        mChat = ClaudedroidChat.get(mContext);
    }

    private static void save(String file, String title) {
        File directory = ClaudedroidProjects.getHistoryDirectory(GENERAL);
        directory.mkdirs();
        try {
            ClaudedroidTheme.writeFile(new File(directory, file + ".json"), new JSONObject()
                .put("title", title).put("renamed", true).put("date", Long.parseLong(file))
                .put("items", new JSONArray().put(new JSONObject().put("type", "USER").put("text", "about " + title))).toString());
        } catch (Exception e) {
            throw new AssertionError(e);
        }
    }

    private ClaudedroidChats.Saved chat(String title) {
        for (ClaudedroidChats.Saved chat : mChat.getChats(GENERAL, false)) if (chat.title.equals(title)) return chat;
        throw new AssertionError("There is no " + title);
    }

    // ---------------------------------------------------------------- icons

    @Test
    public void anIconFindsItsChatWhereverItGoes() throws Exception {
        save("1000", "a");
        save("2000", "b");
        String a = mChat.shortcutOf(chat("a"));
        assertNotNull(a);
        assertEquals(a, mChat.shortcutOf(chat("a"))); // always the same one
        assertFalse(mChat.isShortcut(GENERAL, a));

        assertNull(mChat.openShortcut(GENERAL, a));
        assertEquals("a", mChat.getTitle());
        assertTrue(mChat.isShortcut(GENERAL, a));
        assertNull(mChat.openChat(chat("b"))); // "a" goes to another file
        String b = mChat.shortcutOf(chat("b"));
        assertNotEquals(a, b);

        startApp(); // later, from the home screen
        assertNull(mChat.openShortcut(GENERAL, a));
        assertEquals("a", mChat.getTitle());
        assertTrue(mChat.setArchived(chat("b"), true));
        assertNull(mChat.openShortcut(GENERAL, b));
        assertEquals("b", mChat.getTitle());

        // A copy is another chat: the icon goes on opening the first one.
        assertTrue(mChat.duplicate(mChat.getItems().get(0)));
        assertFalse(mChat.isShortcut(GENERAL, b));

        mChat.delete(chat("a"));
        assertEquals("missing", mChat.openShortcut(GENERAL, a));
        assertEquals("missing", mChat.openShortcut("no-project", null));
        assertNull(mChat.openShortcut(GENERAL, null)); // the one that is open
    }

    @Test
    public void theIconGoesThroughTheEntryScreen() {
        Intent icon = ClaudedroidShortcuts.open(mContext, "app", "id");
        assertEquals(ClaudedroidInstallActivity.class.getName(), icon.getComponent().getClassName());
        assertEquals("app", icon.getStringExtra(ClaudedroidShortcuts.EXTRA_PROJECT));
        assertNull(ClaudedroidShortcuts.open(mContext, "app", null).getStringExtra(ClaudedroidShortcuts.EXTRA_CHAT));
    }

    // ---------------------------------------------------------------- what is shared

    @Test
    public void namesForWhatIsSaved() {
        assertEquals("Una canción.md", ClaudedroidChatShare.nameFor("Una canción\nhttps://example.com"));
        assertEquals("example.com-a-b-c-1.md", ClaudedroidChatShare.nameFor("https://www.example.com/a/b?c=1"));
        assertEquals("日本.md", ClaudedroidChatShare.nameFor(" 日本 "));
        assertEquals("text.md", ClaudedroidChatShare.nameFor("..."));
        assertTrue(ClaudedroidChatShare.nameFor(String.join("", Collections.nCopies(80, "ab "))).length() <= 63);
        assertFalse(ClaudedroidChatShare.nameFor("a/../../b").contains("/"));
        assertEquals("a.txt", ClaudedroidChatShare.unique(mFolder.getRoot(), "a.txt").getName());
        ClaudedroidTheme.writeFile(new File(mFolder.getRoot(), "a.txt"), "x");
        ClaudedroidTheme.writeFile(new File(mFolder.getRoot(), "LICENSE"), "x");
        assertEquals("a (2).txt", ClaudedroidChatShare.unique(mFolder.getRoot(), "a.txt").getName());
        assertEquals("LICENSE (2)", ClaudedroidChatShare.unique(mFolder.getRoot(), "LICENSE").getName());
    }

    private static TextView findText(View view, String text) {
        if (view instanceof TextView && ((TextView) view).getText().toString().equals(text)) return (TextView) view;
        if (view instanceof ViewGroup) for (int i = 0; i < ((ViewGroup) view).getChildCount(); i++) {
            TextView found = findText(((ViewGroup) view).getChildAt(i), text);
            if (found != null) return found;
        }
        return null;
    }

    /** Taps an option of the panel on screen. */
    private static void choose(String name) {
        Dialog panel = ShadowDialog.getLatestDialog();
        View view = findText(panel.getWindow().getDecorView(), name);
        assertNotNull(name, view);
        while (!view.hasOnClickListeners()) view = (View) view.getParent();
        view.performClick();
    }

    private static void waitUntil(java.util.function.BooleanSupplier done) throws Exception {
        for (int i = 0; i < 1000 && !done.getAsBoolean(); i++) {
            shadowOf(Looper.getMainLooper()).idle();
            Thread.sleep(5);
        }
        assertTrue(done.getAsBoolean());
    }

    private ClaudedroidChatActivity share(String typed, String text, Uri file) {
        mContext.getSharedPreferences("claudedroid_draft", Context.MODE_PRIVATE).edit().putString("text", typed).commit();
        Intent intent = new Intent(mContext, ClaudedroidChatActivity.class).putExtra(ClaudedroidChatActivity.EXTRA_SHARED_TEXT, text);
        if (file != null) intent.putParcelableArrayListExtra(ClaudedroidChatActivity.EXTRA_SHARED_FILES, new ArrayList<>(Collections.singletonList(file)));
        ActivityController<ClaudedroidChatActivity> controller = Robolectric.buildActivity(ClaudedroidChatActivity.class, intent).create();
        return controller.get();
    }

    private static String box(ClaudedroidChatActivity activity) {
        return ((EditText) activity.findViewById(R.id.claudedroid_chat_input)).getText().toString();
    }

    @Test
    public void asksInAChatOfItsOwn() throws Exception {
        mInstalled.getParentFile().mkdirs();
        ClaudedroidTheme.writeFile(mInstalled, "1");
        save("1000", "a");
        assertNull(mChat.openChat(chat("a")));
        ClaudedroidChatActivity activity = share("my draft", "a long text", null);
        assertEquals("my draft\na long text", box(activity)); // for who closes the panel
        choose(activity.getString(R.string.claudedroid_share_summarize));
        waitUntil(() -> box(activity).equals("my draft"));
        List<ClaudedroidChat.Item> items = mChat.getItems();
        assertEquals(activity.getString(R.string.claudedroid_share_summarize_ask) + "\n\na long text", items.get(0).text.toString());
        assertEquals("a", chat("a").title); // still there
    }

    @Test
    public void savesInAProject() throws Exception {
        Uri uri = Uri.parse("content://other.app/1/photo.svg");
        shadowOf(mContext.getContentResolver()).registerInputStreamSupplier(uri, () -> new ByteArrayInputStream("<svg/>".getBytes(StandardCharsets.UTF_8)));
        ClaudedroidProjects.Project project = ClaudedroidProjects.addExisting(mContext, mFolder.getRoot().getAbsolutePath().replace('\\', '/'));
        // Paths of a PC cannot be a project of the phone: the folder is given as it is.
        ClaudedroidChatActivity activity = share("", "Some notes", uri);
        File folder = project == null ? ClaudedroidProjects.general(mContext).getDirectory() : project.getDirectory();
        File file = new File(folder, "photo.svg"), text = new File(folder, "Some notes.md");
        file.delete();
        text.delete();
        choose(activity.getString(R.string.claudedroid_share_save));
        choose(project == null ? ClaudedroidProjects.general(mContext).name : project.name);
        waitUntil(() -> text.isFile() && box(activity).isEmpty());
        assertEquals("<svg/>", ClaudedroidTheme.readFile(file).trim());
        assertEquals("Some notes", ClaudedroidTheme.readFile(text).trim());
        assertTrue(activity.mAttachments.isEmpty());
        if (project != null) ClaudedroidProjects.remove(mContext, project);
        file.delete();
        text.delete();
    }
}
