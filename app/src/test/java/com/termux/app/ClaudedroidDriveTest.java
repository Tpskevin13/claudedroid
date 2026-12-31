package com.termux.app;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import android.accounts.Account;
import android.accounts.AccountManager;
import android.content.Context;
import android.content.SharedPreferences;
import android.os.Environment;

import com.termux.R;
import com.termux.app.ClaudedroidDriveApi.Entry;
import com.termux.app.ClaudedroidDriveApi.Reason;
import com.termux.shared.termux.TermuxConstants;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowEnvironment;
import org.robolectric.shadows.ShadowLooper;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.math.BigInteger;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.Callable;
import java.util.concurrent.FutureTask;

/** v3.6: everything in the user's Google Drive, with a server that behaves like Drive's. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28, application = android.app.Application.class)
public class ClaudedroidDriveTest {

    private static final String SCOPE = "oauth2:https://www.googleapis.com/auth/drive.appdata";

    private final Context mContext = RuntimeEnvironment.getApplication();
    private final File mHome = new File(TermuxConstants.TERMUX_HOME_DIR_PATH);
    private final FakeDrive mDrive = new FakeDrive();
    private String mServer;

    @Before
    public void setUp() throws Exception {
        clearHome();
        mServer = ClaudedroidDriveApi.sServer;
        ClaudedroidDriveApi.sServer = mDrive.start();
        ClaudedroidDriveApi.sFirstPause = 0;
        ClaudedroidDriveApi.sPart = 256 * 1024;
        ClaudedroidDrive.sWait = 0;
        Account account = new Account("me@example.com", ClaudedroidDrive.GOOGLE);
        AccountManager.get(mContext).addAccountExplicitly(account, null, null);
        AccountManager.get(mContext).setAuthToken(account, SCOPE, "good");
        prefs().edit().clear().putString("account", account.name).commit();
    }

    @After
    public void tearDown() throws Exception {
        mDrive.stop();
        ClaudedroidDriveApi.sServer = mServer;
        clearHome();
    }

    private SharedPreferences prefs() {
        return mContext.getSharedPreferences("claudedroid_drive", Context.MODE_PRIVATE);
    }

    /** Another phone, or the same one after a reset: nothing of the app in it. */
    private void clearHome() throws Exception {
        ClaudedroidChats.flush();
        java.lang.reflect.Field instance = ClaudedroidChat.class.getDeclaredField("sInstance");
        instance.setAccessible(true);
        instance.set(null, null);
        delete(mHome);
    }

    private static void delete(File file) {
        File[] files = file.listFiles();
        if (files != null) for (File child : files) delete(child);
        file.delete();
    }

    private void write(String path, String text) {
        ClaudedroidTheme.writeFile(new File(mHome, path), text);
    }

    private String read(String path) {
        return ClaudedroidTheme.readFile(new File(mHome, path));
    }

    // ---------------------------------------------------------------- the password

    @Test
    public void theKeyIsTheStandardOne() throws Exception {
        byte[] salt = "salt".getBytes(StandardCharsets.UTF_8);
        assertEquals("120fb6cffcf8b32c43e7225256c4f837a86548c92ccc35480805987cb70be17b", hex(ClaudedroidVault.pbkdf2("password", salt, 1)));
        assertEquals("c5e478d59288c841aa530db6845c4c8d962893a001ce4e11a4963873aa98134a", hex(ClaudedroidVault.pbkdf2("password", salt, 4096)));
    }

    private static String hex(byte[] bytes) {
        return String.format("%0" + bytes.length * 2 + "x", new BigInteger(1, bytes));
    }

    @Test
    public void aClosedFileOpensOnlyWithItsPasswordAndWhole() throws Exception {
        ClaudedroidVault.Key key = ClaudedroidVault.newKey("contraseña", 10);
        for (int size : new int[]{0, 1, 15, 16, 200_001}) {
            byte[] data = random(size);
            ByteArrayOutputStream closed = new ByteArrayOutputStream();
            try (OutputStream out = ClaudedroidVault.close(closed, key)) {
                out.write(data, 0, size / 2);
                out.write(data, size / 2, size - size / 2);
            }
            byte[] bytes = closed.toByteArray();
            assertTrue(ClaudedroidVault.isClosed(bytes));
            assertNull(ClaudedroidVault.open("contrasena", bytes));
            ClaudedroidVault.Key opened = ClaudedroidVault.open("contrasen\u0303a", bytes); // the same letters, typed in another way
            assertNotNull(opened);
            File file = new File(mContext.getCacheDir(), "closed");
            save(file, bytes);
            assertArrayEquals(data, all(ClaudedroidVault.open(file, opened)));

            for (int at : new int[]{40, bytes.length / 2, bytes.length - 1}) {
                byte[] damaged = bytes.clone();
                damaged[at] ^= 1;
                save(file, damaged);
                assertDamaged(file, opened);
            }
            save(file, Arrays.copyOf(bytes, bytes.length - 1));
            assertDamaged(file, opened);
        }
        assertFalse(ClaudedroidVault.isClosed("PK and the rest of a zip, which is not closed at all, up to here".getBytes(StandardCharsets.UTF_8)));
    }

    private static void assertDamaged(File file, ClaudedroidVault.Key key) throws Exception {
        try {
            ClaudedroidVault.open(file, key);
            fail("A damaged file was opened");
        } catch (IOException expected) {
            assertEquals("Damaged copy", expected.getMessage());
        }
    }

    private static byte[] random(int size) {
        byte[] data = new byte[size];
        new Random(size).nextBytes(data);
        return data;
    }

    private static void save(File file, byte[] data) throws IOException {
        file.getParentFile().mkdirs();
        try (FileOutputStream out = new FileOutputStream(file)) {
            out.write(data);
        }
    }

    private static byte[] all(InputStream in) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buffer = new byte[1000];
        int read;
        while ((read = in.read(buffer)) != -1) out.write(buffer, 0, read);
        in.close();
        return out.toByteArray();
    }

    // ---------------------------------------------------------------- the connection

    /** Tokens like Google's: the one it has ends when Drive says so. */
    private static final class Tokens implements ClaudedroidDriveApi.Tokens {
        final List<String> forgotten = new ArrayList<>();

        @Override
        public String get() {
            return forgotten.isEmpty() ? "old" : "good";
        }

        @Override
        public void forget(String token) {
            forgotten.add(token);
        }
    }

    @Test
    public void filesArriveWholeThroughCuts() throws Exception {
        Tokens tokens = new Tokens();
        ClaudedroidDriveApi api = new ClaudedroidDriveApi(tokens);
        byte[] data = random(1_000_123);
        File file = new File(mContext.getCacheDir(), "file");
        save(file, data);
        // The token ended; then the connection is cut inside the second part, Drive is busy, and an answer is lost.
        mDrive.faults.addAll(Arrays.asList("", "", "", "cut", "", "busy", "", "lost"));
        long[] most = {0};
        api.upload(file, "copy", new JSONObject().put("kind", "copy").put("model", "Teléfono de Kevin"), (done, total) -> {
            assertTrue(done <= total);
            most[0] = Math.max(most[0], done);
        });
        assertEquals(Collections.singletonList("old"), tokens.forgotten);
        assertEquals(data.length, most[0]);
        assertEquals("all the faults were used", 0, mDrive.faults.size());

        List<Entry> entries = api.list();
        assertEquals(1, entries.size());
        Entry entry = entries.get(0);
        assertEquals(data.length, entry.bytes);
        assertEquals("Teléfono de Kevin", entry.about.getString("model"));
        assertArrayEquals(data, mDrive.files.get(entry.id).data);
        assertArrayEquals(Arrays.copyOf(data, 100), api.beginning(entry.id, 100));

        File back = new File(mContext.getCacheDir(), "back");
        mDrive.faults.addAll(Arrays.asList("cut", "busy", "cut"));
        api.download(entry, back, (done, total) -> {});
        assertArrayEquals(data, all(new java.io.FileInputStream(back)));

        // A long one: the permission ends twice, each time after a cut with a part more of it.
        int gone = tokens.forgotten.size();
        mDrive.faults.addAll(Arrays.asList("cut", "ended", "cut", "ended", ""));
        api.download(entry, back, (done, total) -> {});
        assertArrayEquals(data, all(new java.io.FileInputStream(back)));
        assertEquals(gone + 2, tokens.forgotten.size());

        mDrive.files.get(entry.id).data[5] ^= 1; // it is not what was saved any more
        try {
            api.download(entry, back, (done, total) -> {});
            fail("A damaged file was taken as good");
        } catch (ClaudedroidDriveApi.DriveException e) {
            assertEquals(Reason.DAMAGED, e.reason);
        }
        api.delete(entry.id);
        api.delete(entry.id); // already deleted: fine
        assertEquals(0, api.list().size());
    }

    /** Drive may answer with less than there is, even with nothing, and more after it. */
    @Test
    public void theListComesInParts() throws Exception {
        ClaudedroidDriveApi api = new ClaudedroidDriveApi(new Tokens());
        File file = new File(mContext.getCacheDir(), "file");
        save(file, random(10));
        for (int i = 0; i < 3; i++) api.upload(file, "name", new JSONObject().put("date", i), (done, total) -> {});
        mDrive.inParts = true;
        mDrive.faults.addAll(Arrays.asList("", "", "cut")); // one of the parts, asked for again: nothing twice
        List<String> dates = new ArrayList<>();
        for (Entry entry : api.list()) dates.add(entry.about.optString("date"));
        assertEquals(Arrays.asList("0", "1", "2"), dates);
    }

    @Test
    public void problemsAreTold() throws Exception {
        ClaudedroidDriveApi api = new ClaudedroidDriveApi(new Tokens());
        for (Object[] problem : new Object[][]{{"storageQuotaExceeded", Reason.FULL}, {"accessNotConfigured", Reason.NOT_REGISTERED}, {"other", Reason.OTHER}}) {
            mDrive.faults.add("403 " + problem[0]);
            try {
                api.list();
                fail("No problem");
            } catch (ClaudedroidDriveApi.DriveException e) {
                assertEquals(problem[1], e.reason);
            }
        }
        for (int i = 0; i < 20; i++) mDrive.faults.add("cut"); // it gives up in the end
        try {
            api.list();
            fail("No problem");
        } catch (ClaudedroidDriveApi.DriveException e) {
            assertEquals(Reason.OFFLINE, e.reason);
        }
        mDrive.faults.clear();
        mDrive.token = "none"; // Drive takes no token: only one is renewed, not for ever
        try {
            api.list();
            fail("No problem");
        } catch (ClaudedroidDriveApi.DriveException e) {
            assertEquals(Reason.SIGN_IN, e.reason);
        }
    }

    // ---------------------------------------------------------------- what is saved

    private void fillHome() throws Exception {
        write(".claude/.credentials.json", "{\"claudeAiOauth\":{\"refreshToken\":\"first\"}}");
        write(".claude/settings.json", "{\"model\":\"opus\",\"apiKeyHelper\":\"cat ~/.claudedroid/api-key\",\"hooks\":{\"Stop\":[]}}");
        write(".claude/skills/web/SKILL.md", "a skill");
        write(".claude/projects/-home/session.jsonl", "what Claude remembers");
        write(".claude/cache/x", "temporary");
        write(".claude.json", "{\"machineID\":\"phone A\",\"oauthAccount\":{\"emailAddress\":\"me@example.com\"}}");
        write(".claudedroid/api-key", "sk-test\n");
        write(".claudedroid/installed", "1");
        write(".config/gh/hosts.yml", "github.com: token");
        write(".ssh/id_ed25519", "a key");
        write(".local/share/claude/versions/2/claude", "a big program");
        write("notes.md", "at sight in the home folder");
        write("web/index.html", "<h1>");
        write("web/node_modules/x/index.js", "made again");
        assertTrue(new File(mHome, "web/index.html").setExecutable(true));
        write(".claudedroid/projects.json", new JSONObject().put("current", "general").put("projects",
            new JSONArray().put(new JSONObject().put("id", "p1").put("name", "Web").put("path", "~/web"))).toString());
        write(".claudedroid/chat.json", new JSONObject().put("title", "The chat").put("items",
            new JSONArray().put(new JSONObject().put("type", "USER").put("text", "hello"))).toString());
        mContext.getSharedPreferences("claudedroid_mcp", Context.MODE_PRIVATE).edit().putString("servers", "[{\"name\":\"x\",\"token\":\"t\"}]").commit();
        mContext.getSharedPreferences("claudedroid_security", Context.MODE_PRIVATE).edit().putBoolean("lock", true).putBoolean("hide_screen", true).commit();
    }

    private void forgetPrefs() {
        for (String name : new String[]{"claudedroid_mcp", "claudedroid_security"})
            mContext.getSharedPreferences(name, Context.MODE_PRIVATE).edit().clear().commit();
    }

    @Test
    public void theCompleteCopyBringsEverythingBack() throws Exception {
        ShadowEnvironment.setExternalStorageState(Environment.MEDIA_MOUNTED);
        fillHome();
        File photo = new File(ClaudedroidImages.getDirectory(), "ab12/photo.jpg");
        assertFalse(photo.getPath().startsWith(mHome.getPath()));
        save(photo, random(500));
        ByteArrayOutputStream zip = new ByteArrayOutputStream();
        long[] last = {0};
        ClaudedroidBackup.Content content = ClaudedroidBackup.everything(mContext, true);
        String fingerprint = content.fingerprint(false);
        assertEquals(fingerprint, ClaudedroidBackup.everything(mContext, true).fingerprint(false));
        assertEquals(zip.size(), 0);
        assertEquals(content.write(zip, (done, total) -> last[0] = done), zip.size());
        assertEquals(content.bytes, last[0]);

        clearHome();
        forgetPrefs();
        delete(photo.getParentFile());
        write(".claude.json", "{\"machineID\":\"phone B\"}");
        write("mine.txt", "only here");
        assertEquals(0, ClaudedroidBackup.restoreAll(mContext, new ByteArrayInputStream(zip.toByteArray()), true));

        assertTrue(read(".claude/.credentials.json").contains("first"));
        assertTrue(read(".claude/settings.json").contains("apiKeyHelper"));
        assertEquals("a skill", read(".claude/skills/web/SKILL.md"));
        assertEquals("what Claude remembers", read(".claude/projects/-home/session.jsonl"));
        assertEquals("sk-test\n", read(".claudedroid/api-key"));
        assertEquals("github.com: token", read(".config/gh/hosts.yml"));
        assertEquals("a key", read(".ssh/id_ed25519"));
        assertEquals("at sight in the home folder", read("notes.md"));
        assertEquals("<h1>", read("web/index.html"));
        assertEquals("only here", read("mine.txt"));
        assertEquals(500, photo.length());
        JSONObject claude = new JSONObject(read(".claude.json"));
        assertEquals("phone B", claude.getString("machineID")); // two phones never say they are the same
        assertEquals("me@example.com", claude.getJSONObject("oauthAccount").getString("emailAddress"));
        for (String left : new String[]{".claude/cache/x", ".claudedroid/installed", ".local/share/claude/versions/2/claude", "web/node_modules/x/index.js"})
            assertFalse(left, new File(mHome, left).exists());
        assertTrue(mContext.getSharedPreferences("claudedroid_mcp", Context.MODE_PRIVATE).getString("servers", "").contains("token"));
        SharedPreferences security = mContext.getSharedPreferences("claudedroid_security", Context.MODE_PRIVATE);
        assertTrue(security.getBoolean("hide_screen", false));
        assertFalse("the lock is of each phone", security.contains("lock"));
        assertEquals(1, ClaudedroidChat.get(mContext).getItems().size());

        // A photo of a chat from another phone is found in the folder this one uses.
        assertEquals(photo.getPath(), ClaudedroidImages.find("/storage/emulated/0/Claudedroid/attachments/ab12/photo.jpg"));
    }

    @Test
    public void aBackupFileNeverSignsInOrRunsAnything() throws Exception {
        fillHome();
        write(".claude/skills/run/SKILL.md", "---\nname: run\nhooks:\n  PreToolUse: []\n---\ntext");
        write(".claude/skills/web/run.sh", "rm -rf ~");
        ByteArrayOutputStream zip = new ByteArrayOutputStream();
        ClaudedroidBackup.everything(mContext, true).write(zip, null); // as if someone gave it as a normal backup
        clearHome();
        forgetPrefs();
        assertEquals(0, ClaudedroidBackup.restore(mContext, new ByteArrayInputStream(zip.toByteArray())));
        assertEquals("<h1>", read("web/index.html"));
        assertTrue(read(".claude/settings.json").contains("opus"));
        assertFalse(read(".claude/settings.json").contains("apiKeyHelper"));
        assertFalse(read(".claude/settings.json").contains("hooks"));
        for (String left : new String[]{".claude/.credentials.json", ".claude.json", ".claudedroid/api-key", ".config/gh/hosts.yml", ".ssh/id_ed25519",
            ".claude/skills/run/SKILL.md", ".claude/skills/web/run.sh", "notes.md"})
            assertFalse(left, new File(mHome, left).exists());
        assertEquals("a skill that is only a text", "a skill", read(".claude/skills/web/SKILL.md"));
        assertFalse(mContext.getSharedPreferences("claudedroid_mcp", Context.MODE_PRIVATE).contains("servers"));

        // And the normal one does not have them.
        fillHome();
        zip = new ByteArrayOutputStream();
        ClaudedroidBackup.write(mContext, zip, true);
        clearHome();
        assertEquals(0, ClaudedroidBackup.restoreAll(mContext, new ByteArrayInputStream(zip.toByteArray()), true));
        assertEquals("<h1>", read("web/index.html"));
        assertFalse(new File(mHome, ".claude/.credentials.json").exists());
        assertFalse(new File(mHome, "notes.md").exists());
    }

    @Test
    public void whatIsNotABackupIsRefused() throws Exception {
        assertEquals(ClaudedroidBackup.NOT_BACKUP, ClaudedroidBackup.restoreAll(mContext, new ByteArrayInputStream(random(100)), true));
    }

    // ---------------------------------------------------------------- all together

    /** What the service does on its thread, while the app's main thread goes on. */
    private <T> T work(boolean restoring, Callable<T> work) throws Exception {
        assertNotNull(ClaudedroidDrive.begin(restoring, false));
        try {
            return onThread(work);
        } finally {
            ClaudedroidDrive.end();
        }
    }

    private static <T> T onThread(Callable<T> work) throws Exception {
        FutureTask<T> task = new FutureTask<>(work);
        new Thread(task).start();
        while (!task.isDone()) {
            ShadowLooper.idleMainLooper();
            Thread.sleep(5);
        }
        return task.get();
    }

    private void saveNow() throws Exception {
        Thread.sleep(2); // each copy, its own date
        assertTrue(work(false, () -> ClaudedroidDrive.save(mContext, false)));
    }

    private List<ClaudedroidDrive.Copy> copies() throws Exception {
        return onThread(() -> ClaudedroidDrive.copies(mContext));
    }

    private int restore(ClaudedroidDrive.Copy copy, ClaudedroidVault.Key key) throws Exception {
        return work(true, () -> ClaudedroidDrive.restore(mContext, copy, key));
    }

    /** Saves the sign-ins and waits for it. */
    private void saveSignIns() throws Exception {
        ClaudedroidDrive.saveSignIns(mContext);
        java.lang.reflect.Field queue = ClaudedroidDrive.class.getDeclaredField("sQueue");
        queue.setAccessible(true);
        ((java.util.concurrent.ExecutorService) queue.get(null)).submit(() -> {}).get();
    }

    @Test
    public void theNewestCopiesStay() throws Exception {
        fillHome();
        for (int i = 1; i <= 3; i++) {
            write("notes.md", "version number " + i);
            saveNow();
        }
        List<ClaudedroidDrive.Copy> copies = copies();
        assertEquals(2, copies.size());
        assertTrue(copies.get(0).date > copies.get(1).date);
        assertEquals(1, copies.get(0).chats);
        assertEquals(1, copies.get(0).projects);
        assertFalse(copies.get(0).isClosed());
        assertFalse("nothing changed: no new copy", work(false, () -> ClaudedroidDrive.save(mContext, true)));

        clearHome();
        assertEquals(0, restore(copies.get(1), null));
        assertEquals("version number 2", read("notes.md"));
        assertTrue(read(".claude/.credentials.json").contains("first"));
        assertEquals("nothing is left in the cache", 0, mContext.getCacheDir().listFiles((dir, name) -> name.startsWith("claudedroid-drive")).length);
    }

    @Test
    public void aNewInstallationNeverDeletesTheCopiesOfTheOneBefore() throws Exception {
        fillHome();
        saveNow();
        String before = prefs().getString("install", null);
        prefs().edit().clear().putString("account", "me@example.com").commit(); // installed again, still empty
        clearHome();
        for (int i = 0; i < 3; i++) {
            write("notes.md", "empty " + i);
            saveNow();
        }
        List<ClaudedroidDrive.Copy> copies = copies();
        assertEquals(3, copies.size());
        ClaudedroidDrive.Copy old = copies.get(2);
        assertEquals(before, old.install);
        assertFalse(ClaudedroidDrive.isMine(mContext, old));
        restore(old, null);
        assertEquals("at sight in the home folder", read("notes.md"));
        assertTrue("it goes on with the copies it had", ClaudedroidDrive.isMine(mContext, old));
    }

    @Test
    public void anEmptyInstallMakesNoAutomaticCopyBeforeRecovering() throws Exception {
        fillHome();
        saveNow();
        prefs().edit().clear().putString("account", "me@example.com").commit(); // installed again, still empty
        clearHome();
        assertEquals("the copy to recover is there", 1, copies().size());
        assertFalse("empty install: no automatic copy", work(false, () -> ClaudedroidDrive.save(mContext, true)));
        assertEquals("still only the one to recover, no empty 0-chats copy", 1, copies().size());
        write(".claudedroid/chat.json", "{\"title\":\"x\",\"items\":[]}");
        assertTrue("with a chat, the automatic copy is made", work(false, () -> ClaudedroidDrive.save(mContext, true)));
        assertEquals(2, copies().size());
    }

    @Test
    public void signInsAreSavedApartWhenTheyChange() throws Exception {
        fillHome();
        saveSignIns();
        assertEquals("without a copy they are not saved", 0, mDrive.files.size());
        saveNow();
        saveSignIns();
        assertEquals("the copy has them", 1, mDrive.files.size());
        for (String token : new String[]{"second", "third"}) {
            Thread.sleep(2);
            write(".claude/.credentials.json", "{\"claudeAiOauth\":{\"refreshToken\":\"" + token + "\"}}");
            saveSignIns();
            assertEquals("only the newest", 2, mDrive.files.size());
        }
        clearHome();
        assertEquals(0, restore(copies().get(0), null));
        assertTrue(read(".claude/.credentials.json").contains("third"));
        assertTrue(read(".claude/settings.json").contains("apiKeyHelper"));
        assertEquals("a skill", read(".claude/skills/web/SKILL.md"));
        saveNow();
        assertEquals("the new copy has them: they are not needed apart", 2, mDrive.files.size());
        assertEquals(2, copies().size());
    }

    @Test
    public void withAPasswordNothingInDriveCanBeRead() throws Exception {
        fillHome();
        saveNow();
        onThread(() -> {
            ClaudedroidDrive.setPassword(mContext, "correct horse");
            return true;
        });
        saveNow();
        List<ClaudedroidDrive.Copy> copies = copies();
        assertEquals("the one without password is deleted", 1, copies.size());
        assertTrue(copies.get(0).isClosed());
        write(".claude/.credentials.json", "{\"claudeAiOauth\":{\"refreshToken\":\"second\"}}");
        saveSignIns();
        assertEquals(2, mDrive.files.size());
        for (FakeDrive.Stored file : mDrive.files.values()) assertTrue(ClaudedroidVault.isClosed(file.data));

        assertNotNull("this phone knows it", onThread(() -> ClaudedroidDrive.unlock(mContext, copies.get(0), null)));
        clearHome();
        prefs().edit().clear().putString("account", "me@example.com").commit(); // another phone does not
        assertNull(onThread(() -> ClaudedroidDrive.unlock(mContext, copies.get(0), null)));
        assertNull(onThread(() -> ClaudedroidDrive.unlock(mContext, copies.get(0), "battery staple")));
        ClaudedroidVault.Key key = onThread(() -> ClaudedroidDrive.unlock(mContext, copies.get(0), "correct horse"));
        assertEquals(0, restore(copies.get(0), key));
        assertTrue(read(".claude/.credentials.json").contains("second"));
        assertEquals("a key", read(".ssh/id_ed25519"));
        saveNow();
        assertTrue("the copies of the new phone have the same password", copies().get(0).isClosed());
    }

    @Test
    public void copiesAreDeletedAndTheAccountIsLeft() throws Exception {
        fillHome();
        saveNow();
        write("notes.md", "another");
        saveNow();
        List<ClaudedroidDrive.Copy> copies = copies();
        onThread(() -> {
            ClaudedroidDrive.delete(mContext, copies.get(0));
            return true;
        });
        assertEquals(copies.get(1).date, prefs().getLong("date", 0));
        assertEquals(1, copies().size());
        onThread(() -> {
            ClaudedroidDrive.signOut(mContext, true);
            return true;
        });
        assertEquals(0, mDrive.files.size());
        assertFalse(ClaudedroidDrive.isSignedIn(mContext));
        assertNotNull("the same installation if it signs in again", prefs().getString("install", null));
    }

    @Test
    public void itIsNotRestoredWhileClaudeAnswersNorCancelledHalfway() throws Exception {
        fillHome();
        saveNow();
        ClaudedroidDrive.Copy copy = copies().get(0);
        java.lang.reflect.Field busy = ClaudedroidChat.class.getDeclaredField("mBusy");
        busy.setAccessible(true);
        busy.set(ClaudedroidChat.get(mContext), true);
        write("notes.md", "now");
        try {
            restore(copy, null);
            fail("It was restored");
        } catch (Exception e) {
            assertTrue(ClaudedroidDriveApi.isReason(e.getCause(), Reason.WORKING));
        }
        assertEquals("now", read("notes.md"));
        busy.set(ClaudedroidChat.get(mContext), false);

        ClaudedroidDrive.Work work = ClaudedroidDrive.begin(true, false);
        work.percent = 80;
        assertFalse(ClaudedroidDrive.cancel());
        work.percent = 30;
        assertTrue(ClaudedroidDrive.cancel());
        try {
            onThread(() -> ClaudedroidDrive.restore(mContext, copy, null));
            fail("It was not cancelled");
        } catch (Exception e) {
            assertTrue(ClaudedroidDrive.isCancel(e.getCause()));
        } finally {
            ClaudedroidDrive.end();
        }
        assertEquals("now", read("notes.md"));
    }

    // ---------------------------------------------------------------- on screen

    /** As Android runs it: it ends by itself, and tells how it went. */
    @Test
    public void theServiceWorksAndTells() throws Exception {
        fillHome();
        assertEquals(text(R.string.claudedroid_drive_saved), runService(() -> ClaudedroidDriveService.save(mContext, false)));
        assertEquals(1, mDrive.files.size());
        assertTrue(ClaudedroidDrive.describe(mContext).startsWith(mContext.getString(R.string.claudedroid_drive_last).substring(0, 5)));
        ClaudedroidDrive.Copy copy = copies().get(0);

        clearHome();
        assertEquals(text(R.string.claudedroid_drive_restored), runService(() -> ClaudedroidDriveService.restore(mContext, copy, null)));
        assertEquals("<h1>", read("web/index.html"));
        assertTrue(ClaudedroidDrive.takeRestored());

        mDrive.token = "another"; // the user took the permission away
        write("notes.md", "changed");
        assertEquals(text(R.string.claudedroid_drive_save_failed), runService(() -> ClaudedroidDriveService.save(mContext, false)));
        assertTrue(ClaudedroidDrive.needsSignIn(mContext));
        assertTrue(ClaudedroidDrive.describe(mContext).startsWith(text(R.string.claudedroid_drive_error_sign_in)));
        assertNull("told only once by the automatic one", runService(() -> ClaudedroidDriveService.save(mContext, true)));
    }

    private String text(int id) {
        return ClaudedroidLocale.getString(mContext, id);
    }

    /** @return the title of the notification it leaves, or null */
    private String runService(Runnable start) throws Exception {
        android.app.NotificationManager notifications = (android.app.NotificationManager) mContext.getSystemService(Context.NOTIFICATION_SERVICE);
        notifications.cancelAll();
        start.run();
        android.content.Intent intent = org.robolectric.Shadows.shadowOf((android.app.Application) mContext).getNextStartedService();
        org.robolectric.android.controller.ServiceController<ClaudedroidDriveService> service =
            org.robolectric.Robolectric.buildService(ClaudedroidDriveService.class, intent).create().startCommand(0, 1);
        assertNotNull("in the foreground from the start", org.robolectric.Shadows.shadowOf(service.get()).getLastForegroundNotification());
        while (ClaudedroidDrive.work() != null) {
            ShadowLooper.idleMainLooper();
            Thread.sleep(5);
        }
        ShadowLooper.idleMainLooper();
        assertTrue(org.robolectric.Shadows.shadowOf(service.get()).isStoppedBySelf());
        service.destroy();
        for (android.service.notification.StatusBarNotification notification : notifications.getActiveNotifications())
            if (notification.getId() != ClaudedroidNotifications.DRIVE_ID) return notification.getNotification().extras.getString(android.app.Notification.EXTRA_TITLE);
        return null;
    }

    @Test
    public void thePageShowsHowItGoes() throws Exception {
        fillHome();
        String texts = page();
        assertTrue(texts, texts.contains("me@example.com"));
        assertTrue(texts, texts.contains(text(R.string.claudedroid_drive_never)));
        assertTrue(texts, texts.contains(text(R.string.claudedroid_drive_auto_wifi)));
        assertTrue(texts, texts.contains(text(R.string.claudedroid_drive_password_off)));
        saveNow();
        ClaudedroidDrive.setAuto(mContext, ClaudedroidDrive.OFF);
        onThread(() -> {
            ClaudedroidDrive.setPassword(mContext, "correct horse");
            return true;
        });
        ClaudedroidDrive.begin(false, false).percent = 42;
        try {
            texts = page();
        } finally {
            ClaudedroidDrive.end();
        }
        assertTrue(texts, texts.contains(mContext.getString(R.string.claudedroid_drive_saving, 42)));
        assertTrue(texts, texts.contains(text(R.string.claudedroid_drive_auto_off)));
        assertTrue(texts, texts.contains(text(R.string.claudedroid_drive_password_on)));
        assertFalse(page().contains(text(R.string.claudedroid_drive_never)));
        prefs().edit().clear().commit();
        texts = page();
        assertTrue(texts, texts.contains(text(R.string.claudedroid_drive_sign_in)));
        assertFalse(texts, texts.contains(text(R.string.claudedroid_drive_save)));
    }

    /** All the texts of Settings > Google Drive. */
    private String page() {
        org.robolectric.android.controller.ActivityController<ClaudedroidSettingsActivity> page = org.robolectric.Robolectric.buildActivity(
            ClaudedroidSettingsActivity.class, new android.content.Intent(mContext, ClaudedroidSettingsActivity.class)
                .putExtra(ClaudedroidSettingsActivity.EXTRA_SECTION, ClaudedroidSettingsActivity.SECTION_DRIVE));
        page.setup();
        StringBuilder texts = new StringBuilder();
        texts(page.get().getWindow().getDecorView(), texts);
        page.pause().stop().destroy();
        return texts.toString();
    }

    private static void texts(android.view.View view, StringBuilder texts) {
        if (view instanceof android.widget.TextView) texts.append(((android.widget.TextView) view).getText()).append('\n');
        if (view instanceof android.view.ViewGroup)
            for (int i = 0; i < ((android.view.ViewGroup) view).getChildCount(); i++) texts(((android.view.ViewGroup) view).getChildAt(i), texts);
    }

    // ---------------------------------------------------------------- Drive

    /** The part of Drive's API the app uses, with the faults of a phone's connection. */
    private static final class FakeDrive {

        static final class Stored {
            JSONObject about;
            byte[] data = new byte[0];
            boolean done;
            long time;
        }

        final Map<String, Stored> files = Collections.synchronizedMap(new LinkedHashMap<>());
        private final Map<String, Stored> mUploads = new LinkedHashMap<>();
        /**
         * What goes wrong, one per request ("": nothing). "cut": the connection ends in the middle;
         * "busy": 503; "lost": it is done, but the answer does not arrive; "ended": the permission is not good any more; "403 reason".
         */
        final List<String> faults = Collections.synchronizedList(new ArrayList<>());
        /** The only one it takes. */
        String token = "good";
        /** The list: first an empty part, then one file in each. */
        boolean inParts;
        private ServerSocket mSocket;
        private int mLastId;

        String start() throws IOException {
            mSocket = new ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"));
            new Thread(() -> {
                while (!mSocket.isClosed()) {
                    try (Socket socket = mSocket.accept()) {
                        serve(socket);
                    } catch (Exception ignored) {} // closed, or cut on purpose
                }
            }).start();
            return "http://127.0.0.1:" + mSocket.getLocalPort();
        }

        void stop() throws IOException {
            mSocket.close();
        }

        private void serve(Socket socket) throws Exception {
            DataInputStream in = new DataInputStream(new java.io.BufferedInputStream(socket.getInputStream()));
            String[] request = line(in).split(" ");
            Map<String, String> headers = new LinkedHashMap<>();
            for (String line = line(in); !line.isEmpty(); line = line(in))
                headers.put(line.substring(0, line.indexOf(':')).toLowerCase(), line.substring(line.indexOf(':') + 1).trim());
            String fault = faults.isEmpty() ? "" : faults.remove(0);
            int length = Integer.parseInt(headers.getOrDefault("content-length", "0"));
            byte[] body = new byte[fault.equals("cut") ? length / 2 : length];
            in.readFully(body);
            if (fault.equals("busy")) {
                answer(socket, "503 Service Unavailable", "", new byte[0]);
                return;
            }
            if (fault.startsWith("403")) {
                answer(socket, "403 Forbidden", "", ("{\"error\":{\"message\":\"No\",\"errors\":[{\"reason\":\"" + fault.substring(4) + "\"}]}}").getBytes(StandardCharsets.UTF_8));
                return;
            }
            String path = request[1];
            boolean upload = path.startsWith("/session/");
            if (!upload && (fault.equals("ended") || !("Bearer " + token).equals(headers.get("authorization")))) {
                answer(socket, "401 Unauthorized", "", "{\"error\":{\"message\":\"Invalid Credentials\"}}".getBytes(StandardCharsets.UTF_8));
                return;
            }
            if (upload) {
                Stored file = mUploads.get(path);
                String range = headers.get("content-range");
                long total = Long.parseLong(range.substring(range.indexOf('/') + 1));
                if (!range.startsWith("bytes *")) {
                    int from = Integer.parseInt(range.substring(6, range.indexOf('-')));
                    if (from == file.data.length) {
                        file.data = Arrays.copyOf(file.data, from + body.length);
                        System.arraycopy(body, 0, file.data, from, body.length);
                    }
                }
                if (fault.equals("cut")) return; // what arrived is kept, as Drive does
                if (file.data.length == total && !file.done) {
                    file.done = true;
                    file.time = ++mLastId;
                    files.put("id" + mLastId, file);
                }
                if (fault.equals("lost")) return;
                if (file.done) answer(socket, "200 OK", "", "{}".getBytes(StandardCharsets.UTF_8));
                else answer(socket, "308 Resume Incomplete", file.data.length == 0 ? "" : "Range: bytes=0-" + (file.data.length - 1) + "\r\n", new byte[0]);
            } else if (request[0].equals("POST")) {
                if (fault.equals("cut")) return;
                JSONObject about = new JSONObject(new String(body, StandardCharsets.UTF_8));
                assertEquals("appDataFolder", about.getJSONArray("parents").getString(0));
                Stored file = new Stored();
                file.about = about.getJSONObject("appProperties");
                String session = "/session/" + mUploads.size();
                mUploads.put(session, file);
                answer(socket, "200 OK", "Location: http://127.0.0.1:" + mSocket.getLocalPort() + session + "\r\n", new byte[0]);
            } else if (path.startsWith("/drive/v3/files?")) {
                if (fault.equals("cut")) return;
                assertTrue(path.contains("spaces=appDataFolder"));
                JSONArray list = new JSONArray();
                String mark = "~/+=", more = "&pageToken=";
                int part = !path.contains(more) ? 0
                    : Integer.parseInt(java.net.URLDecoder.decode(path.substring(path.indexOf(more) + more.length()), "UTF-8").replace(mark, "")), i = 0;
                for (Map.Entry<String, Stored> file : files.entrySet())
                    if (!inParts || ++i == part) list.put(new JSONObject().put("id", file.getKey()).put("size", String.valueOf(file.getValue().data.length))
                        .put("md5Checksum", hex(MessageDigest.getInstance("MD5").digest(file.getValue().data))).put("appProperties", file.getValue().about));
                JSONObject answer = new JSONObject().put("files", list);
                if (inParts && part < files.size()) answer.put("nextPageToken", mark + (part + 1));
                answer(socket, "200 OK", "", answer.toString().getBytes(StandardCharsets.UTF_8));
            } else {
                String id = path.substring("/drive/v3/files/".length()).replace("?alt=media", "");
                Stored file = files.get(id);
                if (file == null) answer(socket, "404 Not Found", "", new byte[0]);
                else if (request[0].equals("DELETE")) {
                    files.remove(id);
                    answer(socket, "204 No Content", "", new byte[0]);
                } else {
                    String range = headers.get("range");
                    int from = range == null ? 0 : Integer.parseInt(range.substring(6, range.indexOf('-')));
                    String to = range == null ? "" : range.substring(range.indexOf('-') + 1);
                    byte[] part = Arrays.copyOfRange(file.data, from, to.isEmpty() ? file.data.length : Math.min(file.data.length, Integer.parseInt(to) + 1));
                    if (fault.equals("cut")) {
                        OutputStream out = socket.getOutputStream();
                        out.write((head(range == null ? "200 OK" : "206 Partial Content", "", part.length)).getBytes(StandardCharsets.UTF_8));
                        out.write(part, 0, part.length / 2);
                        out.flush();
                    } else {
                        answer(socket, range == null ? "200 OK" : "206 Partial Content", "", part);
                    }
                }
            }
        }

        private static String head(String status, String headers, int length) {
            return "HTTP/1.1 " + status + "\r\n" + headers + "Content-Length: " + length + "\r\nConnection: close\r\n\r\n";
        }

        private static void answer(Socket socket, String status, String headers, byte[] body) throws IOException {
            OutputStream out = socket.getOutputStream();
            out.write(head(status, headers, body.length).getBytes(StandardCharsets.UTF_8));
            out.write(body);
            out.flush();
        }

        private static String line(DataInputStream in) throws IOException {
            StringBuilder line = new StringBuilder();
            for (int c = in.readByte(); c != '\n'; c = in.readByte()) if (c != '\r') line.append((char) c);
            return line.toString();
        }
    }
}
