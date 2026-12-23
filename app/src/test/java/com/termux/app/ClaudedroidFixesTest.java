package com.termux.app;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.content.Context;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import java.io.File;
import java.util.Calendar;

/** Bugs fixed in v3.2, and going on without Claude Code. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28, application = android.app.Application.class)
public class ClaudedroidFixesTest {

    @Rule public final TemporaryFolder folder = new TemporaryFolder();

    /** A task run a minute early, together with another one, does not run again at its own time. */
    @Test
    public void scheduledTaskRunsOnce() {
        ClaudedroidSchedule.Entry entry = new ClaudedroidSchedule.Entry();
        Calendar nine = Calendar.getInstance();
        nine.set(2026, Calendar.JUNE, 10, 9, 0, 0);
        nine.set(Calendar.MILLISECOND, 0);
        entry.hour = 9;
        entry.minute = 0;
        entry.created = nine.getTimeInMillis() - 3 * 3600_000L;
        assertEquals(nine.getTimeInMillis(), entry.next());

        entry.ran(nine.getTimeInMillis() - 59_000);
        Calendar tomorrow = (Calendar) nine.clone();
        tomorrow.add(Calendar.DAY_OF_YEAR, 1);
        assertEquals(tomorrow.getTimeInMillis(), entry.next());
    }

    /** A task missed with the phone off counts from when it ran, not from its old time. */
    @Test
    public void missedTaskRunsOnce() {
        ClaudedroidSchedule.Entry entry = new ClaudedroidSchedule.Entry();
        entry.created = System.currentTimeMillis() - 5 * 24 * 3600_000L;
        long now = System.currentTimeMillis();
        entry.ran(now);
        assertTrue(entry.next() > now);
    }

    @Test
    public void backupKeepsNamesWithDots() {
        assertFalse(ClaudedroidBackup.climbs("projects/web/app/[...slug]/page.tsx"));
        assertFalse(ClaudedroidBackup.climbs("projects/web/a..b.txt"));
        assertTrue(ClaudedroidBackup.climbs("projects/web/../../.bashrc"));
        assertTrue(ClaudedroidBackup.climbs("../x"));
    }

    @Test
    public void writeFileReplacesAndLeavesNothingBehind() throws Exception {
        File file = new File(folder.getRoot(), "chats/one.json");
        ClaudedroidTheme.writeFile(file, "first");
        ClaudedroidTheme.writeFile(file, "año");
        assertEquals("año", ClaudedroidTheme.readFile(file));
        assertEquals(1, file.getParentFile().list().length);
    }

    /** Cancelled: not installed by itself again, until the user asks for it. */
    @Test
    public void skippedUntilAskedFor() {
        Context context = RuntimeEnvironment.getApplication();
        ClaudedroidInstaller.setAccepted(context);
        assertFalse(ClaudedroidInstaller.isSkipped(context));
        context.getSharedPreferences("claudedroid_install", Context.MODE_PRIVATE).edit().putBoolean("skipped", true).commit();
        assertTrue(ClaudedroidInstaller.isSkipped(context));

        ClaudedroidTheme.set(context, ClaudedroidTheme.DARK);
        assertEquals(ClaudedroidSetupActivity.class.getName(),
            ClaudedroidSetupActivity.nextScreen(context).getComponent().getClassName()); // the login, not the install screen
        context.getSharedPreferences("claudedroid", Context.MODE_PRIVATE).edit().putBoolean("setup_done", true).commit();
        assertEquals(ClaudedroidChatActivity.class.getName(),
            ClaudedroidSetupActivity.nextScreen(context).getComponent().getClassName());

        ClaudedroidInstaller.setAccepted(context); // "Install" in the chat
        assertFalse(ClaudedroidInstaller.isSkipped(context));
        assertEquals(null, ClaudedroidSetupActivity.nextScreen(context)); // the install screen
    }

    // ---------------------------------------------------------------- v3.6

    @Test
    public void searchIgnoresAccents() {
        assertEquals("que cancion, nono", ClaudedroidText.fold("Qué CANCIÓN, Ñoño"));
        assertEquals("İstanbul".length(), ClaudedroidText.fold("İstanbul").length()); // the same positions
        assertEquals("日本 привет", ClaudedroidText.fold("日本 ПРИВЕТ"));
        assertEquals("a b c", ClaudedroidText.oneLine("  a\n b\t\tc "));
        assertEquals(4, ClaudedroidText.indexOf("una Fábrica", ClaudedroidText.fold("FÁB")));
    }

    @Test
    public void projectFolders() {
        assertEquals("mi-cancion", ClaudedroidProjects.slug(" Mi Canción "));
        assertEquals("web-2.0", ClaudedroidProjects.slug("Web 2.0"));
        assertEquals("project", ClaudedroidProjects.slug("日本"));
        assertEquals("project", ClaudedroidProjects.slug(".."));
        assertEquals("a-b", ClaudedroidProjects.slug("../a/b"));
    }

    /** A backup's scheduled tasks do not start by themselves on another phone. */
    @Test
    public void restoredTasksAreOff() throws Exception {
        String off = ClaudedroidSchedule.turnedOff("[{\"id\":\"1\",\"prompt\":\"news\",\"enabled\":true},null,{\"id\":\"2\"}]");
        org.json.JSONArray tasks = new org.json.JSONArray(off);
        assertEquals("news", tasks.getJSONObject(0).getString("prompt"));
        assertFalse(tasks.getJSONObject(0).getBoolean("enabled"));
        assertFalse(tasks.getJSONObject(2).getBoolean("enabled"));
    }

    @Test
    public void attachmentNames() {
        assertEquals("a_b_.txt", ClaudedroidImages.safeName("a/b?.txt"));
        assertEquals("file", ClaudedroidImages.safeName(".."));
        assertEquals("file", ClaudedroidImages.safeName(null));
        StringBuilder name = new StringBuilder();
        for (int i = 0; i < 100; i++) name.append("ñ😀");
        String safe = ClaudedroidImages.safeName(name + ".pdf");
        assertTrue(safe.endsWith(".pdf"));
        assertTrue(safe.getBytes(java.nio.charset.StandardCharsets.UTF_8).length <= 200);
        assertFalse(Character.isLowSurrogate(safe.charAt(0)));
    }

    /** The keyboard opens and closes: the last lines stay in sight, and it ends where it was. */
    @Test
    public void theListStaysWithTheKeyboard() {
        Context context = RuntimeEnvironment.getApplication();
        ClaudedroidScrollView scroll = new ClaudedroidScrollView(context, null);
        android.view.View messages = new android.view.View(context);
        messages.setMinimumHeight(2000);
        scroll.addView(messages, new android.widget.FrameLayout.LayoutParams(android.view.ViewGroup.LayoutParams.MATCH_PARENT, 2000));
        layout(scroll, 500, 800);
        for (int y : new int[]{1200, 900, 500}) { // at the end, near it, in the middle
            scroll.scrollTo(0, y);
            layout(scroll, 500, 300);
            assertEquals(y + 500, scroll.getScrollY());
            layout(scroll, 500, 800);
            assertEquals(y, scroll.getScrollY());
        }
        scroll.scrollTo(0, 1200);
        layout(scroll, 800, 400); // turned: still at the end
        assertEquals(1600, scroll.getScrollY());
    }

    /** The quick question: as tall as the reply, up to a limit, and the box to write in always whole. */
    @Test
    public void theQuickQuestionFits() {
        Context context = new android.view.ContextThemeWrapper(RuntimeEnvironment.getApplication(), com.termux.R.style.Theme_Claudedroid_QuickAsk);
        android.view.View window = android.view.LayoutInflater.from(context).inflate(com.termux.R.layout.activity_claudedroid_quick_ask, null);
        window.findViewById(com.termux.R.id.claudedroid_quick_tips_scroll).setVisibility(android.view.View.GONE);
        ClaudedroidScrollView scroll = window.findViewById(com.termux.R.id.claudedroid_quick_scroll);
        scroll.setVisibility(android.view.View.VISIBLE);
        scroll.setMaxHeight(400);
        android.view.View card = window.findViewById(com.termux.R.id.claudedroid_quick_card), reply = new android.view.View(context);
        android.view.View box = (android.view.View) window.findViewById(com.termux.R.id.claudedroid_quick_input).getParent();
        android.widget.LinearLayout items = window.findViewById(com.termux.R.id.claudedroid_quick_items);

        items.addView(reply, new android.widget.LinearLayout.LayoutParams(android.view.ViewGroup.LayoutParams.MATCH_PARENT, 90));
        layout(window, 360, 800);
        assertEquals(90, scroll.getHeight());
        reply.getLayoutParams().height = 2000; // a long one
        reply.requestLayout();
        layout(window, 360, 800);
        assertEquals(400, scroll.getHeight());
        layout(window, 360, 300); // the keyboard
        assertTrue(scroll.getHeight() > 0 && scroll.getHeight() < 300);
        assertTrue(card.getTop() >= 0 && card.getBottom() <= 300);
        assertTrue(box.getHeight() >= 48 && box.getBottom() + card.getPaddingBottom() <= card.getHeight());
    }

    private static void layout(android.view.View view, int width, int height) {
        view.measure(android.view.View.MeasureSpec.makeMeasureSpec(width, android.view.View.MeasureSpec.EXACTLY),
            android.view.View.MeasureSpec.makeMeasureSpec(height, android.view.View.MeasureSpec.EXACTLY));
        view.layout(0, 0, width, height);
    }

    /** Another app cannot make this one hand over its own files. */
    @Test
    public void privateFilesAreNotShared() throws Exception {
        Context context = RuntimeEnvironment.getApplication();
        File storage = android.os.Environment.getExternalStorageDirectory();
        assertFalse(ClaudedroidImages.isPrivate(context, android.net.Uri.fromFile(new File(storage, "DCIM/photo.jpg"))));
        // The same private file, by each of the paths Android has for it.
        for (String path : new String[]{"/data/user/0/com.claudedroid/files/home/.claude/.credentials.json", "/data/data/com.claudedroid/files/home/.claude/.credentials.json",
            "/proc/self/environ", storage.getPath() + "/../" + storage.getName() + "x/key", storage.getPath() + "/../../data/data/com.claudedroid/x"})
            assertTrue(path, ClaudedroidImages.isPrivate(context, android.net.Uri.fromFile(new File(path))));
        assertTrue(ClaudedroidImages.isPrivate(context, android.net.Uri.parse("content://" + context.getPackageName() + ".documents/document/x")));
        assertTrue(ClaudedroidImages.isPrivate(context, android.net.Uri.parse("content://0@" + context.getPackageName() + ".files/x")));
        assertFalse(ClaudedroidImages.isPrivate(context, android.net.Uri.parse("content://media/external/images/1")));
        assertTrue(ClaudedroidImages.isPrivate(context, android.net.Uri.parse("http://example.com/x")));
    }

    /** Only what is new in a transcript is looked at, also when the mark was half written. */
    @Test
    public void remoteTranscripts() throws Exception {
        File transcript = folder.newFile("s.jsonl");
        java.nio.file.Path path = transcript.toPath();
        java.nio.file.Files.write(path, "{\"entrypoint\":\"sdk-cli\"}\n{\"entrypoint\":\"remote-".getBytes());
        assertFalse(ClaudedroidRemoteChats.isRemote(transcript));
        java.nio.file.Files.write(path, "control\"}\n".getBytes(), java.nio.file.StandardOpenOption.APPEND);
        assertTrue(ClaudedroidRemoteChats.isRemote(transcript));
        java.nio.file.Files.write(path, "{}\n".getBytes(), java.nio.file.StandardOpenOption.APPEND);
        assertTrue(ClaudedroidRemoteChats.isRemote(transcript));
    }
}
