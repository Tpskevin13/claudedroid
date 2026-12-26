package com.termux.app;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Color;

import com.termux.app.ClaudedroidRules.Rule;
import com.termux.shared.termux.TermuxConstants;
import com.termux.shared.termux.shell.ClaudedroidProot;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.util.ReflectionHelpers;
import org.robolectric.util.ReflectionHelpers.ClassParameter;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/** v3.8: safe mode, backups with a password, the preview of tables, the filters of the search, and the bugs fixed with them. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28, application = android.app.Application.class)
public class ClaudedroidSafetyTest {

    @org.junit.Rule public final TemporaryFolder folder = new TemporaryFolder();
    private final Context mContext = RuntimeEnvironment.getApplication();
    private final File mHome = new File(TermuxConstants.TERMUX_HOME_DIR_PATH);

    @Before
    @After
    public void clear() {
        ClaudedroidChats.flush();
        ReflectionHelpers.setStaticField(ClaudedroidChat.class, "sInstance", null);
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

    // ---------------------------------------------------------------- safe mode

    private List<String> denied(String project) throws Exception {
        JSONArray deny = new JSONObject(ClaudedroidRules.settings(mContext, project)).getJSONObject("permissions").getJSONArray("deny");
        String[] rules = new String[deny.length()];
        for (int i = 0; i < rules.length; i++) rules[i] = deny.getString(i);
        return Arrays.asList(rules);
    }

    @Test
    public void rulesAreOfEachProject() throws Exception {
        assertNull(ClaudedroidRules.settings(mContext, "web"));
        assertTrue(ClaudedroidRules.claudeArguments(mContext, "web").isEmpty());
        assertNull(ClaudedroidRules.settingsFile(mContext, "web"));

        ClaudedroidRules.set(mContext, "web", Arrays.asList(Rule.PUBLISH, Rule.DELETE));
        assertEquals(Arrays.asList(Rule.DELETE, Rule.PUBLISH), ClaudedroidRules.get(mContext, "web")); // always in the same order
        assertTrue(ClaudedroidRules.get(mContext, "other").isEmpty());
        List<String> denied = denied("web");
        assertTrue(denied.containsAll(Arrays.asList("Bash(rm *)", "Bash(git push *)", "Bash(git -* push)", "Artifact")));
        assertFalse(denied.contains("WebSearch"));

        List<String> arguments = ClaudedroidRules.claudeArguments(mContext, "web");
        assertEquals("--settings", arguments.get(0));
        assertEquals(arguments.get(1), ClaudedroidTheme.readFile(ClaudedroidRules.settingsFile(mContext, "web")));

        ClaudedroidRules.forget(mContext, "web");
        assertTrue(ClaudedroidRules.get(mContext, "web").isEmpty());
    }

    /** What can do the same by another way is stopped too: the user's servers, the account's connectors, root. */
    @Test
    public void rulesStopTheOtherWays() throws Exception {
        mContext.getSharedPreferences("claudedroid_mcp", Context.MODE_PRIVATE).edit()
            .putString("servers", "[{\"name\":\"mine\",\"url\":\"https://example.com\"}]").commit();
        ClaudedroidRules.set(mContext, "a", Collections.singletonList(Rule.INTERNET));
        assertTrue(denied("a").containsAll(Arrays.asList("mcp__mine", "mcp__claude_ai_*", "WebFetch", "Bash(curl *)")));
        assertFalse("the phone is not the internet", denied("a").contains("mcp__phone"));
        ClaudedroidRules.set(mContext, "a", Collections.singletonList(Rule.READ));
        assertTrue(denied("a").containsAll(Arrays.asList("Bash", "Edit", "Write", "NotebookEdit", "mcp__power")));
        ClaudedroidRules.set(mContext, "a", Collections.singletonList(Rule.PHONE));
        assertEquals(Arrays.asList("mcp__phone", "mcp__power"), denied("a"));
        ClaudedroidRules.set(mContext, "a", Arrays.asList(Rule.values()));
        for (String rule : denied("a")) assertTrue(rule, rule.matches("[A-Za-z_*]+|Bash\\([^()]+\\)"));

        assertTrue(ClaudedroidRules.isBlocked("Permission to use Bash with command rm -rf x has been denied."));
        assertFalse(ClaudedroidRules.isBlocked("rm: cannot remove 'x': Permission denied"));
        mContext.getSharedPreferences("claudedroid_mcp", Context.MODE_PRIVATE).edit().clear().commit();
    }

    // ---------------------------------------------------------------- backups

    private static byte[] all(InputStream in) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buffer = new byte[4096];
        for (int read; (read = in.read(buffer)) != -1; ) out.write(buffer, 0, read);
        return out.toByteArray();
    }

    /** As Settings does it: the zip goes closed into the file, and comes back whole with its password only. */
    @Test
    public void aBackupWithAPassword() throws Exception {
        write(".claudedroid/chat.json", "{\"title\":\"The chat\",\"items\":[{\"type\":\"USER\",\"text\":\"hello\"}]}");
        ClaudedroidRules.set(mContext, "general", Collections.singletonList(Rule.DELETE));
        ByteArrayOutputStream file = new ByteArrayOutputStream();
        OutputStream target = ClaudedroidVault.close(new java.io.BufferedOutputStream(file), ClaudedroidVault.newKey("contraseña", 10));
        assertEquals(1, ClaudedroidBackup.write(mContext, target, false).chats);
        byte[] closed = file.toByteArray();
        assertTrue(ClaudedroidVault.isClosed(closed));
        assertFalse(new String(closed, StandardCharsets.ISO_8859_1).contains("manifest"));

        delete(mHome);
        ClaudedroidRules.forget(mContext, "general");
        File saved = folder.newFile("copy.cdvault");
        java.nio.file.Files.write(saved.toPath(), closed);
        assertNull(ClaudedroidVault.open("another", closed));
        try (InputStream in = ClaudedroidVault.open(saved, ClaudedroidVault.open("contraseña", closed))) {
            assertEquals(0, ClaudedroidBackup.restore(mContext, in));
        }
        assertEquals("The chat", new JSONObject(read(".claudedroid/chat.json")).getString("title"));
        assertEquals(Collections.singletonList(Rule.DELETE), ClaudedroidRules.get(mContext, "general")); // safe mode comes back too
        ClaudedroidRules.forget(mContext, "general");

        closed[closed.length / 2] ^= 1;
        java.nio.file.Files.write(saved.toPath(), closed);
        try (InputStream in = ClaudedroidVault.open(saved, ClaudedroidVault.open("contraseña", closed))) {
            all(in);
            fail("A damaged backup was taken as good");
        } catch (IOException expected) {}
    }

    /** While a copy replaces the chats nothing is sent: it would be lost with them. */
    @Test
    public void nothingIsSentWhileACopyComesBack() {
        ClaudedroidChat chat = ClaudedroidChat.get(mContext);
        assertTrue(ClaudedroidChat.stopToRestore(mContext));
        assertTrue(ClaudedroidChat.isRestoring());
        assertFalse(chat.send("hello", Collections.emptyList(), Collections.emptyList()));
        assertEquals(0, chat.getItems().size());
        ClaudedroidChat.restoreCancelled();
        assertFalse(ClaudedroidChat.isRestoring());
        assertTrue(ClaudedroidChat.stopToRestore(mContext));
        ClaudedroidChat.reload(mContext);
        assertFalse(ClaudedroidChat.isRestoring());
    }

    // ---------------------------------------------------------------- tables, texts and pdf

    private static String cells(String text) {
        StringBuilder cells = new StringBuilder();
        for (List<String> row : ClaudedroidCsv.parse(text).rows) cells.append(String.join("|", row)).append('/');
        return cells.toString();
    }

    @Test
    public void tablesAreRead() {
        assertEquals("a|b/1|2/", cells("a,b\r\n1,2\r\n"));
        assertEquals("a|b, c/say \"hi\"|two\nlines/", cells("a,\"b, c\"\n\"say \"\"hi\"\"\",\"two\nlines\""));
        assertEquals("nombre|precio/pan|1,50/", cells("nombre;precio\npan;1,50\n"));
        assertEquals("1,5|2,5|3,5/", cells("1,5;2,5;3,5\n")); // decimals with a comma, without titles
        assertEquals("1|2|3/", cells("1,2,3\n"));
        assertEquals("a|b/", cells("a\tb"));
        assertEquals("a,b|c/", cells("sep=;\r\na,b;c\r\n"));
        assertEquals("a|b/", cells("\uFEFFa,b\n\n"));
        assertEquals("a|/|b/", cells("a,\n,b"));
        assertEquals("a|b/", cells("\r\n\r\na;b\r\n"));
        assertEquals("", cells(""));
    }

    @Test
    public void tablesFromWindowsAndLongOnes() throws Exception {
        File file = folder.newFile("a.CSV");
        assertTrue(ClaudedroidCsv.isTable(file));
        assertFalse(ClaudedroidCsv.isTable(new File("csv.txt")));
        java.nio.file.Files.write(file.toPath(), "año;€\n".getBytes(Charset.forName("windows-1252")));
        assertEquals(Arrays.asList("año", "€"), ClaudedroidCsv.read(file).rows.get(0));

        StringBuilder text = new StringBuilder();
        for (int i = 0; i <= ClaudedroidCsv.MAX_ROWS; i++) text.append(i).append(",x\n");
        ClaudedroidCsv table = ClaudedroidCsv.parse(text.toString());
        assertTrue(table.cut);
        assertEquals(ClaudedroidCsv.MAX_ROWS, table.rows.size());
        text.setLength(0);
        while (text.length() <= ClaudedroidCsv.MAX_BYTES) text.append("a line of some length,ñ\n");
        java.nio.file.Files.write(file.toPath(), text.toString().getBytes(StandardCharsets.UTF_8));
        table = ClaudedroidCsv.read(file);
        assertTrue(table.cut);
        assertEquals("ñ", table.rows.get(table.rows.size() - 1).get(1)); // no half letter at the end
    }

    /** A file cannot put code in the page. */
    @Test
    public void tablesAreOnlyText() {
        String page = ClaudedroidCsv.parse("<script>alert(1)</script>,\"<img src=x onerror=\"\"a()\"\">\"\n5,&amp;").toHtml(Color.BLACK, Color.WHITE, Color.GRAY, Color.DKGRAY, "<b>");
        assertFalse(page.contains("<script") || page.contains("<img") || page.contains("<b>"));
        assertTrue(page.contains("&lt;script&gt;") && page.contains("&amp;amp;") && page.contains("<td class=\"n\">5</td>"));
        for (String number : new String[]{"5", "-1.234,56", "$ 20", "12%", "+3"}) assertTrue(number, ClaudedroidCsv.isNumber(number));
        for (String other : new String[]{"", "a5", "2026-12-26", "-"}) assertFalse(other, ClaudedroidCsv.isNumber(other));
    }

    @Test
    public void whatIsAPdf() throws Exception {
        File file = folder.newFile("x.pdf");
        assertFalse(ClaudedroidPdf.isPdf(file));
        ClaudedroidTheme.writeFile(file, "%PDF-1.7\n");
        assertTrue(ClaudedroidPdf.isPdf(file));
        ClaudedroidTheme.writeFile(file, "<html>");
        assertFalse(ClaudedroidPdf.isPdf(file));
    }

    /** It only says "there is more" when there is. */
    @Test
    public void longTextsAreCut() throws Exception {
        File file = folder.newFile("log.txt");
        int most = ReflectionHelpers.getStaticField(ClaudedroidWebActivity.class, "MAX_TEXT");
        char[] text = new char[most];
        Arrays.fill(text, 'x');
        ClaudedroidTheme.writeFile(file, new String(text));
        assertEquals(most, ClaudedroidWebActivity.readText(file, "MORE").length());
        ClaudedroidTheme.writeFile(file, new String(text) + "y");
        String cut = ClaudedroidWebActivity.readText(file, "MORE");
        assertTrue(cut.endsWith("x\n\nMORE"));
        assertNull(ClaudedroidWebActivity.readText(new File(folder.getRoot(), "none"), "MORE"));
    }

    // ---------------------------------------------------------------- the search

    @Test
    public void searchFilters() {
        long day = 24 * 3600_000L, now = 1_800_000_000_000L;
        ClaudedroidChats.Saved recent = new ClaudedroidChats.Saved("web", new File("1"), "t", now - 2 * day, 0, false, false, "", false);
        ClaudedroidChats.Saved old = new ClaudedroidChats.Saved("general", new File("2"), "t", now - 40 * day, 0, false, false, "", false);
        ClaudedroidChatMenu.Filter filter = new ClaudedroidChatMenu.Filter();
        assertFalse(filter.isOn());
        assertTrue(filter.accepts(recent, now) && filter.accepts(old, now));
        filter.days = 30;
        assertTrue(filter.isOn() && filter.accepts(recent, now));
        assertFalse(filter.accepts(old, now));
        filter.days = 0;
        filter.projectId = "general";
        assertTrue(filter.isOn() && filter.accepts(old, now));
        assertFalse(filter.accepts(recent, now));
    }

    // ---------------------------------------------------------------- bugs

    /** A command of many short lines is not allowed without a way to read all of it. */
    @Test
    public void shortTextsWithManyLines() {
        assertTrue(ClaudedroidToolText.isShownWhole(""));
        assertTrue(ClaudedroidToolText.isShownWhole("ls -la"));
        assertTrue(ClaudedroidToolText.isShownWhole("1\n2\n3\n4\n5\n6\n7\n8"));
        assertFalse(ClaudedroidToolText.isShownWhole("1\n2\n3\n4\n5\n6\n7\n8\nrm -rf ~"));
        char[] line = new char[241];
        Arrays.fill(line, 'x');
        assertFalse(ClaudedroidToolText.isShownWhole(new String(line)));
    }

    /** The list of projects does not disappear without a trace if its file is damaged. */
    @Test
    public void aDamagedListIsKept() {
        String damaged = "{\"projects\":[{\"id\":\"web\",\"na";
        write(".claudedroid/projects.json", damaged);
        assertEquals(1, ClaudedroidProjects.list(mContext).size());
        ClaudedroidProjects.setCurrent(mContext, ClaudedroidProjects.GENERAL);
        assertEquals(damaged, read(".claudedroid/projects.json.damaged"));
        assertNotEquals(damaged, read(".claudedroid/projects.json"));
        ClaudedroidProjects.setCurrent(mContext, ClaudedroidProjects.GENERAL); // a good one does not replace what was kept
        assertEquals(damaged, read(".claudedroid/projects.json.damaged"));
    }

    /** Before anything is added, or a commit that could not be made cannot be repeated. */
    @Test
    public void whoMakesACommitIsLookedAtFirst() {
        int known = ClaudedroidGit.COMMIT_SOME.indexOf("GIT_COMMITTER_IDENT"), add = ClaudedroidGit.COMMIT_SOME.indexOf("git add");
        assertTrue(known > 0 && add > known);
    }

    /** The bar of the installation goes by the real size, which grows with each version. */
    @Test
    public void sizeOfClaudeCode() throws Exception {
        assertEquals("2.1.358", ClaudedroidInstaller.downloadedVersion("  > downloading 2.1.358 linux-arm64 binary (~233 MB)"));
        assertNull(ClaudedroidInstaller.downloadedVersion("[claudedroid] downloading the installer"));
        assertNull(ClaudedroidInstaller.downloadedVersion("downloading ../../x linux-arm64 binary"));
        assertEquals(350676552L, ClaudedroidInstaller.binarySize("{\"version\":\"2.1.358\",\"platforms\":{\"darwin-arm64\":{\"size\":1},\"linux-arm64\":{\"binary\":\"claude\",\"size\":350676552}}}"));
    }

    /** Claude Code crashes inside proot with ANDROID_ROOT (Bun 1.5.0). */
    @Test
    public void prootWithoutAndroidRoot() throws Exception {
        File proot = new File(ClaudedroidProot.getProotDirPath());
        assertTrue(proot.isDirectory() || proot.mkdirs());
        for (String name : new String[]{"proot", "loader"}) {
            File file = new File(proot, name);
            assertTrue((file.isFile() || file.createNewFile()) && file.setExecutable(true));
        }
        ClaudedroidProot.Command command = ClaudedroidProot.wrap(TermuxConstants.TERMUX_BIN_PREFIX_DIR_PATH + "/bash", null,
            new String[]{"bash"}, new String[]{"ANDROID_ROOT=/system", "ANDROID_DATA=/data", "TERM=dumb"});
        delete(proot);
        List<String> environment = Arrays.asList(command.environment);
        assertTrue(environment.contains("ANDROID_DATA=/data") && environment.contains("TERM=dumb"));
        for (String entry : environment) assertFalse(entry, entry.startsWith("ANDROID_ROOT="));
    }

    /** What the installer puts around Claude Code is renewed too, not only Claude Code. */
    @Test
    public void olderInstallations() throws Exception {
        String record = ".local/share/claude/.cca-version";
        assertFalse(ClaudedroidInstaller.isOutdated()); // nothing installed: nothing to renew
        write(".claudedroid/installed", "");
        assertTrue(ClaudedroidInstaller.isOutdated()); // before 3.1.0 it was not written anywhere
        write(record, "3.0.9\n");
        assertTrue(ClaudedroidInstaller.isOutdated());
        write(record, ClaudedroidInstaller.INSTALLER_VERSION + "\n");
        assertFalse(ClaudedroidInstaller.isOutdated());
        write(record, "4.0.0\n"); // renewed by hand in the terminal
        assertFalse(ClaudedroidInstaller.isOutdated());
        // The one that is downloaded is the one that is expected, or it would be offered for ever.
        try (InputStream in = mContext.getAssets().open("install-claude.sh")) {
            byte[] script = new byte[in.available()];
            assertEquals(script.length, in.read(script));
            assertTrue(new String(script, StandardCharsets.UTF_8).contains("(v" + ClaudedroidInstaller.INSTALLER_VERSION + ")"));
        }
    }

    /** The launcher of 3.1.0 checks its libraries, and does not start Remote Control if they are replaced. */
    @Test
    public void remoteControlKeepsTheLibrariesOfTheInstaller() throws Exception {
        File prefix = folder.newFolder("usr");
        assertEquals(0, ClaudedroidRemote.preloadBinds(prefix).length);
        File libraries = new File(prefix, "libexec/claude-code-android");
        assertTrue(libraries.mkdirs() && new File(libraries, "execpath.so").createNewFile());
        String[] binds = ClaudedroidRemote.preloadBinds(prefix); // before 3.1.0
        assertEquals(1, binds.length);
        assertTrue(binds[0], binds[0].endsWith("libtermux-exec-ld-preload.so"));
        assertTrue(new File(libraries, "launcher-redirect.so").createNewFile());
        assertEquals(0, ClaudedroidRemote.preloadBinds(prefix).length);
    }

    /** Restoring a copy does not take away what makes Claude Code work on this phone, nor bring another phone's. */
    @Test
    public void settingsOfThisPhone() throws Exception {
        String saved = "{\"model\":\"opus\",\"env\":{\"LD_PRELOAD\":\"/other.so\",\"USE_BUILTIN_RIPGREP\":\"0\",\"MINE\":\"1\"},\"hooks\":{\"a\":1}}";
        String mine = "{\"model\":\"sonnet\",\"env\":{\"LD_PRELOAD\":\"/this.so\"},\"apiKeyHelper\":\"cat key\"}";
        JSONObject some = new JSONObject(ClaudedroidBackup.settingsOfThisPhone(saved, mine, false));
        assertEquals("opus", some.getString("model"));
        assertEquals("cat key", some.getString("apiKeyHelper"));
        assertEquals(1, some.getJSONObject("env").length());
        assertEquals("/this.so", some.getJSONObject("env").getString("LD_PRELOAD"));
        assertFalse(some.has("hooks")); // the copy's: never run without asking
        JSONObject all = new JSONObject(ClaudedroidBackup.settingsOfThisPhone(saved, mine, true));
        assertEquals("/this.so", all.getJSONObject("env").getString("LD_PRELOAD"));
        assertEquals("1", all.getJSONObject("env").getString("MINE"));
        assertFalse(all.getJSONObject("env").has("USE_BUILTIN_RIPGREP"));
        assertTrue(all.has("hooks"));
        assertFalse(new JSONObject(ClaudedroidBackup.settingsOfThisPhone("{\"env\":{\"LD_PRELOAD\":\"/other.so\"}}", null, true)).has("env"));
        assertNull(ClaudedroidBackup.settingsOfThisPhone("not json", mine, true));
    }

    /** What is transparent does not come out black. */
    @Test
    public void transparentPictures() {
        Bitmap clear = Bitmap.createBitmap(4, 4, Bitmap.Config.ARGB_8888);
        clear.setHasAlpha(true);
        Bitmap white = ClaudedroidImages.onWhite(clear);
        assertTrue(white != clear && white.getWidth() == 4 && white.getHeight() == 4); // the canvas of the tests does not mix colors: only that there is another
        Bitmap photo = Bitmap.createBitmap(4, 4, Bitmap.Config.RGB_565);
        photo.setHasAlpha(false);
        assertSame(photo, ClaudedroidImages.onWhite(photo));
    }

    private static String message(int number) {
        return "{\"type\":\"user\",\"entrypoint\":\"remote-control\",\"timestamp\":\"2026-12-19T16:42:09.736Z\",\"message\":{\"content\":\"message " + number + "\"}}\n";
    }

    /** In a chat of more messages than are kept, a new one is noticed all the same. */
    @Test
    public void newMessagesInALongRemoteChat() throws Exception {
        File project = folder.newFolder("web");
        File sessions = ReflectionHelpers.callStaticMethod(ClaudedroidRemoteChats.class, "getTranscriptDirectory", ClassParameter.from(File.class, project));
        File transcript = new File(sessions, "s1.jsonl");
        StringBuilder text = new StringBuilder();
        for (int i = 0; i < 230; i++) text.append(message(i));
        long now = System.currentTimeMillis();
        ClaudedroidTheme.writeFile(transcript, text.toString());
        assertTrue(transcript.setLastModified(now - 60_000));
        assertFalse("the first look", ClaudedroidRemoteChats.sync("web", project));

        File chat = ClaudedroidProjects.getHistoryDirectory("web").listFiles()[0];
        JSONObject saved = new JSONObject(ClaudedroidTheme.readFile(chat)).put("order", 5); // the user moved it
        assertEquals(200, saved.getJSONArray("items").length());
        ClaudedroidTheme.writeFile(chat, saved.toString());
        ClaudedroidTheme.writeFile(transcript, text + "{\"type\":\"other\"}\n");
        assertTrue(transcript.setLastModified(now - 40_000));
        assertFalse("nothing new", ClaudedroidRemoteChats.sync("web", project));
        assertEquals(5, new JSONObject(ClaudedroidTheme.readFile(chat)).getLong("order"));

        ClaudedroidTheme.writeFile(transcript, text + message(230));
        assertTrue(transcript.setLastModified(now - 20_000));
        assertTrue("a new message", ClaudedroidRemoteChats.sync("web", project));
        assertFalse(new JSONObject(ClaudedroidTheme.readFile(chat)).has("order")); // it goes up in the menu
    }
}
