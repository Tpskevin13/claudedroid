package com.termux.app;

import androidx.annotation.Nullable;

import com.termux.app.ClaudedroidChat.Item;
import com.termux.app.ClaudedroidChat.Queued;
import com.termux.app.ClaudedroidChat.Type;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/** Claudedroid: how the messages of a chat ({@link ClaudedroidChat}) are written in its file, and read back. */
final class ClaudedroidChatItems {

    private static final int MAX_ITEMS = 1000;
    /** Only the last tools keep it when the chat is saved: the earlier ones, just their line. */
    private static final int MAX_TOOLS = 100;

    private ClaudedroidChatItems() {}

    /** The last messages, and the earlier ones with a star (permission cards are left out: they end with the answer). */
    static JSONArray toJson(List<Item> list) throws JSONException {
        JSONArray items = new JSONArray();
        int first = Math.max(0, list.size() - MAX_ITEMS);
        int tools = 0;
        for (Item item : list) if (item.type == Type.TOOL) tools++;
        for (int i = 0; i < list.size(); i++) {
            Item item = list.get(i);
            boolean detail = item.type != Type.TOOL || tools-- <= MAX_TOOLS;
            if ((i >= first || item.starred > 0) && item.type != Type.PERMISSION) items.put(toJson(item, detail));
        }
        return items;
    }

    private static JSONObject toJson(Item item, boolean detail) throws JSONException {
        JSONObject saved = new JSONObject()
            .put("type", item.type.name())
            .put("text", item.text.toString())
            .put("tool", item.tool == null ? "" : item.tool);
        if (!item.images.isEmpty()) saved.put("images", new JSONArray(item.images));
        if (!item.files.isEmpty()) saved.put("files", new JSONArray(item.files));
        if (item.toolInput != null && detail) saved.put("input", item.toolInput);
        if (item.output != null && detail) saved.put("output", item.output);
        if (item.toolError) saved.put("error", true);
        if (item.undone && item.type == Type.TOOL) saved.put("undone", true);
        if (!item.changes.isEmpty()) {
            JSONArray changes = new JSONArray();
            int size = 0;
            for (ClaudedroidChanges.Change change : item.changes) {
                size += change.diff.length();
                changes.put(change.toJson(detail && size <= 4 * ClaudedroidToolText.MAX_SAVED_DETAIL));
            }
            saved.put("changes", changes);
        }
        if (item.uuid != null) saved.put("uuid", item.uuid);
        if (item.starred > 0) saved.put("starred", item.starred);
        return saved;
    }

    /** What is damaged, or from a newer version, is left out: the rest is still good. */
    static List<Item> read(JSONArray items) {
        List<Item> list = new ArrayList<>();
        for (int i = 0; i < items.length(); i++) {
            JSONObject saved = items.optJSONObject(i);
            Type type = saved == null ? null : typeOf(saved.optString("type"));
            if (type != null) list.add(read(type, saved));
        }
        return list;
    }

    private static Item read(Type type, JSONObject saved) {
        Item item = new Item(type, saved.optString("text"));
        String tool = saved.optString("tool");
        item.tool = tool.isEmpty() ? null : tool;
        for (String path : strings(saved.optJSONArray("images"))) item.images.add(ClaudedroidImages.find(path));
        for (String path : strings(saved.optJSONArray("files"))) item.files.add(ClaudedroidImages.find(path));
        item.toolInput = saved.has("input") ? saved.optString("input") : null;
        // Without a result, it was cut or only its line was kept: either way it is not working now.
        item.output = saved.has("output") || type == Type.TOOL ? saved.optString("output") : null;
        item.toolError = saved.optBoolean("error");
        item.undone = saved.optBoolean("undone");
        JSONArray changes = saved.optJSONArray("changes");
        for (int i = 0; changes != null && i < changes.length(); i++)
            if (changes.optJSONObject(i) != null) item.changes.add(ClaudedroidChanges.Change.of(changes.optJSONObject(i)));
        item.uuid = saved.has("uuid") ? saved.optString("uuid") : null;
        item.starred = saved.optLong("starred");
        return item;
    }

    /** The messages that wait for Claude to end. */
    static JSONArray queueToJson(List<Queued> list) throws JSONException {
        JSONArray queue = new JSONArray();
        for (Queued queued : list)
            queue.put(new JSONObject().put("text", queued.text)
                .put("images", new JSONArray(queued.images)).put("files", new JSONArray(queued.files)));
        return queue;
    }

    static List<Queued> readQueue(@Nullable JSONArray queue) {
        List<Queued> list = new ArrayList<>();
        for (int i = 0; queue != null && i < queue.length(); i++) {
            JSONObject saved = queue.optJSONObject(i);
            if (saved != null) list.add(new Queued(saved.optString("text"),
                strings(saved.optJSONArray("images")), strings(saved.optJSONArray("files"))));
        }
        return list;
    }

    private static List<String> strings(@Nullable JSONArray array) {
        List<String> list = new ArrayList<>();
        for (int i = 0; array != null && i < array.length(); i++) list.add(array.optString(i));
        return list;
    }

    @Nullable
    private static Type typeOf(String name) {
        for (Type type : Type.values()) if (type.name().equals(name)) return type;
        return null;
    }
}
