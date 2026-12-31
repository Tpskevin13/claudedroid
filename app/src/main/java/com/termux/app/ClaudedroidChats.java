package com.termux.app;

import android.content.Context;

import androidx.annotation.Nullable;

import com.termux.shared.logger.Logger;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Claudedroid: the chats kept in files, each project's open one, its earlier ones and the archived
 * ones. The conversation on screen is {@link ClaudedroidChat}'s.
 */
final class ClaudedroidChats {

    private static final String LOG_TAG = "ClaudedroidChats";

    private ClaudedroidChats() {}

    /** A message marked with a star. */
    static final class Star {
        final Saved chat;
        /** When it was marked: it tells the message in its chat. */
        final long at;
        final String text;
        /** Written by the user, and not by Claude. */
        final boolean mine;

        Star(Saved chat, long at, String text, boolean mine) {
            this.chat = chat;
            this.at = at;
            this.text = text;
            this.mine = mine;
        }
    }

    /** A chat as the lists show it: a project's open one, an earlier one or an archived one. */
    static final class Saved {
        final String projectId;
        final File file;
        final String title;
        final long date;
        /** Its place among the others: the date, unless the user moved it. */
        final long order;
        final boolean archived;
        /** The user wants it always on top of the side menu. */
        final boolean pinned;
        /** Everything written in it, for the search and the excerpt of its results. */
        final String original;
        /** Without any message. */
        final boolean empty;
        /** In the trash, waiting to be removed for good. */
        boolean trashed;
        /** When it was deleted, for the trash: 0 when it is not there. */
        long deleted;
        /** What an icon on the home screen calls it, when it has one: its file changes its name. */
        @Nullable String shortcut;
        /** Its messages with a star. */
        final List<Star> stars = new ArrayList<>();
        /** The text as it is searched, from the first search on. */
        private String mFolded;

        Saved(String projectId, File file, String title, long date, long order, boolean archived, boolean pinned, String original, boolean empty) {
            this.projectId = projectId;
            this.file = file;
            this.title = title;
            this.date = date;
            this.order = order;
            this.archived = archived;
            this.pinned = pinned && !archived;
            this.original = original;
            this.empty = empty;
        }

        void addStar(long at, String text, boolean mine) {
            if (at > 0) stars.add(new Star(this, at, text, mine));
        }

        /** Whether it has these words. @param find through {@link ClaudedroidText#fold} */
        boolean contains(String find) {
            if (mFolded == null) mFolded = ClaudedroidText.fold(ClaudedroidText.searchable(original));
            return mFolded.contains(find);
        }
    }

    /**
     * Writes the chats' files off the main thread, in order. Whatever reads or deletes those files
     * calls {@link #flush} first.
     */
    private static final ExecutorService sSaver = Executors.newSingleThreadExecutor();

    /** Writes a chat's file, after the ones that wait. */
    static void write(File file, JSONObject chat) {
        sSaver.execute(() -> ClaudedroidTheme.writeFile(file, chat.toString()));
    }

    /** Waits for the chats being written: call it before reading or deleting their files. */
    static void flush() {
        try {
            sSaver.submit(() -> {}).get(20, java.util.concurrent.TimeUnit.SECONDS);
        } catch (Exception e) {
            Logger.logStackTraceWithMessage(LOG_TAG, "The chats are still being written", e);
        }
    }

    /** A saved chat file as a history entry, or null when it is empty or unreadable. */
    @Nullable
    private static Saved find(String projectId, File file) {
        flush();
        Saved saved = readSaved(projectId, file);
        return saved == null || saved.empty ? null : saved;
    }

    /** A chat already read, while there is memory for it: the menu and the search ask for all of them each time. */
    private static final class Read {
        final long modified, length;
        final java.lang.ref.SoftReference<Saved> saved;

        Read(long modified, long length, Saved saved) {
            this.modified = modified;
            this.length = length;
            this.saved = new java.lang.ref.SoftReference<>(saved);
        }
    }

