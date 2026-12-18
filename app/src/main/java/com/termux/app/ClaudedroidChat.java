package com.termux.app;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;

import androidx.annotation.Nullable;

import com.termux.shared.logger.Logger;
import com.termux.shared.termux.TermuxConstants;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Claudedroid: the chat with Claude Code. Runs "claude -p" in stream-json mode (the same protocol
 * the Claude Agent SDK uses) and turns its JSON lines into chat items. Permission requests arrive
 * as "can_use_tool" control requests and are answered with the chat's Allow / Deny buttons.
 *
 * It is a singleton, so the conversation survives the screen being closed or recreated. The
 * visible items are saved to ~/.claudedroid/chat.json and the Claude Code session id is used with
 * --resume, so the chat also continues after the app is restarted.
 *
 * Everything except the process I/O runs on the main thread.
 */
final class ClaudedroidChat {

    enum Type { USER, ASSISTANT, TOOL, PERMISSION, ERROR }

    /** Permission states. */
    static final int PENDING = 0, ALLOWED = 1, DENIED = 2;

    static final class Item {
        final Type type;
        final StringBuilder text = new StringBuilder();
        /** TOOL and PERMISSION: tool name. */
        String tool;
        /** PERMISSION. */
        String requestId;
        JSONObject input;
        int permission = PENDING;

        Item(Type type, String text) {
            this.type = type;
            this.text.append(text);
        }
    }

    interface Listener {
        void onItemAdded(Item item);
        void onItemChanged(Item item);
        void onBusyChanged(boolean busy);
        void onCleared();
    }

    /** Permission modes, in the order the mode button cycles through them (like Shift+Tab). */
    static final String[] MODES = {"default", "acceptEdits", "plan"};

    private static final String LOG_TAG = "ClaudedroidChat";
    private static final int MAX_SAVED_ITEMS = 200;

    private static ClaudedroidChat sInstance;

    private final Handler mHandler = new Handler(Looper.getMainLooper());
    /** Writes to claude's stdin off the main thread, in order. */
    private final ExecutorService mWriter = Executors.newSingleThreadExecutor();
    private final List<Item> mItems = new ArrayList<>();
    private final Set<String> mStreamedMessages = new HashSet<>();
    private final ArrayDeque<String> mStderrTail = new ArrayDeque<>();

    private Context mContext;
    private Listener mListener;
    /** The project this chat belongs to: Claude works in its folder. */
    private ClaudedroidProjects.Project mProject;
    private Process mProcess;
    private OutputStream mStdin;
    private String mSessionId;
    private int mMode;
    private boolean mBusy;
    private boolean mInterrupted;
    /** Assistant item receiving streamed text, or null. */
    private Item mStreaming;

    static synchronized ClaudedroidChat get(Context context) {
        if (sInstance == null) {
            sInstance = new ClaudedroidChat();
            sInstance.mContext = context.getApplicationContext();
            sInstance.mProject = ClaudedroidProjects.current(context);
            sInstance.load();
        }
        return sInstance;
    }

    List<Item> getItems() { return mItems; }
    ClaudedroidProjects.Project getProject() { return mProject; }

    /**
     * Opens the chat of another project. Not while Claude is answering (returns false then):
     * the answer would be lost.
     */
    boolean switchProject(ClaudedroidProjects.Project project) {
        if (project.id.equals(mProject.id)) return true;
        if (mBusy) return false;
        stopProcess();
        save();
        mItems.clear();
        mStreamedMessages.clear();
        mStreaming = null;
        mSessionId = null;
        mMode = 0;
        mProject = project;
        ClaudedroidProjects.setCurrent(mContext, project.id);
        load();
        if (mListener != null) mListener.onCleared();
        return true;
    }

    /** The account changed (login, logout): the next message starts Claude Code again. */
    void restart() {
        if (!mBusy) stopProcess();
    }
    boolean isBusy() { return mBusy; }
    String getMode() { return MODES[mMode]; }

