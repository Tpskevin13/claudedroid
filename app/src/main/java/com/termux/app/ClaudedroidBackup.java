package com.termux.app;

import android.content.Context;
import android.content.SharedPreferences;

import androidx.annotation.Nullable;

import com.termux.BuildConfig;
import com.termux.shared.logger.Logger;
import com.termux.shared.termux.TermuxConstants;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

/**
 * Claudedroid: backup and restore, to move to another phone or keep a copy.
 *
 * The backup is a .zip with the chats (open and earlier ones, with their attachments), the
 * projects list, the profile, the Claude instructions and settings, and the app's settings;
 * optionally the projects' files. Never in it: the Claude and GitHub sign-ins, API keys, the "Use
 * from computer" key, the MCP servers (they can hold tokens) or the lock. Parts of Claude Code's
 * settings.json that run commands or hold secrets (hooks, env...) are left out when saving and
 * when restoring, so a backup from somewhere else cannot run anything.
 *
 * The complete copy ({@link #everything}) also has the sign-ins and the rest of the home folder,
 * for another phone to go on where this one was. It goes only to the user's own Google Drive
 * ({@link ClaudedroidDrive}), and only what comes from there is restored whole.
 *
 * Everything here runs off the main thread.
 */
final class ClaudedroidBackup {

    private static final String LOG_TAG = "ClaudedroidBackup";
    /** The first entry of the zip: what the backup has. */
    static final String MANIFEST = "claudedroid-backup.json";
    private static final int FORMAT = 1;

    /** Scheduled tasks: restored turned off, or two phones would run the same ones. */
    private static final String SCHEDULES = ".claudedroid/schedules.json";
    /** Files and folders of the home folder that are saved. */
    private static final String[] HOME_FILES = {
        ".claudedroid/chat.json", ".claudedroid/projects.json", ".claudedroid/profile.md", ".claude/CLAUDE.md",
        ClaudedroidStyle.FILE, ClaudedroidBackup.SCHEDULES, ClaudedroidUsage.FILE};
    private static final String[] HOME_FOLDERS = {
        ".claudedroid/chats/", ".claudedroid/history/", ".claudedroid/attachments/"};
    private static final String[] SKILL_FOLDERS = {".claude/skills/", ".claude/agents/"};
    /** In the zip: the attachments that are in the phone's storage (see ClaudedroidImages). */
    private static final String ATTACHMENTS = "attachments/";
    private static final String CLAUDE_SETTINGS = ".claude/settings.json";
    /** settings.json keys that run commands or hold secrets. */
    private static final String[] UNSAFE_SETTINGS = {
        "hooks", "env", "apiKeyHelper", "statusLine", "awsAuthRefresh", "awsCredentialExport",
        "otelHeadersHelper", "forceLoginMethod", "mcpServers", "enabledMcpjsonServers"};
    /** In "env" of settings.json: what the installer of Claude Code sets for each phone. */
    private static final String[] INSTALLER_ENV = {"LD_PRELOAD", "USE_BUILTIN_RIPGREP"};

    /** App settings saved, by preferences file: the keys, or null for all of them. */
    private static final String[][] PREFS = {
        {"claudedroid", "theme", "language", "default_mode", "effort", "model", "phrases"},
        {"claudedroid_options"},
        {ClaudedroidRules.PREFS},
        {"claudedroid_phone", "ask"},
        {"claudedroid_security", "lock_timeout_ms", "hide_screen", "notification_buttons", "private_notifications"},
    };