    private static final Map<String, Read> sRead = new java.util.concurrent.ConcurrentHashMap<>();

    /** Null when it is not there or cannot be read. */
    @Nullable
    private static Saved readSaved(String projectId, File file) {
        long modified = file.lastModified(), length = file.length();
        Read read = sRead.get(file.getPath());
        Saved known = read == null || read.modified != modified || read.length != length ? null : read.saved.get();
        if (known != null) return known;
        if (!file.isFile()) return null;
        try {
            return remember(projectId, file, modified, length, new JSONObject(ClaudedroidTheme.readFile(file)));
        } catch (Exception e) {
            Logger.logDebug(LOG_TAG, "Bad saved chat " + file + ": " + e.getMessage());
            return null;
        }
    }

    private static Saved remember(String projectId, File file, long modified, long length, JSONObject chat) {
        StringBuilder text = new StringBuilder(chat.optString("title")).append('\n');
        JSONArray items = chat.optJSONArray("items");
        for (int i = 0; items != null && i < items.length(); i++) {
            JSONObject item = items.optJSONObject(i);
            String type = item == null ? "" : item.optString("type");
            if ("USER".equals(type) || "ASSISTANT".equals(type)) text.append(item.optString("text")).append('\n');
        }
        long date = chat.optLong("date", modified);
        Saved saved = new Saved(projectId, file, chat.optString("title"), date, chat.optLong("order", date),
            file.getParentFile().equals(ClaudedroidProjects.getArchiveDirectory(projectId)) || chat.optBoolean("archived"),
            chat.optBoolean("pinned"), text.toString(), items == null || items.length() == 0);
        saved.trashed = file.getParentFile().equals(ClaudedroidProjects.getTrashDirectory(projectId));
        saved.deleted = chat.optLong("deleted");
        saved.shortcut = chat.has("shortcut") ? chat.optString("shortcut") : null;
        for (int i = 0; items != null && i < items.length(); i++) {
            JSONObject item = items.optJSONObject(i);
            if (item != null) saved.addStar(item.optLong("starred"), item.optString("text"), "USER".equals(item.optString("type")));
        }
        sRead.put(file.getPath(), new Read(modified, length, saved));
        return saved;
    }

    /** The file changed, or is gone: what was read from it no longer counts. */
    static void forget(File file) {
        sRead.remove(file.getPath());
    }

    /** Reads every chat in the background: the menu then opens at once. */
    static void warmUp(Context context) {
        final Context app = context.getApplicationContext();
        new Thread(() -> {
            purgeTrash(app);
            for (ClaudedroidProjects.Project project : ClaudedroidProjects.list(app)) {
                getHistory(project.id);
                readAll(project.id, ClaudedroidProjects.getArchiveDirectory(project.id)); // for the messages with a star
                getOpen(project.id);
            }
        }, "claudedroid-chats").start();
    }

    /** The open chat of another project, for the side menu: null when it is empty. */
    @Nullable static Saved getOpen(String projectId) {
        return find(projectId, ClaudedroidProjects.getChatFile(projectId));
    }

    /** Earlier chats of a project, newest first (or where the user moved them). */
    static List<Saved> getHistory(String projectId) {
        return readAll(projectId, ClaudedroidProjects.getHistoryDirectory(projectId));
    }

    /** The pinned ones first. */
    static final java.util.Comparator<Saved> BY_ORDER = (a, b) ->
        a.pinned != b.pinned ? (a.pinned ? -1 : 1) : Long.compare(b.order, a.order);

    static List<Saved> readAll(String projectId, File folder) {
        List<Saved> chats = new ArrayList<>();
        flush();
        File[] files = folder.listFiles((dir, name) -> name.endsWith(".json"));
        if (files == null) return chats;
        for (File file : files) {
            Saved saved = readSaved(projectId, file);
            if (saved != null) chats.add(saved);
        }
        Collections.sort(chats, BY_ORDER);
        return chats;
    }

    /** Days a deleted chat waits in the trash before it is gone for good. */
    static final int TRASH_DAYS = 30;

