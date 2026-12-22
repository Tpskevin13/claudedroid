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
 * Claudedroid: backup and restore, to move to another phone or keep a copy. A .zip with the
 * chats (open and earlier ones, with their attachments), the projects list, the profile, the
 * Claude instructions and settings, and the app's settings; optionally the projects' files.
 *
 * Never in it: the Claude and GitHub sign-ins, API keys, the "Use from computer" key, the MCP
 * servers (they can hold tokens) or the lock. Parts of Claude Code's settings.json that run
 * commands or hold secrets (hooks, env...) are left out when saving and when restoring, so a
 * backup from somewhere else cannot run anything.
 *
 * Everything here runs off the main thread.
 */
final class ClaudedroidBackup {

    private static final String LOG_TAG = "ClaudedroidBackup";
    /** The first entry of the zip: what the backup has. */
    static final String MANIFEST = "claudedroid-backup.json";
    private static final int FORMAT = 1;

    /** Files and folders of the home folder that are saved. */
    private static final String[] HOME_FILES = {
        ".claudedroid/chat.json", ".claudedroid/projects.json", ".claudedroid/profile.md", ".claude/CLAUDE.md",
        ClaudedroidStyle.FILE};
    private static final String[] HOME_FOLDERS = {
        ".claudedroid/chats/", ".claudedroid/history/", ".claudedroid/attachments/"};
    private static final String CLAUDE_SETTINGS = ".claude/settings.json";
    /** settings.json keys that run commands or hold secrets. */
    private static final String[] UNSAFE_SETTINGS = {
        "hooks", "env", "apiKeyHelper", "statusLine", "awsAuthRefresh", "awsCredentialExport",
        "otelHeadersHelper", "forceLoginMethod", "mcpServers", "enabledMcpjsonServers"};

    /** App settings saved, by preferences file: the keys, or null for all of them. */
    private static final String[][] PREFS = {
        {"claudedroid", "theme", "language", "default_mode", "effort", "model", "phrases"},
        {"claudedroid_options"},
        {"claudedroid_phone", "ask"},
        {"claudedroid_security", "lock_timeout_ms", "hide_screen", "notification_buttons", "private_notifications"},
    };

    /** Project folders that are never worth copying (they are made again). */
    private static final Set<String> SKIPPED_FOLDERS = new HashSet<>(Arrays.asList(
        "node_modules", ".gradle", "__pycache__", ".venv", "venv", ".cache", ".next", ".pytest_cache"));
    /** Bigger files are left out of a backup. */
    private static final long MAX_FILE = 50L * 1024 * 1024;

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
        File home = new File(TermuxConstants.TERMUX_HOME_DIR_PATH);
        List<ClaudedroidProjects.Project> projects = ClaudedroidProjects.list(context);
        int chats = countChats(home);

        JSONObject manifest = new JSONObject()
            .put("app", "claudedroid")
            .put("format", FORMAT)
            .put("version", BuildConfig.VERSION_NAME)
            .put("date", System.currentTimeMillis())
            .put("chats", chats)
            .put("projects", projects.size() - 1) // not General
            .put("project_files", projectFiles)
            .put("prefs", prefs(context));
        JSONArray projectList = new JSONArray();
        for (ClaudedroidProjects.Project project : projects)
            if (!project.isGeneral()) projectList.put(new JSONObject().put("id", project.id).put("path", project.path));
        manifest.put("project_list", projectList);