    private static final String CLAUDE_JSON = ".claude.json";
    /** What says which phone it is, in .claude.json: two phones must not say they are the same one. */
    private static final String[] DEVICE_KEYS = {"machineID", "remoteControlMachineId"};
    /** The sign-ins, only in the complete copy. Claude Code renews its own every few hours: they are saved apart too. */
    private static final Set<String> ACCOUNTS = new java.util.LinkedHashSet<>(Arrays.asList(
        ".claude/.credentials.json", ".claudedroid/api-key", ".config/gh/hosts.yml", ".git-credentials",
        ".gitconfig", CLAUDE_SETTINGS, CLAUDE_JSON));
    /** The MCP servers, with their tokens. */
    private static final String[][] ACCOUNT_PREFS = {{"claudedroid_mcp"}};
    private static final String[][] OTHER_PREFS = {{"claudedroid_tutorial"}};
    /** Of the home folder, not in the complete copy. */
    private static final Set<String> LEFT_OUT = new HashSet<>(Arrays.asList(
        // Programs, and what they download again.
        ".local", ".cache", ".npm", ".gradle", ".android", ".m2", ".cargo", ".rustup", ".nvm", ".bun", "go/pkg",
        // What belongs to this phone, or the app writes each time.
        ".claudedroid/installed", ".claudedroid/install.log", ".claudedroid/tools.log", ".claudedroid/bin",
        ".claudedroid/login-url", ".claudedroid/commands", ".claudedroid/commands.json", ".claudedroid/models.json",
        ".claudedroid/mcp.json", ".claudedroid/current-dir",
        // Claude Code's temporary files.
        ".claude/backups", ".claude/bridge-spawn", ".claude/cache", ".claude/debug", ".claude/downloads", ".claude/ide",
        ".claude/session-env", ".claude/sessions", ".claude/shell-snapshots", ".claude/spares", ".claude/state",
        ".claude/statsig", ".claude/telemetry", ".claude/.last-cleanup", ".claude/.last-update-result.json"));

    /** Project folders that are never worth copying (they are made again). */
    private static final Set<String> SKIPPED_FOLDERS = new HashSet<>(Arrays.asList(
        "node_modules", ".gradle", "__pycache__", ".venv", "venv", ".cache", ".next", ".pytest_cache"));
    /** Bigger files are left out of a backup, and of a complete copy. */
    private static final long MAX_FILE = 50L * 1024 * 1024, MAX_FILE_COMPLETE = 200L * 1024 * 1024;
    /** In a zip entry: the file is a program or a script (its permission to run is not in a zip). */
    private static final byte[] EXECUTABLE = {'C', 'D', 1, 0, 1};

    private ClaudedroidBackup() {}

    /** What a backup has, from its manifest. */
    static final class Summary {
        final String version;
        final long date;
        final int chats;
        final int projects;
        final boolean projectFiles;

        Summary(JSONObject manifest) {
            version = manifest.optString("version");
            date = manifest.optLong("date");
            chats = manifest.optInt("chats");
            projects = manifest.optInt("projects");
            projectFiles = manifest.optBoolean("project_files");
        }
    }

    /** Result of saving: how many chats and the zip's size. */
    static final class Saved {
        final int chats;
        final long bytes;

        Saved(int chats, long bytes) {
            this.chats = chats;
            this.bytes = bytes;
        }
    }

    // ---------------------------------------------------------------- saving

    static Saved write(Context context, OutputStream target, boolean projectFiles) throws IOException, JSONException {
        Content content = new Content(context, projectFiles, MAX_FILE, PREFS);
        File home = home();
        for (String name : HOME_FILES) content.add("home/" + name, new File(home, name));
        for (String name : HOME_FOLDERS) content.addFolder("home/" + name, new File(home, name), "", (path, file) -> false);
        for (String name : SKILL_FOLDERS) // their texts: what runs is only in the complete copy
            content.addFolder("home/" + name, new File(home, name), "", (path, file) -> file.isFile() && !file.getName().endsWith(".md"));
        String safe = safeSettings(ClaudedroidTheme.readFile(new File(home, CLAUDE_SETTINGS)));
        if (safe != null) content.items.add(new Item("home/" + CLAUDE_SETTINGS, null, safe.getBytes(StandardCharsets.UTF_8)));
        content.addAttachments();
        if (projectFiles) content.addProjects();
        return new Saved(content.chats, content.write(target, null));
    }