    /** Moves a chat to the trash and writes when it was deleted. Null when it could not. */
    @Nullable
    static File moveToTrash(File file, String projectId) {
        File target = moveTo(file, ClaudedroidProjects.getTrashDirectory(projectId));
        if (target != null) stamp(target, System.currentTimeMillis());
        return target;
    }

    /** Takes a chat out of the trash, back among the others (or the archived ones). Null when it could not. */
    @Nullable
    static File restoreFromTrash(Saved chat) {
        File target = moveTo(chat.file, chat.archived ? ClaudedroidProjects.getArchiveDirectory(chat.projectId)
            : ClaudedroidProjects.getHistoryDirectory(chat.projectId));
        if (target != null) stamp(target, 0);
        return target;
    }

    /** Writes (or removes, with 0) the moment a chat was deleted. */
    private static void stamp(File file, long deleted) {
        try {
            JSONObject json = new JSONObject(ClaudedroidTheme.readFile(file));
            if (deleted > 0) json.put("deleted", deleted);
            else json.remove("deleted");
            ClaudedroidTheme.writeFile(file, json.toString());
            forget(file);
        } catch (Exception e) {
            Logger.logStackTraceWithMessage(LOG_TAG, "Could not stamp the trashed chat", e);
        }
    }

    /** The trashed chats of a project. */
    static List<Saved> getTrash(String projectId) {
        return readAll(projectId, ClaudedroidProjects.getTrashDirectory(projectId));
    }

    /** Removes for good the chats that have been in the trash longer than {@link #TRASH_DAYS}. */
    static void purgeTrash(Context context) {
        long cutoff = System.currentTimeMillis() - TRASH_DAYS * 24L * 60 * 60 * 1000;
        for (ClaudedroidProjects.Project project : ClaudedroidProjects.list(context)) {
            File folder = ClaudedroidProjects.getTrashDirectory(project.id);
            File[] files = folder.listFiles((dir, name) -> name.endsWith(".json"));
            if (files == null) continue;
            for (File file : files) {
                Saved saved = readSaved(project.id, file);
                if (saved != null && saved.deleted > 0 && saved.deleted < cutoff) {
                    forget(file);
                    //noinspection ResultOfMethodCallIgnored
                    file.delete();
                }
            }
        }
    }

    /** Moves a chat's file to another folder of chats, where its name is a moment not taken yet. Null when it could not. */
    @Nullable
    static File moveTo(File file, File folder) {
        //noinspection ResultOfMethodCallIgnored
        folder.mkdirs();
        String name = file.getName();
        File target = new File(folder, name);
        if (!name.matches("[0-9]{1,19}\\.json") || target.exists()) target = newFile(folder);
        forget(file);
        return file.renameTo(target) ? target : null;
    }

    /** A name not taken yet in a folder of chats: a moment, as all of them. */
    static File newFile(File folder) {
        flush(); // the last one may be still being written
        File file;
        for (long time = System.currentTimeMillis(); (file = new File(folder, time + ".json")).exists(); ) time++;
        return file;
    }

    /** Its place among these chats, or -1. */
    static int placeOf(Saved chat, List<Saved> chats) {
        for (int i = 0; i < chats.size(); i++) if (chats.get(i).file.equals(chat.file)) return i;
        return -1;
    }

    interface Edit {
        void on(JSONObject chat) throws JSONException;
    }

    /** Changes something in the file of a chat that is not on screen. */
    static boolean edit(Saved chat, Edit edit) {
        flush();
        forget(chat.file);
        try {
            JSONObject json = new JSONObject(ClaudedroidTheme.readFile(chat.file));
            edit.on(json);
            ClaudedroidTheme.writeFile(chat.file, json.toString());
            remember(chat.projectId, chat.file, chat.file.lastModified(), chat.file.length(), json);
            return true;
        } catch (Exception e) {
            Logger.logStackTraceWithMessage(LOG_TAG, "Could not change the chat", e);
            return false;
        }
    }
}