    /** The chat screen while it is visible, or null: then replies and permission requests are notified. */
    void setListener(@Nullable Listener listener) {
        mListener = listener;
        if (listener != null) ClaudedroidNotifications.cancelChat(mContext);
    }

    // ---------------------------------------------------------------- actions from the screen

    void send(String text) {
        if (mBusy || text.trim().isEmpty()) return;
        if (mProcess == null && !startProcess()) return;

        addItem(new Item(Type.USER, text));
        mInterrupted = false;
        setBusy(true);
        try {
            JSONObject message = new JSONObject()
                .put("type", "user")
                .put("message", new JSONObject().put("role", "user").put("content", text))
                .put("parent_tool_use_id", JSONObject.NULL)
                .put("session_id", "default");
            write(message);
        } catch (JSONException e) {
            Logger.logStackTraceWithMessage(LOG_TAG, "Could not build the message", e);
        }
    }

    /** Stops the current answer, like Esc in the terminal. */
    void interrupt() {
        if (mProcess == null || !mBusy) return;
        mInterrupted = true;
        sendControlRequest(new JSONObject(), "interrupt");
    }

    /** Answer from the notification buttons. */
    void answerPermission(String requestId, boolean allow) {
        for (Item item : mItems)
            if (item.type == Type.PERMISSION && requestId.equals(item.requestId)) {
                answerPermission(item, allow);
                return;
            }
    }

    void answerPermission(Item item, boolean allow) {
        if (item.permission != PENDING) return;
        item.permission = allow ? ALLOWED : DENIED;
        notifyChanged(item);
        try {
            JSONObject answer = new JSONObject().put("behavior", allow ? "allow" : "deny");
            if (allow) answer.put("updatedInput", item.input != null ? item.input : new JSONObject());
            else answer.put("message", "The user denied this action.");
            write(new JSONObject()
                .put("type", "control_response")
                .put("response", new JSONObject()
                    .put("subtype", "success")
                    .put("request_id", item.requestId)
                    .put("response", answer)));
        } catch (JSONException e) {
            Logger.logStackTraceWithMessage(LOG_TAG, "Could not answer the permission request", e);
        }
    }

    /** Next permission mode: Ask → Auto-accept edits → Plan. */
    void cycleMode() {
        mMode = (mMode + 1) % MODES.length;
        if (mProcess != null) {
            try {
                sendControlRequest(new JSONObject().put("mode", MODES[mMode]), "set_permission_mode");
            } catch (JSONException ignored) {}
        }
    }

    /** New conversation: stops Claude Code and forgets the session. */
    void clear() {
        stopProcess();
        mItems.clear();
        mStreamedMessages.clear();
        mStreaming = null;
        mSessionId = null;
        setBusy(false);
        save();
        if (mListener != null) mListener.onCleared();
    }

    // ---------------------------------------------------------------- process

    private boolean startProcess() {
        List<String> command = new ArrayList<>();
        command.add("exec claude \"$@\"");
        command.add("claude");
        command.add("-p");
        command.add("--input-format");
        command.add("stream-json");
        command.add("--output-format");
        command.add("stream-json");
        command.add("--verbose");
        command.add("--include-partial-messages");
        command.add("--permission-prompt-tool");
        command.add("stdio");
        command.add("--permission-mode");
        command.add(MODES[mMode]);
        if (mSessionId != null) {
            command.add("--resume");
            command.add(mSessionId);
        }
        command.add(0, "-c");

        final Process process;
        try {
            File directory = mProject.getDirectory();
            //noinspection ResultOfMethodCallIgnored
            directory.mkdirs();
            process = ClaudedroidProcess.startBashIn(mContext, directory, false, command.toArray(new String[0]));
        } catch (Exception e) {
            Logger.logStackTraceWithMessage(LOG_TAG, "Could not start Claude Code", e);
            addItem(new Item(Type.ERROR, ClaudedroidLocale.getString(mContext, com.termux.R.string.claudedroid_chat_start_failed)
                + "\n" + e.getMessage()));
            return false;
        }
        mProcess = process;
        mStdin = process.getOutputStream();
        mStderrTail.clear();
        sendControlRequest(new JSONObject(), "initialize");

        new Thread(() -> readStdout(process), "claudedroid-chat-out").start();
        new Thread(() -> readStderr(process), "claudedroid-chat-err").start();
        return true;
    }