    /** The complete copy. @param projectFiles also the files of the projects, and the ones at sight in the home folder */
    static Content everything(Context context, boolean projectFiles) throws IOException, JSONException {
        Content content = new Content(context, projectFiles, MAX_FILE_COMPLETE, PREFS, ACCOUNT_PREFS, OTHER_PREFS);
        Set<File> apart = new HashSet<>(); // projects inside the home folder
        for (ClaudedroidProjects.Project project : content.list)
            if (!project.isGeneral()) apart.add(project.getDirectory().getCanonicalFile());
        File home = home().getCanonicalFile();
        content.addFolder("home/", home, "", (path, file) -> LEFT_OUT.contains(path)
            || !projectFiles && !path.startsWith(".")
            || file.isDirectory() && (SKIPPED_FOLDERS.contains(file.getName()) || apart.contains(file)));
        content.addAttachments();
        if (projectFiles) content.addProjects();
        return content;
    }

    /** Only the sign-ins. */
    static Content accounts(Context context) throws JSONException {
        Content content = new Content(context, false, MAX_FILE, ACCOUNT_PREFS);
        for (String name : ACCOUNTS) content.add("home/" + name, new File(home(), name));
        return content;
    }

    private static File home() {
        return new File(TermuxConstants.TERMUX_HOME_DIR_PATH);
    }

    interface Progress {
        /** Called often, with bytes. It can throw to stop the work. */
        void at(long done, long total) throws IOException;
    }

    private interface Filter {
        /** @param path from the folder that is copied: "src/main.c" */
        boolean leavesOut(String path, File file);
    }

    /** A file for the zip. */
    private static final class Item {
        final String name;
        @Nullable final File file;
        /** Its content, when it is not the file's as it is. */
        @Nullable final byte[] data;

        Item(String name, @Nullable File file, @Nullable byte[] data) {
            this.name = name;
            this.file = file;
            this.data = data;
        }
    }

    /** What goes in a copy. It is found before writing it, to know its size and whether it changed since the last one. */
    static final class Content {
        final int chats;
        final int projects;
        /** Before compressing. */
        long bytes;
        /** Files left out for being too big. */
        int tooBig;
        private final long maxFile;
        private final List<ClaudedroidProjects.Project> list;
        private final List<Item> items = new ArrayList<>();
        private final JSONObject manifest;
        private final String prefs;

        private Content(Context context, boolean projectFiles, long maxFile, String[][]... prefs) throws JSONException {
            ClaudedroidChats.flush();
            this.maxFile = maxFile;
            list = ClaudedroidProjects.list(context);
            chats = countChats(home());
            projects = list.size() - 1; // not General
            JSONObject saved = new JSONObject();
            for (String[][] some : prefs) addPrefs(context, saved, some);
            this.prefs = saved.toString();
            JSONArray projectList = new JSONArray();
            for (ClaudedroidProjects.Project project : list)
                if (!project.isGeneral()) projectList.put(new JSONObject().put("id", project.id).put("path", project.path));
            manifest = new JSONObject()
                .put("app", "claudedroid")
                .put("format", FORMAT)
                .put("version", BuildConfig.VERSION_NAME)
                .put("date", System.currentTimeMillis())
                .put("chats", chats)
                .put("projects", projects)
                .put("project_files", projectFiles)
                .put("prefs", saved)
                .put("project_list", projectList);
        }

        private void add(String name, File file) {
            if (!file.isFile()) return;
            long length = file.length();
            if (length > maxFile) {
                tooBig++;
                return;
            }
            bytes += length;
            items.add(new Item(name, file, null));
        }

