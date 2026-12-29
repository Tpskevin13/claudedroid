package com.termux.app;

import androidx.annotation.Nullable;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Claudedroid: Claude's task list in a chat ({@link ClaudedroidChat}). TodoWrite sends the whole
 * list, TaskCreate / TaskUpdate one task. Shown above the message box instead of as tool lines.
 */
final class ClaudedroidTodos {

    /** A step of the list. */
    static final class Todo {
        String id;
        String text;
        /** "Running the tests": shown while it is in progress. */
        String active;
        /** "pending", "in_progress" or "completed". */
        String status = "pending";

        Todo(String id, String text, String active) {
            this.id = id;
            this.text = text;
            this.active = active;
        }

        boolean done() { return "completed".equals(status); }
        boolean running() { return "in_progress".equals(status); }
    }

    /** In order. */
    private final List<Todo> mTodos = new ArrayList<>();
    /** TaskCreate calls waiting for their task id, by tool use id. */
    private final Map<String, Todo> mCalls = new HashMap<>();

    List<Todo> list() { return mTodos; }

    void clear() {
        mTodos.clear();
        mCalls.clear();
    }

    /** Whether the tool is one that only reads the list: there is nothing to show. */
    static boolean isReading(String tool) {
        return "TaskList".equals(tool) || "TaskGet".equals(tool);
    }

    /** Claude used a tool. True when it changed the list. */
    boolean apply(String tool, String toolUseId, JSONObject input) {
        switch (tool) {
            case "TodoWrite":
                JSONArray todos = input.optJSONArray("todos");
                if (todos == null) return false;
                mTodos.clear();
                for (int i = 0; i < todos.length(); i++) {
                    JSONObject entry = todos.optJSONObject(i);
                    if (entry == null) continue;
                    Todo todo = new Todo(String.valueOf(i + 1), entry.optString("content"), entry.optString("activeForm"));
                    todo.status = entry.optString("status", "pending");
                    mTodos.add(todo);
                }
                return true;
            case "TaskCreate":
                // Claude Code numbers tasks 1, 2, 3...; the real id comes with the result.
                Todo created = new Todo(String.valueOf(mTodos.size() + 1), input.optString("subject"), input.optString("activeForm"));
                mTodos.add(created);
                mCalls.put(toolUseId, created);
                return true;
            case "TaskUpdate":
                update(input);
                return true;
            default:
                return false;
        }
    }

    private void update(JSONObject input) {
        String id = input.optString("taskId"), status = input.optString("status");
        for (Todo todo : new ArrayList<>(mTodos)) {
            if (!id.equals(todo.id)) continue;
            if ("deleted".equals(status)) mTodos.remove(todo);
            else if (!status.isEmpty()) todo.status = status;
            if (input.has("subject")) todo.text = input.optString("subject");
            if (input.has("activeForm")) todo.active = input.optString("activeForm");
        }
    }

    /** The result of a TaskCreate: the new task's id. */
    void created(String toolUseId, JSONObject task) {
        Todo todo = mCalls.remove(toolUseId);
        if (todo != null) todo.id = task.optString("id", todo.id);
    }

    JSONArray toJson() throws JSONException {
        JSONArray todos = new JSONArray();
        for (Todo todo : mTodos)
            todos.put(new JSONObject().put("id", todo.id).put("text", todo.text)
                .put("active", todo.active == null ? "" : todo.active).put("status", todo.status));
        return todos;
    }

    void load(@Nullable JSONArray todos) {
        for (int i = 0; todos != null && i < todos.length(); i++) {
            JSONObject saved = todos.optJSONObject(i);
            if (saved == null) continue;
            Todo todo = new Todo(saved.optString("id"), saved.optString("text"), saved.optString("active"));
            todo.status = saved.optString("status", "pending");
            mTodos.add(todo);
        }
    }
}
