package com.termux.app;

import android.content.Context;

import androidx.annotation.Nullable;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Claudedroid: the chat as the web page of {@link ClaudedroidWebLink} gets it (JSON). Everything
 * runs on the main thread.
 */
final class ClaudedroidWebState {

    private ClaudedroidWebState() {}

    /** Items the web page shows, and how much of a message or a tool line it gets. */
    private static final int WEB_ITEMS = 200;
    private static final int WEB_TEXT = 200000;
    private static final int WEB_TOOL_TEXT = 2000;

    /**
     * The chat for the web page (main thread): the ids of the items it shows, in order, and the
     * items that changed after the version it already has (all of them for -1).
     */
    static JSONObject state(Context context, ClaudedroidChat chat, long known) throws JSONException {
        JSONArray ids = new JSONArray();
        JSONObject changed = new JSONObject();
        List<ClaudedroidChat.Item> items = chat.getItems();
        int first = Math.max(0, items.size() - WEB_ITEMS);
        for (ClaudedroidChat.Item item : items.subList(first, items.size())) {
            if (item.type == ClaudedroidChat.Type.THINKING) continue; // not on the web page
            ids.put(item.id);
            if (item.changed > known) changed.put(String.valueOf(item.id), item(context, item));
        }
        JSONArray queued = new JSONArray();
        for (ClaudedroidChat.Queued message : chat.getQueue()) queued.put(message.label());
        ClaudedroidProjects.Project project = chat.getProject();
        JSONArray others = new JSONArray(); // the chats that go on by themselves
        for (ClaudedroidChat apart : ClaudedroidChat.getApart())
            others.put(new JSONObject().put("id", apart.id).put("title", apart.getTitle())
                .put("waiting", apart.getDoing() == ClaudedroidChat.Doing.WAITING));
        return new JSONObject()
            .put("others", others)
            .put("version", ClaudedroidChat.getVersion())
            .put("busy", chat.isBusy())
            .put("activity", chat.getActivity() == null ? "" : chat.getActivity())
            .put("typing", chat.isBusy() && !chat.isWriting() && !chat.isWaitingForUser())
            .put("queue", queued)
            .put("tasks", chat.getTasks().size())
            .put("title", chat.getTitle())
            .put("project", new JSONObject().put("id", project.id).put("name", project.name).put("general", project.isGeneral()))
            .put("mode", chat.getMode())
            .put("model", chat.getModel())
            .put("modelName", ClaudedroidModels.getName(chat.getModel()))
            .put("effort", chat.getEffort())
            .put("ultracode", chat.isUltracode())
            .put("ids", ids)
            .put("items", changed);
    }

    private static String cut(String text, int max) {
        return text.length() > max ? text.substring(0, max) + "\n…" : text;
    }

    private static JSONObject item(Context context, ClaudedroidChat.Item item) throws JSONException {
        JSONObject entry = new JSONObject()
            .put("type", item.type.name())
            .put("text", cut(item.type == ClaudedroidChat.Type.ERROR ? ClaudedroidChat.errorText(context, item.text.toString()) : item.text.toString(), item.type == ClaudedroidChat.Type.TOOL ? WEB_TOOL_TEXT : WEB_TEXT))
            .put("tool", item.tool == null ? "" : item.tool);
        if (item.type == ClaudedroidChat.Type.TOOL) {
            if (item.toolError) entry.put("error", true);
            if (item.toolInput != null || item.output != null) entry.put("detail", true);
            if (item.output == null) entry.put("running", true);
        }
        if (item.type == ClaudedroidChat.Type.USER && (!item.images.isEmpty() || !item.files.isEmpty())) {
            JSONArray names = new JSONArray();
            for (String path : item.images) names.put(new File(path).getName());
            for (String path : item.files) names.put(new File(path).getName());
            entry.put("attachments", names);
        }
        if (item.type == ClaudedroidChat.Type.PERMISSION) {
            entry.put("id", item.requestId).put("state", item.permission).put("toolName", item.toolName);
            // What does not show whole in the card: to read it before allowing it.
            if (item.permission == ClaudedroidChat.PENDING && item.hasMore()) entry.put("full", cut(ClaudedroidToolText.readable(item.input), WEB_TEXT));
            JSONArray questions = item.isQuestion() && item.input != null ? item.input.optJSONArray("questions") : null;
            if (questions != null) {
                entry.put("questions", questions);
                JSONObject chosen = new JSONObject();
                for (Map.Entry<Integer, Set<String>> choice : item.choices.entrySet())
                    chosen.put(String.valueOf(choice.getKey()), new JSONArray(choice.getValue()));
                entry.put("chosen", chosen);
            }
        }
        return entry;
    }

    /** What a tool line did, for the web page's detail view, or null. */
    @Nullable
    static JSONObject toolDetail(ClaudedroidChat chat, long id) throws JSONException {
        for (ClaudedroidChat.Item item : chat.getItems())
            if (item.id == id && item.type == ClaudedroidChat.Type.TOOL)
                return new JSONObject()
                    .put("tool", item.tool == null ? "" : item.tool)
                    .put("input", item.toolInput == null ? "" : item.toolInput)
                    .put("output", item.output == null ? "" : item.output)
                    .put("error", item.toolError);
        return null;
    }

    /** The models, effort levels and modes the web page can choose from. */
    static JSONObject options(ClaudedroidChat chat) throws JSONException {
        JSONArray models = new JSONArray();
        for (ClaudedroidModels.Model model : ClaudedroidModels.list())
            models.put(new JSONObject().put("value", model.value).put("name", model.name)
                .put("description", model.description).put("more", model.more));
        return new JSONObject()
            .put("models", models)
            .put("efforts", new JSONArray(chat.getEffortLevels()))
            .put("ultracode", chat.hasUltracode())
            .put("modes", new JSONArray(java.util.Arrays.asList(ClaudedroidChat.MODES)));
    }

    /**
     * Every project (General first) with its chats, for the web page: the open one ("open") and
     * the earlier ones (their file names). Only those containing query, when there is one.
     */
    static JSONObject chats(Context context, ClaudedroidChat chat, String query) throws JSONException {
        String find = ClaudedroidText.fold(ClaudedroidText.searchable(query));
        JSONArray projects = new JSONArray();
        for (ClaudedroidProjects.Project project : ClaudedroidProjects.list(context)) {
            boolean current = project.id.equals(chat.getProject().id);
            JSONArray chats = new JSONArray();
            for (ClaudedroidChats.Saved saved : chat.getChats(project.id, false)) {
                if (!find.isEmpty() && !saved.contains(find)) continue;
                boolean open = saved.file.equals(ClaudedroidProjects.getChatFile(project.id));
                chats.put(new JSONObject().put("key", open ? "open" : saved.file.getName()).put("title", saved.title)
                    .put("date", saved.date).put("open", open)
                    .put("doing", ClaudedroidChat.doing(saved).name()));
            }
            if (!find.isEmpty() && chats.length() == 0) continue;
            projects.put(new JSONObject()
                .put("id", project.id)
                .put("name", project.name)
                .put("general", project.isGeneral())
                .put("current", current)
                .put("chats", chats));
        }
        return new JSONObject().put("projects", projects);
    }
}