        /** A folder's files, without links: they could point anywhere. */
        private void addFolder(String prefix, File folder, String path, Filter filter) {
            File[] files = folder.listFiles();
            if (files == null) return;
            Arrays.sort(files); // the same order each time, to compare
            for (File file : files) {
                String filePath = path + file.getName();
                if (filter.leavesOut(filePath, file) || isLink(file)) continue;
                if (file.isDirectory()) addFolder(prefix, file, filePath + "/", filter);
                else add(prefix + filePath, file);
            }
        }

        /** The ones in the phone's storage; the private folder's are in the home folder. */
        private void addAttachments() {
            File folder = ClaudedroidImages.getDirectory();
            if (!folder.equals(ClaudedroidImages.getPrivateDirectory())) addFolder(ATTACHMENTS, folder, "", (path, file) -> false);
        }

        private void addProjects() {
            for (ClaudedroidProjects.Project project : list)
                if (!project.isGeneral())
                    addFolder("projects/" + project.id + "/", project.getDirectory(), "",
                        (path, file) -> file.isDirectory() && SKIPPED_FOLDERS.contains(file.getName()));
        }

        /** The same while nothing changes (by the files' dates and sizes; with their content, for a few small ones). */
        String fingerprint(boolean byContent) {
            try {
                MessageDigest digest = MessageDigest.getInstance("SHA-256");
                digest.update(prefs.getBytes(StandardCharsets.UTF_8));
                for (Item item : items) {
                    if (byContent && item.name.equals("home/" + CLAUDE_JSON)) continue; // it changes all the time: counters, dates
                    String what = item.file == null || byContent ? "" : " " + item.file.length() + " " + item.file.lastModified();
                    digest.update((item.name + what + "\n").getBytes(StandardCharsets.UTF_8));
                    if (item.data != null) digest.update(item.data);
                    else if (byContent && item.file != null) digest.update(String.valueOf(ClaudedroidTheme.readFile(item.file)).getBytes(StandardCharsets.UTF_8));
                }
                return new java.math.BigInteger(1, digest.digest()).toString(16);
            } catch (java.security.NoSuchAlgorithmException e) {
                throw new IllegalStateException(e);
            }
        }

        /** Writes the zip. @return its size */
        long write(OutputStream target, @Nullable Progress progress) throws IOException {
            CountingStream counter = new CountingStream(target);
            try (ZipOutputStream zip = new ZipOutputStream(counter)) {
                put(zip, MANIFEST, manifest.toString().getBytes(StandardCharsets.UTF_8));
                long done = 0;
                for (Item item : items) {
                    if (item.data != null) put(zip, item.name, item.data);
                    else if (item.file != null) done = putFile(zip, item.name, item.file, done, bytes, progress);
                }
            }
            return counter.count;
        }
    }

    private static int countChats(File home) {
        int chats = new File(home, ".claudedroid/chat.json").isFile() ? 1 : 0;
        File[] open = new File(home, ".claudedroid/chats").listFiles((dir, name) -> name.endsWith(".json"));
        if (open != null) chats += open.length;
        File[] projects = new File(home, ".claudedroid/history").listFiles(File::isDirectory);
        if (projects != null)
            for (File project : projects) {
                for (File folder : new File[]{project, ClaudedroidProjects.getArchiveDirectory(project.getName())}) {
                    File[] files = folder.listFiles((dir, name) -> name.endsWith(".json"));
                    if (files != null) chats += files.length;
                }
            }
        return chats;
    }

    private static void addPrefs(Context context, JSONObject all, String[][] prefs) throws JSONException {
        for (String[] entry : prefs) {
            Map<String, ?> values = context.getSharedPreferences(entry[0], Context.MODE_PRIVATE).getAll();
            Set<String> keys = entry.length > 1 ? new HashSet<>(Arrays.asList(entry).subList(1, entry.length)) : null;
            JSONObject file = new JSONObject();
            for (Map.Entry<String, ?> value : values.entrySet()) {
                if (keys != null && !keys.contains(value.getKey())) continue;
                Object v = value.getValue();
                String type = v instanceof Boolean ? "boolean" : v instanceof Integer ? "int" : v instanceof Long ? "long"
                    : v instanceof Float ? "float" : v instanceof String ? "string" : null;
                if (type != null) file.put(value.getKey(), new JSONObject().put("type", type).put("value", v));
            }
            all.put(entry[0], file);
        }
    }