        CountingStream counter = new CountingStream(target);
        try (ZipOutputStream zip = new ZipOutputStream(counter)) {
            put(zip, MANIFEST, manifest.toString(2).getBytes(StandardCharsets.UTF_8));
            for (String name : HOME_FILES) {
                File file = new File(home, name);
                if (file.isFile()) putFile(zip, "home/" + name, file);
            }
            for (String name : HOME_FOLDERS) putFolder(zip, "home/" + name, new File(home, name), false);
            File settings = new File(home, CLAUDE_SETTINGS);
            String safe = safeSettings(ClaudedroidTheme.readFile(settings));
            if (safe != null) put(zip, "home/" + CLAUDE_SETTINGS, safe.getBytes(StandardCharsets.UTF_8));
            if (projectFiles)
                for (ClaudedroidProjects.Project project : projects)
                    if (!project.isGeneral()) putFolder(zip, "projects/" + project.id + "/", project.getDirectory(), true);
        }
        return new Saved(chats, counter.count);
    }

    private static int countChats(File home) {
        int chats = new File(home, ".claudedroid/chat.json").isFile() ? 1 : 0;
        File[] open = new File(home, ".claudedroid/chats").listFiles((dir, name) -> name.endsWith(".json"));
        if (open != null) chats += open.length;
        File[] projects = new File(home, ".claudedroid/history").listFiles(File::isDirectory);
        if (projects != null)
            for (File project : projects) {
                File[] files = project.listFiles((dir, name) -> name.endsWith(".json"));
                if (files != null) chats += files.length;
            }
        return chats;
    }

    private static JSONObject prefs(Context context) throws JSONException {
        JSONObject all = new JSONObject();
        for (String[] entry : PREFS) {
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
        return all;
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

    private static void putFile(ZipOutputStream zip, String name, File file) throws IOException {
        if (file.length() > MAX_FILE) return;
        ZipEntry entry = new ZipEntry(name);
        entry.setTime(file.lastModified());
        zip.putNextEntry(entry);
        try (InputStream in = new FileInputStream(file)) {
            copy(in, zip);
        }
        zip.closeEntry();
    }

    /** A folder's files, without links (they could point anywhere) and, for projects, without caches. */
    private static void putFolder(ZipOutputStream zip, String prefix, File folder, boolean project) throws IOException {
        File[] files = folder.listFiles();
        if (files == null) return;
        for (File file : files) {
            if (isLink(file)) continue;
            if (file.isDirectory()) {
                if (project && SKIPPED_FOLDERS.contains(file.getName())) continue;
                putFolder(zip, prefix + file.getName() + "/", file, project);
            } else if (file.isFile()) {
                putFile(zip, prefix + file.getName(), file);
            }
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

    /**
     * Restores a backup over the current chats and settings. Files go only where a backup puts
     * them (the list above, and the projects' folders); anything else in the zip is ignored.
     * Returns false when it is not a Claudedroid backup. The app must start again afterwards.
     */
    static boolean restore(Context context, InputStream source) throws IOException, JSONException {
        File home = new File(TermuxConstants.TERMUX_HOME_DIR_PATH).getCanonicalFile();
        try (ZipInputStream zip = new ZipInputStream(source)) {
            JSONObject manifest = manifest(zip);
            if (manifest == null) return false;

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
                    if (allowedHomeFile(path)) target = inside(home, path);
                } else if (name.startsWith("projects/")) {
                    int slash = name.indexOf('/', 9);
                    String id = slash < 0 ? "" : name.substring(9, slash);
                    String dir = projectDirs.optString(id, "");
                    if (!dir.isEmpty()) target = inside(new File(dir).getCanonicalFile(), name.substring(slash + 1));
                }
                if (target == null) continue;
                if (name.equals("home/" + CLAUDE_SETTINGS)) {
                    String safe = safeSettings(new String(readAll(zip, 4 * 1024 * 1024), StandardCharsets.UTF_8));
                    if (safe != null) ClaudedroidTheme.writeFile(target, safe);
                    continue;
                }
                writeEntry(zip, target);
            }
            restorePrefs(context, manifest.optJSONObject("prefs"));
            return true;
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

    private static boolean allowedHomeFile(String path) {
        if (path.equals(CLAUDE_SETTINGS)) return true;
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

    private static void writeEntry(ZipInputStream zip, File target) throws IOException {
        File parent = target.getParentFile();
        if (parent != null && !parent.isDirectory() && !parent.mkdirs()) {
            Logger.logError(LOG_TAG, "Could not create " + parent);
            return;
        }
        File temporary = new File(target.getPath() + ".restoring");
        try (OutputStream out = new FileOutputStream(temporary)) {
            copy(zip, out);
        }
        if (!temporary.renameTo(target)) {
            //noinspection ResultOfMethodCallIgnored
            temporary.delete();
            Logger.logError(LOG_TAG, "Could not restore " + target);
        }
    }

    private static void restorePrefs(Context context, @Nullable JSONObject prefs) {
        if (prefs == null) return;
        for (String[] entry : PREFS) {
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
