package com.termux.app;

import androidx.annotation.Nullable;

import com.termux.shared.logger.Logger;
import com.termux.shared.termux.TermuxConstants;
import com.termux.shared.termux.shell.ClaudedroidProot;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TimeZone;

/**
 * Claudedroid: the conversations of Remote Control, as chats of the app. Each session that
 * claude.ai or the Claude app opens on this phone is saved by Claude Code in
 * ~/.claude/projects/&lt;folder&gt;/&lt;session&gt;.jsonl; while Remote Control is on, they are copied to the
 * project's history, so they show in the side menu and can be continued from the phone.
 */
final class ClaudedroidRemoteChats {

    private static final String LOG_TAG = "ClaudedroidRemoteChats";
    /** Claude Code marks what came through Remote Control with this entry point. */
    private static final String REMOTE_ENTRYPOINT = "remote-control";
    private static final int MAX_ITEMS = 200;
    private static final int MAX_DETAIL = 8000;
    /** How many messages of the user the whole conversation has. */
    private static final String MESSAGES = "remote_messages";
    /** Older sessions are not looked at again. */
    private static final long MAX_AGE_MS = 7L * 24 * 60 * 60 * 1000;

    /** Last copied version of each transcript (its modification time), so unchanged ones are skipped. */
    private static final Map<String, Long> sCopied = new HashMap<>();

    private ClaudedroidRemoteChats() {}

    /**
     * Copies the Remote Control conversations of a project folder that changed since the last
     * time. Returns true when one of them has a new message from the other device.
     */
    static synchronized boolean sync(String projectId, File directory) {
        File[] transcripts = getTranscriptDirectory(directory).listFiles((dir, name) -> name.endsWith(".jsonl"));
        if (transcripts == null) return false;
        boolean newMessage = false;
        long now = System.currentTimeMillis();
        for (File transcript : transcripts) {
            long modified = transcript.lastModified();
            if (now - modified > MAX_AGE_MS) continue;
            Long copied = sCopied.get(transcript.getAbsolutePath());
            if (copied != null && copied == modified) continue;
            try {
                newMessage |= copy(projectId, transcript, copied != null);
            } catch (Exception e) {
                Logger.logDebug(LOG_TAG, "Could not copy " + transcript.getName() + ": " + e.getMessage());
            }
            sCopied.put(transcript.getAbsolutePath(), modified);
        }
        return newMessage;
    }

    /** Where Claude Code keeps the sessions of a folder: its path with "-" for every other character. */
    private static File getTranscriptDirectory(File directory) {
        String folder = ClaudedroidProot.toVirtualPath(directory.getAbsolutePath());
        return new File(TermuxConstants.TERMUX_HOME_DIR_PATH, ".claude/projects/" + folder.replaceAll("[^A-Za-z0-9]", "-"));
    }

    /** How much of each transcript was looked at without finding the mark, or -1 when it has it. */
    private static final Map<String, Long> sLooked = new HashMap<>();