    /** settings.json without the parts that run commands or hold secrets; null when there is none. */
    @Nullable
    private static String safeSettings(@Nullable String json) {
        if (json == null || json.trim().isEmpty()) return null;
        try {
            JSONObject settings = new JSONObject(json);
            for (String key : UNSAFE_SETTINGS) settings.remove(key);
            return settings.toString(2);
        } catch (JSONException e) {
            return null; // not valid JSON: not copied
        }
    }

    private static void put(ZipOutputStream zip, String name, byte[] data) throws IOException {
        zip.putNextEntry(new ZipEntry(name));
        zip.write(data);
        zip.closeEntry();
    }

    /** @return done, with this file's bytes */
    private static long putFile(ZipOutputStream zip, String name, File file, long done, long total, @Nullable Progress progress) throws IOException {
        InputStream in;
        try {
            in = new FileInputStream(file);
        } catch (IOException e) { // deleted meanwhile, or without permission: the rest is still worth saving
            Logger.logError(LOG_TAG, "Left out of the backup: " + e.getMessage());
            return done;
        }
        try {
            ZipEntry entry = new ZipEntry(name);
            entry.setTime(file.lastModified());
            if (file.canExecute()) entry.setExtra(EXECUTABLE);
            zip.putNextEntry(entry);
            byte[] buffer = new byte[64 * 1024];
            int read;
            while ((read = in.read(buffer)) != -1) {
                zip.write(buffer, 0, read);
                done += read;
                if (progress != null) progress.at(done, total);
            }
            zip.closeEntry();
            return done;
        } finally {
            in.close();
        }
    }

    private static boolean isLink(File file) {
        try {
            File parent = file.getParentFile();
            File canonicalParent = parent == null ? null : parent.getCanonicalFile();
            File same = canonicalParent == null ? file : new File(canonicalParent, file.getName());
            return !same.getCanonicalFile().equals(same.getAbsoluteFile());
        } catch (IOException e) {
            return true;
        }
    }

    // ---------------------------------------------------------------- restoring

    /** The manifest of a backup, or null when it is not a Claudedroid backup. */
    @Nullable
    static Summary read(InputStream source) {
        try (ZipInputStream zip = new ZipInputStream(source)) {
            JSONObject manifest = manifest(zip);
            return manifest == null ? null : new Summary(manifest);
        } catch (Exception e) {
            return null;
        }
    }

    @Nullable
    private static JSONObject manifest(ZipInputStream zip) throws IOException, JSONException {
        ZipEntry first = zip.getNextEntry();
        if (first == null || !MANIFEST.equals(first.getName())) return null;
        JSONObject manifest = new JSONObject(new String(readAll(zip, 4 * 1024 * 1024), StandardCharsets.UTF_8));
        if (!"claudedroid".equals(manifest.optString("app")) || manifest.optInt("format") > FORMAT) return null;
        return manifest;
    }

    /** What {@link #restore} returns when it is not a Claudedroid backup. */
    static final int NOT_BACKUP = -1;

    /**
     * Restores a backup over the current chats and settings. Files go only where a backup puts
     * them (the list above, and the projects' folders); anything else in the zip is ignored.
     * The app must start again afterwards.
     *
     * @return how many files could not be written, or {@link #NOT_BACKUP}
     */
    static int restore(Context context, InputStream source) throws IOException, JSONException {
        return restore(context, source, false, false);
    }

    /** Restores a complete copy, sign-ins included. Only for one that comes from the user's own Drive. @param accounts false: without the sign-ins */
    static int restoreAll(Context context, InputStream source, boolean accounts) throws IOException, JSONException {
        return restore(context, source, true, accounts);
    }