    private void stopProcess() {
        Process process = mProcess;
        mProcess = null;
        mStdin = null;
        if (process != null) process.destroy();
    }

    private void readStdout(Process process) {
        try (BufferedReader reader = new BufferedReader(
            new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                if (!line.startsWith("{")) continue;
                final String json = line;
                mHandler.post(() -> {
                    if (mProcess != process) return; // an old process
                    try {
                        handle(new JSONObject(json));
                    } catch (JSONException e) {
                        Logger.logError(LOG_TAG, "Bad line from Claude Code: " + e.getMessage());
                    }
                });
            }
            process.waitFor();
        } catch (Exception e) {
            Logger.logDebug(LOG_TAG, "Claude Code output closed: " + e.getMessage());
        }
        mHandler.post(() -> onProcessExited(process));
    }

    private void readStderr(Process process) {
        try (BufferedReader reader = new BufferedReader(
            new InputStreamReader(process.getErrorStream(), StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                final String text = line.replaceAll("\u001B\\[[0-9;]*[A-Za-z]", "").trim();
                if (text.isEmpty()) continue;
                Logger.logDebug(LOG_TAG, "stderr: " + text);
                mHandler.post(() -> {
                    mStderrTail.addLast(text);
                    while (mStderrTail.size() > 6) mStderrTail.removeFirst();
                });
            }
        } catch (Exception ignored) {}
    }

    private void onProcessExited(Process process) {
        if (mProcess != process) return; // stopped on purpose (new chat)
        mProcess = null;
        mStdin = null;
        mStreaming = null;
        if (mBusy) {
            StringBuilder message = new StringBuilder(ClaudedroidLocale.getString(mContext, com.termux.R.string.claudedroid_chat_exited));
            for (String line : mStderrTail) message.append('\n').append(line);
            addItem(new Item(Type.ERROR, message.toString()));
            setBusy(false);
            if (mListener == null) ClaudedroidNotifications.notifyReply(mContext, true, message.toString());
        }
        save();
    }

    private void write(JSONObject object) {
        final OutputStream stdin = mStdin;
        if (stdin == null) return;
        final byte[] bytes = (object.toString() + "\n").getBytes(StandardCharsets.UTF_8);
        mWriter.execute(() -> {
            try {
                stdin.write(bytes);
                stdin.flush();
            } catch (Exception e) {
                Logger.logDebug(LOG_TAG, "Could not write to Claude Code: " + e.getMessage());
            }
        });
    }

    private void sendControlRequest(JSONObject request, String subtype) {
        try {
            write(new JSONObject()
                .put("type", "control_request")
                .put("request_id", UUID.randomUUID().toString())
                .put("request", request.put("subtype", subtype)));
        } catch (JSONException ignored) {}
    }

    // ---------------------------------------------------------------- protocol

    private void handle(JSONObject message) throws JSONException {
        // Messages from subagents (Task tool) are not shown, only the main conversation.
        if (!message.isNull("parent_tool_use_id") && message.has("parent_tool_use_id")) return;

        switch (message.optString("type")) {
            case "system":
                if ("init".equals(message.optString("subtype"))) mSessionId = message.optString("session_id", mSessionId);
                break;
            case "stream_event":
                handleStreamEvent(message);
                break;
            case "assistant":
                handleAssistant(message.getJSONObject("message"));
                break;
            case "control_request":
                handleControlRequest(message);
                break;
            case "result":
                handleResult(message);
                break;
        }
    }

    private void handleStreamEvent(JSONObject message) {
        JSONObject event = message.optJSONObject("event");
        if (event == null) return;
        String type = event.optString("type");
        if ("content_block_start".equals(type)) {
            JSONObject block = event.optJSONObject("content_block");
            if (block != null && "text".equals(block.optString("type"))) {
                mStreaming = new Item(Type.ASSISTANT, "");
                addItem(mStreaming);
                String messageId = message.optString("api_message_id", "");
                if (!messageId.isEmpty()) mStreamedMessages.add(messageId);
            }
        } else if ("content_block_delta".equals(type)) {
            JSONObject delta = event.optJSONObject("delta");
            if (mStreaming != null && delta != null && "text_delta".equals(delta.optString("type"))) {
                mStreaming.text.append(delta.optString("text"));
                notifyChanged(mStreaming);
            }
        } else if ("content_block_stop".equals(type)) {
            mStreaming = null;
        }
    }

    private void handleAssistant(JSONObject message) {
        boolean streamed = mStreamedMessages.contains(message.optString("id"));
        JSONArray content = message.optJSONArray("content");
        if (content == null) return;
        for (int i = 0; i < content.length(); i++) {
            JSONObject block = content.optJSONObject(i);
            if (block == null) continue;
            String type = block.optString("type");
            if ("text".equals(type) && !streamed) {
                String text = block.optString("text");
                if (!text.trim().isEmpty()) addItem(new Item(Type.ASSISTANT, text));
            } else if ("tool_use".equals(type)) {
                Item item = new Item(Type.TOOL, describeTool(block.optJSONObject("input")));
                item.tool = block.optString("name");
                addItem(item);
            }
        }
    }

    private void handleControlRequest(JSONObject message) throws JSONException {
        JSONObject request = message.getJSONObject("request");
        String requestId = message.optString("request_id");
        if ("can_use_tool".equals(request.optString("subtype"))) {
            Item item = new Item(Type.PERMISSION, describeTool(request.optJSONObject("input")));
            item.tool = request.optString("display_name", request.optString("tool_name"));
            item.requestId = requestId;
            item.input = request.optJSONObject("input");
            addItem(item);
            if (mListener == null)
                ClaudedroidNotifications.notifyPermission(mContext, requestId, item.tool, item.text.toString());
        } else {
            // Anything else (hooks, MCP) is not supported here: answer so Claude Code does not wait.
            write(new JSONObject()
                .put("type", "control_response")
                .put("response", new JSONObject()
                    .put("subtype", "error")
                    .put("request_id", requestId)
                    .put("error", "Not supported by Claudedroid")));
        }
    }

    private void handleResult(JSONObject message) {
        mStreaming = null;
        if (mInterrupted) {
            addItem(new Item(Type.ERROR, ClaudedroidLocale.getString(mContext, com.termux.R.string.claudedroid_chat_stopped)));
        } else if (message.optBoolean("is_error") || !"success".equals(message.optString("subtype"))) {
            String text = message.optString("result");
            if (text.isEmpty()) {
                JSONArray errors = message.optJSONArray("errors");
                text = errors != null && errors.length() > 0 ? errors.optString(0) : message.optString("subtype");
            }
            String lower = text.toLowerCase();
            if (lower.contains("login") || lower.contains("log in") || lower.contains("api key") || lower.contains("auth"))
                text += "\n\n" + ClaudedroidLocale.getString(mContext, com.termux.R.string.claudedroid_chat_login_hint);
            addItem(new Item(Type.ERROR, text));
        }
        // Permission requests left unanswered no longer matter.
        for (Item item : mItems)
            if (item.type == Type.PERMISSION && item.permission == PENDING) {
                item.permission = DENIED;
                notifyChanged(item);
            }
        setBusy(false);
        save();
        if (mListener == null && !mInterrupted && !mItems.isEmpty()) {
            Item last = mItems.get(mItems.size() - 1);
            String text = last.text.toString().trim();
            if (text.length() > 600) text = text.substring(0, 600) + "…";
            if (last.type == Type.ERROR || last.type == Type.ASSISTANT)
                ClaudedroidNotifications.notifyReply(mContext, last.type == Type.ERROR, text);
        }
    }

    /** Short description of a tool call: the file, command, pattern or address it works on. */
    private static String describeTool(@Nullable JSONObject input) {
        if (input == null) return "";
        for (String key : new String[]{"command", "file_path", "notebook_path", "pattern", "url", "query", "description", "prompt"}) {
            String value = input.optString(key, "");
            if (!value.isEmpty()) {
                value = shortenPath(value);
                return value.length() > 400 ? value.substring(0, 400) + "…" : value;
            }
        }
        return "";
    }

    /** The home folder as "~", as the terminal shows it. */
    static String shortenPath(String value) {
        return value.replace("/data/data/com.termux/files/home", "~");
    }

    // ---------------------------------------------------------------- items

    private void addItem(Item item) {
        mItems.add(item);
        if (mListener != null) mListener.onItemAdded(item);
    }

    private void notifyChanged(Item item) {
        if (mListener != null) mListener.onItemChanged(item);
    }

    private void setBusy(boolean busy) {
        if (mBusy == busy) return;
        mBusy = busy;
        // Keeps the app alive while Claude works, even with the screen off.
        if (busy) ClaudedroidChatService.start(mContext);
        else ClaudedroidChatService.stop(mContext);
        if (mListener != null) mListener.onBusyChanged(busy);
    }

    // ---------------------------------------------------------------- saved chat

    private File getChatFile() {
        return ClaudedroidProjects.getChatFile(mProject.id);
    }

    private void save() {
        try {
            JSONArray items = new JSONArray();
            int first = Math.max(0, mItems.size() - MAX_SAVED_ITEMS);
            for (Item item : mItems.subList(first, mItems.size())) {
                if (item.type == Type.PERMISSION) continue;
                items.put(new JSONObject()
                    .put("type", item.type.name())
                    .put("text", item.text.toString())
                    .put("tool", item.tool == null ? "" : item.tool));
            }
            JSONObject chat = new JSONObject()
                .put("session_id", mSessionId == null ? "" : mSessionId)
                .put("mode", mMode)
                .put("items", items);
            File file = getChatFile();
            //noinspection ResultOfMethodCallIgnored
            file.getParentFile().mkdirs();
            try (OutputStream out = new FileOutputStream(file)) {
                out.write(chat.toString().getBytes(StandardCharsets.UTF_8));
            }
        } catch (Exception e) {
            Logger.logStackTraceWithMessage(LOG_TAG, "Could not save the chat", e);
        }
    }

    private void load() {
        File file = getChatFile();
        if (!file.isFile()) return;
        try (FileInputStream in = new FileInputStream(file)) {
            byte[] bytes = new byte[(int) file.length()];
            int read = 0;
            while (read < bytes.length) {
                int count = in.read(bytes, read, bytes.length - read);
                if (count < 0) break;
                read += count;
            }
            JSONObject chat = new JSONObject(new String(bytes, 0, read, StandardCharsets.UTF_8));
            String sessionId = chat.optString("session_id");
            mSessionId = sessionId.isEmpty() ? null : sessionId;
            mMode = Math.max(0, Math.min(MODES.length - 1, chat.optInt("mode")));
            JSONArray items = chat.optJSONArray("items");
            if (items == null) return;
            for (int i = 0; i < items.length(); i++) {
                JSONObject saved = items.getJSONObject(i);
                Item item = new Item(Type.valueOf(saved.getString("type")), saved.optString("text"));
                String tool = saved.optString("tool");
                item.tool = tool.isEmpty() ? null : tool;
                mItems.add(item);
            }
        } catch (Exception e) {
            Logger.logStackTraceWithMessage(LOG_TAG, "Could not load the saved chat", e);
        }
    }
}