    /**
     * Whether it came through Remote Control. Most transcripts are the app's own chats, long and
     * growing while Claude answers: only what is new in them is looked at, without parsing it.
     */
    static boolean isRemote(File transcript) throws java.io.IOException {
        String mark = "\"entrypoint\":\"" + REMOTE_ENTRYPOINT + '"', path = transcript.getAbsolutePath();
        long length = transcript.length();
        Long looked = sLooked.get(path);
        if (looked != null && looked < 0) return true;
        long skip = looked == null || looked > length ? 0 : Math.max(0, looked - mark.length()); // a line can be half written
        try (FileInputStream in = new FileInputStream(transcript)) {
            in.getChannel().position(skip);
            BufferedReader reader = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8));
            String line;
            while ((line = reader.readLine()) != null)
                if (line.contains(mark)) {
                    sLooked.put(path, -1L);
                    return true;
                }
        }
        sLooked.put(path, length);
        return false;
    }

    /** Returns true when the chat got a new message from the other device (not on the first look). */
    private static boolean copy(String projectId, File transcript, boolean seenBefore) throws Exception {
        if (!isRemote(transcript)) return false;
        String sessionId = transcript.getName().substring(0, transcript.getName().length() - ".jsonl".length());
        List<JSONObject> items = new ArrayList<>();
        Map<String, JSONObject> tools = new HashMap<>();
        long started = 0;
        String title = "";
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(new FileInputStream(transcript), StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                JSONObject entry;
                try {
                    entry = new JSONObject(line);
                } catch (Exception e) {
                    continue; // a line still being written
                }
                String type = entry.optString("type");
                if (!"user".equals(type) && !"assistant".equals(type)) continue;
                if (entry.optBoolean("isSidechain")) continue;
                // A message from another Claude session is kept as a note; what it said is in "origin".
                JSONObject origin = entry.optJSONObject("origin");
                String peer = origin != null && "peer".equals(origin.optString("kind")) ? origin.optString("body").trim() : "";
                if (entry.optBoolean("isMeta") && peer.isEmpty()) continue;
                JSONObject message = entry.optJSONObject("message");
                if (message == null) continue;
                if ("user".equals(type)) {
                    String text = peer.isEmpty() ? userText(message.opt("content"), tools) : peer;
                    if (text == null) continue;
                    if (started == 0) started = time(entry.optString("timestamp"));
                    if (title.isEmpty()) title = text.trim().replaceAll("\\s+", " ");
                    items.add(item("USER", text, ""));
                } else {
                    JSONArray content = message.optJSONArray("content");
                    for (int i = 0; content != null && i < content.length(); i++) {
                        JSONObject block = content.optJSONObject(i);
                        if (block == null) continue;
                        if ("text".equals(block.optString("type")) && !block.optString("text").trim().isEmpty()) {
                            items.add(item("ASSISTANT", block.optString("text"), "").put("uuid", entry.optString("uuid"))); // a copy can end there
                        } else if ("tool_use".equals(block.optString("type"))) {
                            JSONObject input = block.optJSONObject("input");
                            JSONObject tool = item("TOOL", ClaudedroidToolText.describeTool(input), block.optString("name"));
                            if (input != null) tool.put("input", limit(input.toString()));
                            tools.put(block.optString("id"), tool);
                            items.add(tool);
                        }
                    }
                }
            }
        }
        if (items.isEmpty() || started == 0) return false;

        ClaudedroidChats.flush(); // the open chat's file, read below
        File history = ClaudedroidProjects.getHistoryDirectory(projectId);
        File archive = ClaudedroidProjects.getArchiveDirectory(projectId);
        File ours = new File(archive, started + ".json"); // where the user put it
        if (!ours.isFile()) ours = new File(history, started + ".json");
        // Opened on the phone (it is the current chat, or the app saved it under another name): the app's now.
        if (sessionId.equals(sessionOf(ClaudedroidProjects.getChatFile(projectId)))) return false;
        for (File folder : new File[]{history, archive}) {
            File[] saved = folder.listFiles((dir, name) -> name.endsWith(".json"));
            for (int i = 0; saved != null && i < saved.length; i++)
                if (!saved[i].equals(ours) && sessionId.equals(sessionOf(saved[i]))) return false;
        }

        JSONObject before = ours.isFile() ? read(ours) : null;
        JSONArray kept = new JSONArray();
        for (JSONObject item : items.subList(Math.max(0, items.size() - MAX_ITEMS), items.size())) kept.put(item);
        // All of them, not only the ones kept: in a long chat those are always about the same number.
        int messages = count(new JSONArray(items), "USER");
        boolean more = before == null || (before.has(MESSAGES) ? messages > before.optInt(MESSAGES)
            : count(kept, "USER") > count(before.optJSONArray("items"), "USER")); // saved by an earlier version
        boolean renamed = before != null && before.optBoolean("renamed");
        if (title.length() > 80) title = title.substring(0, 80) + "…";
        JSONObject chat = new JSONObject()
            .put("session_id", sessionId)
            .put("remote", true)
            .put("mode", 0)
            .put("title", renamed ? before.optString("title") : title)
            .put("renamed", renamed)
            .put("date", transcript.lastModified())
            .put(MESSAGES, messages)
            .put("items", kept);
        if (before != null && before.has("order") && !more) chat.put("order", before.optLong("order"));
        //noinspection ResultOfMethodCallIgnored
        history.mkdirs();
        ClaudedroidTheme.writeFile(ours, chat.toString());
        return seenBefore && more;
    }

    /**
     * What the user wrote, or null for a message that only carries tool results (they go to the
     * tool's card) or Claude Code's own notes.
     */
    @Nullable
    private static String userText(@Nullable Object content, Map<String, JSONObject> tools) throws Exception {
        if (content instanceof String) {
            String text = (String) content;
            return text.startsWith("<command-") || text.startsWith("<local-command") || text.trim().isEmpty() ? null : text;
        }
        if (!(content instanceof JSONArray)) return null;
        JSONArray blocks = (JSONArray) content;
        StringBuilder text = new StringBuilder();
        for (int i = 0; i < blocks.length(); i++) {
            JSONObject block = blocks.optJSONObject(i);
            if (block == null) continue;
            String type = block.optString("type");
            if ("text".equals(type)) {
                if (text.length() > 0) text.append('\n');
                text.append(block.optString("text"));
            } else if ("tool_result".equals(type)) {
                JSONObject tool = tools.get(block.optString("tool_use_id"));
                if (tool != null) {
                    String output = resultText(block.opt("content"));
                    tool.put("output", ClaudedroidToolText.isStopped(output) ? "" : limit(output));
                    if (block.optBoolean("is_error")) tool.put("error", true);
                }
            }
        }
        String result = text.toString();
        return result.trim().isEmpty() || result.startsWith("<command-") || result.startsWith("<local-command") ? null : result;
    }

    private static String resultText(@Nullable Object content) {
        if (content instanceof String) return (String) content;
        if (!(content instanceof JSONArray)) return "";
        StringBuilder text = new StringBuilder();
        JSONArray blocks = (JSONArray) content;
        for (int i = 0; i < blocks.length(); i++) {
            JSONObject block = blocks.optJSONObject(i);
            if (block == null) continue;
            if ("text".equals(block.optString("type"))) text.append(block.optString("text")).append('\n');
            else text.append('[').append(block.optString("type")).append("]\n");
        }
        return text.toString().trim();
    }

    private static JSONObject item(String type, String text, String tool) throws Exception {
        return new JSONObject().put("type", type).put("text", text).put("tool", tool);
    }

    private static String limit(String text) {
        return text.length() > MAX_DETAIL ? text.substring(0, MAX_DETAIL) + "\n…" : text;
    }

    private static int count(@Nullable JSONArray items, String type) {
        int count = 0;
        for (int i = 0; items != null && i < items.length(); i++) {
            JSONObject item = items.optJSONObject(i);
            if (item != null && type.equals(item.optString("type"))) count++;
        }
        return count;
    }

    @Nullable
    private static String sessionOf(File chat) {
        JSONObject json = chat.isFile() ? read(chat) : null;
        return json == null ? null : json.optString("session_id");
    }

    @Nullable
    private static JSONObject read(File file) {
        try {
            return new JSONObject(ClaudedroidTheme.readFile(file));
        } catch (Exception e) {
            return null;
        }
    }

    /** "2026-12-19T16:42:09.736Z" in milliseconds, or 0. */
    private static long time(String timestamp) {
        try {
            SimpleDateFormat format = new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US);
            format.setTimeZone(TimeZone.getTimeZone("UTC"));
            return format.parse(timestamp).getTime();
        } catch (Exception e) {
            return 0;
        }
    }
}