    private static int restore(Context context, InputStream source, boolean complete, boolean accounts) throws IOException, JSONException {
        File home = home().getCanonicalFile();
        File attachments = ClaudedroidImages.getDirectory().getCanonicalFile();
        ClaudedroidChats.flush(); // one still being written would replace the restored one
        int failed = 0;
        try (ZipInputStream zip = new ZipInputStream(source)) {
            JSONObject manifest = manifest(zip);
            if (manifest == null) return NOT_BACKUP;

            // Where each project's files go: its folder, as in the backup.
            JSONArray projectList = manifest.optJSONArray("project_list");
            JSONObject projectDirs = new JSONObject();
            for (int i = 0; projectList != null && i < projectList.length(); i++) {
                JSONObject project = projectList.getJSONObject(i);
                String path = project.optString("path");
                if (path.isEmpty()) continue;
                // Only folders in the home or the shared storage (where new projects are, with their whole path).
                File dir = new ClaudedroidProjects.Project(project.getString("id"), "", path).getDirectory().getCanonicalFile();
                if (isSafeProjectDir(home, dir)) projectDirs.put(project.getString("id"), dir.getPath());
                else Logger.logError(LOG_TAG, "Skipped the files of a project in " + path);
            }

            ZipEntry entry;
            while ((entry = zip.getNextEntry()) != null) {
                String name = entry.getName();
                if (entry.isDirectory() || climbs(name) || name.contains("\\")) continue;
                File target = null;
                if (name.startsWith("home/")) {
                    String path = name.substring(5);
                    if (complete ? !isLeftOut(path) && (accounts || !ACCOUNTS.contains(path)) : allowedHomeFile(path)) target = inside(home, path);
                } else if (name.startsWith(ATTACHMENTS)) {
                    target = inside(attachments, name.substring(ATTACHMENTS.length()));
                } else if (name.startsWith("projects/")) {
                    int slash = name.indexOf('/', 9);
                    String id = slash < 0 ? "" : name.substring(9, slash);
                    String dir = projectDirs.optString(id, "");
                    if (!dir.isEmpty()) target = inside(new File(dir).getCanonicalFile(), name.substring(slash + 1));
                }
                if (target == null) continue;
                if (name.equals("home/" + CLAUDE_JSON)) {
                    String mine = ClaudedroidTheme.readFile(target);
                    ClaudedroidTheme.writeFile(target, ofThisPhone(new String(readAll(zip, 32 * 1024 * 1024), StandardCharsets.UTF_8), mine));
                    continue;
                }
                if (name.equals("home/" + CLAUDE_SETTINGS)) {
                    String settings = settingsOfThisPhone(new String(readAll(zip, 4 * 1024 * 1024), StandardCharsets.UTF_8),
                        ClaudedroidTheme.readFile(target), complete);
                    if (settings != null) ClaudedroidTheme.writeFile(target, settings);
                    continue;
                }
                if (name.equals("home/" + SCHEDULES)) {
                    String tasks = new String(readAll(zip, 4 * 1024 * 1024), StandardCharsets.UTF_8);
                    try {
                        ClaudedroidTheme.writeFile(target, ClaudedroidSchedule.turnedOff(tasks));
                    } catch (Exception e) {
                        Logger.logError(LOG_TAG, "The scheduled tasks could not be read: " + e.getMessage());
                    }
                    continue;
                }
                if (!complete && isSkill(name.substring(name.indexOf('/') + 1)) && name.startsWith("home/")) {
                    String skill = new String(readAll(zip, 4 * 1024 * 1024), StandardCharsets.UTF_8);
                    if (ClaudedroidSkills.isOnlyText(skill)) ClaudedroidTheme.writeFile(target, skill);
                    else Logger.logError(LOG_TAG, "Left out " + name + ": it can run commands");
                    continue;
                }
                if (!writeEntry(zip, target)) failed++;
                else if (Arrays.equals(entry.getExtra(), EXECUTABLE)) //noinspection ResultOfMethodCallIgnored
                    target.setExecutable(true);
            }
            JSONObject prefs = manifest.optJSONObject("prefs");
            restorePrefs(context, prefs, PREFS);
            if (complete) restorePrefs(context, prefs, OTHER_PREFS);
            if (complete && accounts) restorePrefs(context, prefs, ACCOUNT_PREFS);
            return failed;
        }
    }

    /** Whether a path of the home folder is, or is inside, something a complete copy does not have. */
    private static boolean isLeftOut(String path) {
        for (int slash = path.indexOf('/'); slash >= 0; slash = path.indexOf('/', slash + 1))
            if (LEFT_OUT.contains(path.substring(0, slash))) return true;
        return LEFT_OUT.contains(path);
    }

    /**
     * settings.json from a backup, with what belongs to this phone: what the installer of Claude Code
     * set in "env" (Claude's commands do not start with the one of another installation) and, unless
     * the copy is complete, everything that a backup leaves out. Null when it is not valid.
     */
    @Nullable
    static String settingsOfThisPhone(String saved, @Nullable String mine, boolean complete) {
        try {
            JSONObject current;
            try {
                current = new JSONObject(mine == null ? "{}" : mine);
            } catch (JSONException e) {
                current = new JSONObject();
            }
            if (!complete) {
                String safe = safeSettings(saved);
                if (safe == null) return null;
                JSONObject json = new JSONObject(safe);
                for (String key : UNSAFE_SETTINGS) if (current.has(key)) json.put(key, current.get(key));
                return json.toString(2);
            }
            JSONObject json = new JSONObject(saved);
            JSONObject env = json.optJSONObject("env"), currentEnv = current.optJSONObject("env");
            if (env == null) env = new JSONObject();
            for (String key : INSTALLER_ENV) {
                env.remove(key);
                if (currentEnv != null && currentEnv.has(key)) env.put(key, currentEnv.get(key));
            }
            if (env.length() > 0) json.put("env", env);
            else json.remove("env");
            return json.toString(2);
        } catch (JSONException e) {
            return null;
        }
    }

    /** Claude Code's own file from another phone, saying that it is this one. */
    static String ofThisPhone(String saved, @Nullable String mine) {
        try {
            JSONObject json = new JSONObject(saved);
            JSONObject current;
            try {
                current = new JSONObject(mine == null ? "{}" : mine);
            } catch (JSONException e) {
                current = new JSONObject();
            }
            for (String key : DEVICE_KEYS) {
                json.remove(key);
                if (current.has(key)) json.put(key, current.get(key));
            }
            return json.toString(2);
        } catch (JSONException e) {
            return saved;
        }
    }

    /**
     * A project folder files may be restored into: strictly inside the home or the shared
     * storage, and with no hidden folder on the way. A crafted backup could otherwise name the
     * home itself, ~/.claude or ~/.termux as a "project" and drop a .bashrc, hooks or settings
     * there, which would then run.
     */
    static boolean isSafeProjectDir(File home, File dir) {
        String path = dir.getPath();
        String base = null;
        if (path.startsWith(home.getPath() + File.separator)) base = home.getPath();
        else {
            try {
                String shared = android.os.Environment.getExternalStorageDirectory().getCanonicalPath();
                if (path.startsWith(shared + File.separator)) base = shared;
            } catch (IOException ignored) {}
        }
        if (base == null) return false;
        for (String part : path.substring(base.length() + 1).split("/"))
            if (part.isEmpty() || part.startsWith(".")) return false;
        return true;
    }

    /** A ".." folder in the path. Two dots inside a name ("[...slug].tsx") are fine. */
    static boolean climbs(String name) {
        return Arrays.asList(name.split("/")).contains("..");
    }

    private static boolean isSkill(String path) {
        for (String folder : SKILL_FOLDERS) if (path.startsWith(folder) && path.endsWith(".md")) return true;
        return false;
    }

    private static boolean allowedHomeFile(String path) {
        if (path.equals(CLAUDE_SETTINGS) || isSkill(path)) return true;
        for (String file : HOME_FILES) if (file.equals(path)) return true;
        for (String folder : HOME_FOLDERS) if (path.startsWith(folder) && path.length() > folder.length()) return true;
        return false;
    }

    /** base/path, or null when it would end up outside base (a link, or a crafted name). */
    @Nullable
    private static File inside(File base, String path) throws IOException {
        if (path.isEmpty()) return null;
        File target = new File(base, path).getCanonicalFile();
        return target.getPath().startsWith(base.getPath() + File.separator) ? target : null;
    }

    /** False when this file cannot be written: the rest is still worth restoring. */
    private static boolean writeEntry(ZipInputStream zip, File target) throws IOException {
        File parent = target.getParentFile();
        if (parent != null && !parent.isDirectory() && !parent.mkdirs()) {
            Logger.logError(LOG_TAG, "Could not create " + parent);
            return false;
        }
        File temporary = new File(target.getPath() + ".restoring");
        OutputStream out;
        try {
            out = new FileOutputStream(temporary);
        } catch (IOException e) { // without permission, or a name this storage does not take
            Logger.logError(LOG_TAG, "Could not restore: " + e.getMessage());
            return false;
        }
        try {
            copy(zip, out);
            out.close();
            if (temporary.renameTo(target)) return true;
            Logger.logError(LOG_TAG, "Could not restore " + target);
            return false;
        } finally {
            out.close();
            //noinspection ResultOfMethodCallIgnored
            temporary.delete(); // still there only if something failed
        }
    }

    private static void restorePrefs(Context context, @Nullable JSONObject prefs, String[][] which) {
        if (prefs == null) return;
        for (String[] entry : which) {
            JSONObject file = prefs.optJSONObject(entry[0]);
            if (file == null) continue;
            Set<String> keys = entry.length > 1 ? new HashSet<>(Arrays.asList(entry).subList(1, entry.length)) : null;
            SharedPreferences.Editor editor = context.getSharedPreferences(entry[0], Context.MODE_PRIVATE).edit();
            Iterator<String> names = file.keys();
            while (names.hasNext()) {
                String key = names.next();
                if (keys != null && !keys.contains(key)) continue;
                JSONObject value = file.optJSONObject(key);
                if (value == null) continue;
                switch (value.optString("type")) {
                    case "boolean": editor.putBoolean(key, value.optBoolean("value")); break;
                    case "int": editor.putInt(key, value.optInt("value")); break;
                    case "long": editor.putLong(key, value.optLong("value")); break;
                    case "float": editor.putFloat(key, (float) value.optDouble("value")); break;
                    case "string": editor.putString(key, value.optString("value")); break;
                    default: break;
                }
            }
            editor.commit(); // written now: the app starts again right after
        }
    }

    // ---------------------------------------------------------------- streams

    private static void copy(InputStream in, OutputStream out) throws IOException {
        byte[] buffer = new byte[64 * 1024];
        int read;
        while ((read = in.read(buffer)) != -1) out.write(buffer, 0, read);
    }

    private static byte[] readAll(InputStream in, int max) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buffer = new byte[16 * 1024];
        int read;
        while ((read = in.read(buffer)) != -1) {
            out.write(buffer, 0, read);
            if (out.size() > max) throw new IOException("Too big");
        }
        return out.toByteArray();
    }

    /** Counts the bytes written: the size of the backup. */
    private static final class CountingStream extends java.io.FilterOutputStream {
        long count;

        CountingStream(OutputStream out) {
            super(out);
        }

        @Override
        public void write(int b) throws IOException {
            out.write(b);
            count++;
        }

        @Override
        public void write(byte[] b, int off, int len) throws IOException {
            out.write(b, off, len);
            count += len;
        }
    }
}
