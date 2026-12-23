package com.termux.app;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;

import androidx.annotation.Nullable;

import com.termux.shared.logger.Logger;
import com.termux.shared.termux.TermuxConstants;
import com.termux.shared.termux.shell.ClaudedroidProot;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.File;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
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

    /**
     * USAGE: the tokens and cost of a turn, shown small under the reply. THINKING: Claude's
     * reasoning, folded. NOTICE: something the app says about the chat itself (compacted...).
     */
    enum Type { USER, ASSISTANT, TOOL, PERMISSION, ERROR, USAGE, THINKING, NOTICE }

    /** Permission states. */
    static final int PENDING = 0, ALLOWED = 1, DENIED = 2;

    /** Item ids (main thread only). */
    private static long sNextItemId;

    static final class Item {
        final Type type;
        final StringBuilder text = new StringBuilder();
        /** TOOL and PERMISSION: tool name, as shown. */
        String tool;
        /** PERMISSION. */
        String requestId;
        /** PERMISSION: the tool's real name (ExitPlanMode, AskUserQuestion...). */
        String toolName = "";
        JSONObject input;
        int permission = PENDING;
        /** PERMISSION: its text was too long and is cut. */
        boolean partial;
        /** AskUserQuestion: the chosen option labels, by question index. */
        final Map<Integer, Set<String>> choices = new HashMap<>();
        /** USER: pictures sent with the message (files in ~/.claudedroid/attachments). */
        final List<String> images = new ArrayList<>();
        /** USER: other files sent with the message (paths in ~/.claudedroid/attachments). */
        final List<String> files = new ArrayList<>();
        /**
         * TOOL: id of the call, its input (JSON) and what it returned (null: still working), for the
         * detail view.
         */
        String toolUseId;
        String toolInput;
        String output;
        boolean toolError;
        /** USER: the message's uuid, to undo the file changes made after it (rewind_files). */
        String uuid;
        /** PERMISSION: the rules Claude Code offers for "Always allow", or null. */
        JSONArray suggestions;
        /** TOOL: the command's id while it runs, to read what it writes. */
        String taskId;
        /** TOOL of a subagent (Task / Agent): what it is doing now, or null. */
        String progress;
        /** TOOL of a subagent: the tools it used, one line each, for the detail view. */
        StringBuilder agentLog;

        /** For the web page: which item it is, and the chat version of its last change. */
        final long id = ++sNextItemId;
        long changed;

        boolean isQuestion() { return ASK_TOOL.equals(toolName); }
        boolean isPlan() { return PLAN_TOOL.equals(toolName); }
        /** A root or Shizuku command: read in full and answered in the chat screen only. */
        boolean isPower() { return ClaudedroidPower.isTool(toolName); }

        /** PERMISSION: there is more to read than its text (what is written in a file, other fields). */
        boolean hasMore() {
            if (input == null || isPlan() || isQuestion() || input.has("x") || input.has("x1")) return false;
            int fields = 0;
            for (java.util.Iterator<String> keys = input.keys(); keys.hasNext(); )
                if (!SMALL_FIELDS.contains(keys.next())) fields++;
            return partial || fields > 1;
        }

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
        /** Claude Code sent its list of models. */
        void onModelsChanged();
        /** The mode, model or effort changed elsewhere (the web link). */
        default void onSettingsChanged() {}
        /** The task list, background tasks, plan limits or context use changed. */
        default void onStatusChanged() {}
        /** Claude started or stopped writing, or {@link #getActivity} changed. */
        default void onActivityChanged() {}
    }

    /** The answer to a control request: the response, or null and an error. Main thread. */
    interface Reply {
        void on(@Nullable JSONObject response, @Nullable String error);
    }

    /** A step of Claude's task list (TodoWrite, or TaskCreate / TaskUpdate). */
    static final class Todo {
        String id;
        String text;
        /** "Running the tests": shown while it is in progress. */
        String active;
        /** "pending", "in_progress" or "completed". */
        String status = "pending";

        boolean done() { return "completed".equals(status); }
        boolean running() { return "in_progress".equals(status); }
    }

    /** A command or agent that keeps running in the background. */
    static final class Task {
        final String id;
        final String type;
        final String description;

        Task(String id, String type, String description) {
            this.id = id;
            this.type = type;
            this.description = description;
        }

        /** A shell command or a monitor (its output can be read), not an agent. */
        boolean isShell() { return !"local_agent".equals(type) && !type.contains("workflow"); }
    }

    /** A message written while Claude was answering: sent when it ends. */
    static final class Queued {
        final String text;
        final List<String> images;
        final List<String> files;

        Queued(String text, List<String> images, List<String> files) {
            this.text = text;
            this.images = images;
            this.files = files;
        }

        String label() {
            if (!text.trim().isEmpty()) return text.trim().replaceAll("\\s+", " ");
            return new File(files.isEmpty() ? images.get(0) : files.get(0)).getName();
        }
    }

    /** A model Claude Code offers (the same list as /model in the terminal). */
    static final class Model {
        /** What to pass to --model / set_model: "default", "opus", "claude-opus-5"... */
        final String value;
        /** "Opus 5.5", "Default (recommended)"... */
        final String name;
        final String description;
        /** Older models, shown under "More models". */
        final boolean more;

        Model(String value, String name, String description, boolean more) {
            this.value = value;
            this.name = name;
            this.description = description;
            this.more = more;
        }
    }

    /** Fields of a tool's input that say nothing about what it will do. */
    private static final List<String> SMALL_FIELDS = java.util.Arrays.asList("description", "timeout", "run_in_background",
        "offset", "limit", "replace_all", "output_mode");

    /** Claude asks the user questions with options. */
    static final String ASK_TOOL = "AskUserQuestion";
    /** Plan mode: Claude shows its plan and asks to start. */
    static final String PLAN_TOOL = "ExitPlanMode";

    /** Permission modes, in the order the mode button cycles through them (like Shift+Tab). */
    static final String[] MODES = {"default", "acceptEdits", "plan"};

    /** Until Claude Code has sent its list: the aliases every version knows. */
    private static final String[][] FALLBACK_MODELS = {
        {"default", "Default"}, {"opus", "Opus"}, {"sonnet", "Sonnet"}, {"haiku", "Haiku"}};

    private static final String LOG_TAG = "ClaudedroidChat";
    private static final int MAX_SAVED_ITEMS = 1000;
    /** Tool input and output kept in the saved chat (the detail view), per tool call. */
    private static final int MAX_SAVED_DETAIL = 8000;
    /** Only the last tools keep it when the chat is saved: the earlier ones, just their line. */
    private static final int MAX_SAVED_TOOLS = 100;
    /** While Claude answers the chat is saved this often: Android can close the app at any time. */
    private static final long SAVE_EVERY_MS = 4000;
    /** After Stop, Claude Code has this long to end the answer before it is closed. */
    private static final long STOP_TIMEOUT_MS = 10_000;
    /** Earlier chats kept per project. */
    private static final int MAX_HISTORY = 50;
    private static final String PREFS = "claudedroid";
    private static final String KEY_MODEL = "model";
    private static final String KEY_EFFORT = "effort";
    private static final String KEY_DEFAULT_MODE = "default_mode";
    private static final String KEY_PHRASES = "phrases";

    private static volatile ClaudedroidChat sInstance;

    /**
     * Writes the chats' files off the main thread, in order. Whatever reads or deletes those files
     * calls {@link #flush} first.
     */
    private static final ExecutorService sSaver = Executors.newSingleThreadExecutor();

    private final Handler mHandler = new Handler(Looper.getMainLooper());
    /** Writes to claude's stdin off the main thread, in order. */
    private final ExecutorService mWriter = Executors.newSingleThreadExecutor();
    private final List<Item> mItems = new ArrayList<>();
    private final Set<String> mStreamedMessages = new HashSet<>();
    private final ArrayDeque<String> mStderrTail = new ArrayDeque<>();

    private Context mContext;
    private Listener mListener;
    /** Goes up with every change to the visible chat: the web link waits for it. */
    private volatile long mVersion;
    /** The project this chat belongs to: Claude works in its folder. */
    private ClaudedroidProjects.Project mProject;
    private Process mProcess;
    private OutputStream mStdin;
    private String mSessionId;
    private int mMode;
    private boolean mBusy;
    private boolean mInterrupted;
    /** Assistant item receiving streamed text, or null. It joins the chat with its first words. */
    private Item mStreaming;
    private boolean mStreamingShown;
    /** What Claude Code is doing besides answering (compacting, trying again without a connection), or null. */
    @Nullable private String mActivity;
    /** The text of an error Claude Code shows as an answer: the turn's result brings it again. */
    @Nullable private String mApiError;
    /** Changes of the permission mode Claude Code has not confirmed yet. */
    private int mModeRequests;
    /** The conversation was lost and starts again: the next message tells Claude what was said before. */
    private boolean mStartedOver;
    /** Id of the message being streamed (from its message_start event). */
    private String mStreamingMessageId = "";
    /** The account changed while Claude was answering: restart Claude Code when the answer ends. */
    private boolean mRestartPending;
    /** Tokens and cost of the whole chat (all its turns). */
    private double mChatCost;
    private long mChatTokens;
    /**
     * The chat's cost when Claude Code started: its "total_cost_usd" is a running total of
     * that process (it starts at 0 again with --resume), so it is added to this, not summed.
     */
    private double mCostBase;
    /** A name the user gave the chat, or null: then its first message. */
    @Nullable private String mTitle;
    /** The start of the first message: kept, because a long chat is saved without its beginning. */
    @Nullable private String mFirstTitle;
    /** When the user last sent a message in the open chat (0: never): its place in the side menu. */
    private long mDate;
    /** Its place when the user moved it, among the dates of the others (0: not moved). A new message forgets it. */
    private long mOrder;
    /** The open chat is one of the archived ones: it goes back with them, unless a message is sent in it. */
    private boolean mArchived;
    /** Index of the first item of the current turn, to find its reply for the notification. */
    private int mTurnStart;
    /** Id of the "initialize" request: its answer has the list of models. */
    private String mInitRequestId;
    /** Answers awaited for control requests, by request id. */
    private final Map<String, Reply> mReplies = new HashMap<>();
    /** Claude's task list, in order. */
    private final List<Todo> mTodos = new ArrayList<>();
    /** TaskCreate calls waiting for their task id, by tool use id. */
    private final Map<String, Todo> mTodoCalls = new HashMap<>();
    /** Background commands and agents, by task id. */
    private final Map<String, Task> mTasks = new java.util.LinkedHashMap<>();
    /** The plan's last rate limit information (rate_limit_event), or null. */
    @Nullable private JSONObject mRateLimit;
    /** Context window used, 0-100, or -1 while unknown. */
    private int mContextPercent = -1;
    private long mContextTokens, mContextMax;
    /** Messages whose echo already gave their uuid. */
    private final Set<Item> mEchoed = Collections.newSetFromMap(new java.util.WeakHashMap<>());
    /** Thinking item receiving streamed text, or null. */
    private Item mThinking;

    static synchronized ClaudedroidChat get(Context context) {
        if (sInstance == null) {
            sInstance = new ClaudedroidChat();
            sInstance.mContext = context.getApplicationContext();
            sInstance.mProject = ClaudedroidProjects.current(context);
            ClaudedroidProjects.writeCurrentDir(sInstance.mProject);
            sInstance.load();
            ClaudedroidDiagnostics.findCut(sInstance.mContext);
        }
        return sInstance;
    }

    /** The app's context once the chat exists (the phone server needs it), or null. */
    @Nullable
    static Context appContext() {
        ClaudedroidChat chat = sInstance;
        return chat == null ? null : chat.mContext;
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
        forget();
        mProject = project;
        ClaudedroidProjects.setCurrent(mContext, project.id);
        ClaudedroidProjects.writeCurrentDir(project);
        load();
        chatReplaced();
        return true;
    }

    /** Nothing of the open chat stays in memory: another one, or an empty one, takes its place. */
    private void forget() {
        mItems.clear();
        mStreamedMessages.clear();
        mStreaming = null;
        mApiError = null;
        mSessionId = null;
        mChatCost = 0;
        mChatTokens = 0;
        mTitle = null;
        mFirstTitle = null;
        mStartedOver = false;
        mDate = 0;
        mOrder = 0;
        mArchived = false;
        mMode = defaultModeIndex();
        resetStatus();
    }

    /** Another chat is open: the screens draw it from the start. */
    private void chatReplaced() {
        mVersion++;
        if (mListener != null) mListener.onCleared();
        ClaudedroidWidget.changed(mContext);
    }

    /**
     * A backup was restored: the open chat and the project are read again from the files. Not
     * while Claude is answering (the caller checks); nothing is saved first, or the restored
     * chat would be written over.
     */
    static void reload(Context context) {
        ClaudedroidChat chat = sInstance;
        if (chat == null) return;
        chat.stopProcess();
        chat.forget();
        chat.mModelList = null;
        chat.mProject = ClaudedroidProjects.current(context);
        ClaudedroidProjects.writeCurrentDir(chat.mProject);
        chat.load();
        chat.chatReplaced();
    }

    /** Before a copy replaces Claude Code's files: it ends (with what it had in the background). False while it answers. */
    boolean stopToRestore() {
        if (mBusy) return false;
        stopProcess();
        return true;
    }

    /** The account or a setting changed: the next message starts Claude Code again. */
    void restart() {
        // Not now while it works: that would cut the answer, or the commands left running.
        if (isWorking()) mRestartPending = true;
        else stopProcess();
    }
    boolean isBusy() { return mBusy; }

    /** Commands or agents Claude left running in the background, maybe after its answer ended. */
    boolean hasTasks() { return !mTasks.isEmpty(); }

    /** Answering, or with something still running: closing the app now would cut it. */
    boolean isWorking() { return mBusy || hasTasks(); }

    /** The permission mode new chats start in (Settings > Account), "default" (Ask) unless changed. */
    String getDefaultMode() {
        String mode = mContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_DEFAULT_MODE, MODES[0]);
        return java.util.Arrays.asList(MODES).contains(mode) ? mode : MODES[0];
    }

    void setDefaultMode(String mode) {
        mContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY_DEFAULT_MODE, mode).apply();
    }

    private int defaultModeIndex() {
        return java.util.Arrays.asList(MODES).indexOf(getDefaultMode());
    }
    String getMode() { return MODES[mMode]; }

    /** The chosen model ("default", "opus", "claude-opus-5"...), the same for every project. */
    String getModel() {
        String model = mContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_MODEL, "");
        return model.isEmpty() ? "default" : model;
    }

    private static File getModelsFile() {
        return new File(TermuxConstants.TERMUX_HOME_DIR_PATH, ".claudedroid/models.json");
    }

    /** The models' file, read once: it changes only when Claude Code sends another list. */
    @Nullable private JSONArray mModelList;

    private JSONArray modelList() {
        if (mModelList == null) {
            try {
                mModelList = new JSONArray(ClaudedroidTheme.readFile(getModelsFile()));
            } catch (JSONException e) {
                mModelList = new JSONArray();
            }
        }
        return mModelList;
    }

    /** The models Claude Code offers (saved from its last start), or the basic aliases. */
    List<Model> getModels() {
        List<Model> models = new ArrayList<>();
        JSONArray array = modelList();
        for (int i = 0; i < array.length(); i++) {
            JSONObject model = array.optJSONObject(i);
            String value = model == null ? "" : model.optString("value");
            if (value.isEmpty()) continue;
            models.add(new Model(value, model.optString("displayName", value),
                model.optString("description"), model.optBoolean("overflow")));
        }
        if (models.isEmpty())
            for (String[] model : FALLBACK_MODELS) models.add(new Model(model[0], model[1], "", false));
        return models;
    }

    boolean hasModelList() {
        return getModelsFile().length() > 0;
    }

    /** The chosen model's name ("Opus 5.5"); "Default" shows the model it stands for. */
    String getModelName() {
        String chosen = getModel();
        for (Model model : getModels())
            if (model.value.equals(chosen)) {
                if (!"default".equals(chosen)) return model.name;
                // "Opus 5.5 · For complex work…": the name is before the dot.
                int dot = model.description.indexOf(" · ");
                return dot > 0 ? model.description.substring(0, dot) : model.name;
            }
        return chosen.isEmpty() ? chosen : Character.toUpperCase(chosen.charAt(0)) + chosen.substring(1);
    }

    /**
     * Starts Claude Code without a message when the list of models is not known yet: its
     * first answer (to "initialize") has it. No message is sent, so it costs nothing.
     */
    void loadModels() {
        if (ClaudedroidInstaller.isInstalled() && mProcess == null && !mBusy && (!hasModelList() || !getCommandsFile().isFile())) startProcess();
    }

    /** The chosen effort ("low"... "max"), or "" for the model's default. */
    String getEffort() {
        return mContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_EFFORT, "");
    }

    /** The effort levels of the chosen model, as Claude Code lists them (empty: it has none). */
    List<String> getEffortLevels() {
        List<String> levels = new ArrayList<>();
        JSONArray array = modelList();
        String chosen = getModel();
        for (int i = 0; i < array.length(); i++) {
            JSONObject model = array.optJSONObject(i);
            if (model == null || !chosen.equals(model.optString("value")) || !model.optBoolean("supportsEffort")) continue;
            JSONArray supported = model.optJSONArray("supportedEffortLevels");
            for (int j = 0; supported != null && j < supported.length(); j++) levels.add(supported.optString(j));
        }
        return levels;
    }

    /** Changes the effort: Claude Code starts again with it (the conversation continues). */
    void setEffort(String effort) {
        if (effort.equals(getEffort())) return;
        mContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY_EFFORT, effort).apply();
        restart();
        settingsChanged();
    }

    /** A slash command Claude Code offers (built in, from a plugin or the user's own). */
    static final class Command {
        final String name;
        final String description;

        Command(String name, String description) {
            this.name = name;
            this.description = description;
        }
    }

    private static File getCommandsFile() {
        return new File(TermuxConstants.TERMUX_HOME_DIR_PATH, ".claudedroid/commands.json");
    }

    /** The slash commands of Claude Code's last start. */
    List<Command> getCommands() {
        List<Command> commands = new ArrayList<>();
        try {
            JSONArray array = new JSONArray(ClaudedroidTheme.readFile(getCommandsFile()));
            for (int i = 0; i < array.length(); i++) {
                JSONObject command = array.getJSONObject(i);
                String name = command.optString("name");
                if (!name.isEmpty()) commands.add(new Command(name, command.optString("description")));
            }
        } catch (Exception ignored) {}
        return commands;
    }

    /** Texts the user saved to send again ("Review this file", "Explain the error"...). */
    List<String> getPhrases() {
        List<String> phrases = new ArrayList<>();
        try {
            JSONArray array = new JSONArray(mContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_PHRASES, "[]"));
            for (int i = 0; i < array.length(); i++) phrases.add(array.optString(i));
        } catch (JSONException ignored) {}
        return phrases;
    }

    void addPhrase(String phrase) {
        List<String> phrases = getPhrases();
        if (phrase.trim().isEmpty() || phrases.contains(phrase)) return;
        phrases.add(0, phrase);
        savePhrases(phrases);
    }

    void removePhrase(String phrase) {
        List<String> phrases = getPhrases();
        phrases.remove(phrase);
        savePhrases(phrases);
    }

    private void savePhrases(List<String> phrases) {
        mContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY_PHRASES, new JSONArray(phrases).toString()).apply();
        ClaudedroidWidget.changed(mContext); // its suggestions
    }

    /**
     * Changes the model. While Claude Code runs it is changed right away (set_model); "default"
     * has no name to send, so Claude Code starts again with the next message instead.
     */
    void setModel(String model) {
        if (model.equals(getModel())) return;
        mContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY_MODEL, model).apply();
        settingsChanged();
        if (mProcess == null) return;
        if (!"default".equals(model)) {
            try {
                sendControlRequest(new JSONObject().put("model", model), "set_model");
            } catch (JSONException ignored) {}
        } else {
            restart();
        }
    }

    /** The chat screen while it is visible, or null: then replies and permission requests are notified. */
    void setListener(@Nullable Listener listener) {
        mListener = listener;
        if (listener != null) ClaudedroidNotifications.cancelChat(mContext);
    }

    /**
     * Stops telling this screen, unless another one took its place already (the floating panel
     * and the chat screen can hand over in either order).
     */
    void removeListener(Listener listener) {
        if (mListener != listener) return;
        mListener = null;
        notifyPermissions(true); // still waiting for the user: it can be answered from there too
    }

    // ---------------------------------------------------------------- status (tasks, limits, context)

    List<Todo> getTodos() { return mTodos; }
    private final List<Queued> mQueue = new ArrayList<>();
    /** Every command that went to the background: only those are worth a notification at their end. */
    private final Set<String> mBackgrounded = new HashSet<>();

    List<Queued> getQueue() { return new ArrayList<>(mQueue); }

    boolean isBackground(String taskId) { return mTasks.containsKey(taskId); }

    /** Whether text is coming in right now (else, while busy, Claude is thinking or using a tool). */
    boolean isWriting() { return mStreaming != null && mStreamingShown; }

    /** Claude asked for a permission (or asked something) and waits for the answer. */
    boolean isWaitingForUser() {
        for (int i = mItems.size() - 1; i >= 0; i--) {
            Item item = mItems.get(i);
            if (item.type == Type.USER) return false; // an earlier answer's no longer count
            if (item.type == Type.PERMISSION && item.permission == PENDING) return true;
        }
        return false;
    }

    /** "Compacting the conversation…", "No connection: trying again…", or null. */
    @Nullable String getActivity() { return mActivity; }

    private void setActivity(@Nullable String activity) {
        if (TextUtils.equals(mActivity, activity)) return;
        mActivity = activity;
        activityChanged();
    }

    private void activityChanged() {
        mVersion++;
        if (mListener != null) mListener.onActivityChanged();
        ClaudedroidWidget.changed(mContext);
    }

    private String getString(int text, Object... arguments) {
        return ClaudedroidLocale.getString(mContext, text, arguments);
    }

    /** Whether a command is still running, in the background or while Claude waits for it. */
    boolean isRunning(@Nullable String taskId) {
        if (taskId == null) return false;
        if (isBackground(taskId)) return true;
        if (!mBusy) return false;
        for (int i = mItems.size() - 1; i >= 0; i--)
            if (taskId.equals(mItems.get(i).taskId)) return mItems.get(i).output == null;
        return false;
    }

    /** What a command that ended returned to Claude, or null. */
    @Nullable String resultOf(String taskId) {
        for (Item item : mItems) if (taskId.equals(item.taskId)) return item.output;
        return null;
    }

    /** Sends a message, or keeps it for when Claude ends this answer. */
    boolean sendOrQueue(String text, List<String> images, List<String> files) {
        if (!mBusy) return send(text, images, files);
        if (text.trim().isEmpty() && images.isEmpty() && files.isEmpty()) return false;
        mQueue.add(new Queued(text, new ArrayList<>(images), new ArrayList<>(files)));
        statusChanged();
        save();
        return true;
    }

    void removeQueued(Queued queued) {
        if (!mQueue.remove(queued)) return;
        statusChanged();
        save();
    }

    /** Sends a waiting message now. Not while Claude answers. */
    void sendQueued(Queued queued) {
        if (mBusy || !mQueue.remove(queued)) return;
        statusChanged();
        send(queued.text, queued.images, queued.files);
    }

    List<Task> getTasks() { return new ArrayList<>(mTasks.values()); }
    @Nullable JSONObject getRateLimit() { return mRateLimit; }
    int getContextPercent() { return mContextPercent; }
    long getContextTokens() { return mContextTokens; }
    long getContextMax() { return mContextMax; }

    /** Hides the finished task list. */
    void clearTodos() {
        mTodos.clear();
        mTodoCalls.clear();
        statusChanged();
        save();
    }

    private void statusChanged() {
        mVersion++;
        if (mListener != null) mListener.onStatusChanged();
    }

    /** The background commands changed: the app has to stay alive while there are any. */
    private void tasksChanged() {
        mBackgrounded.addAll(mTasks.keySet());
        workChanged();
        statusChanged();
        ClaudedroidWidget.changed(mContext); // its "new chat" asks first when there are any
    }

    private void workChanged() {
        ClaudedroidDiagnostics.setBusy(mContext, isWorking());
        // Keeps the app alive while something runs, even with the screen off.
        ClaudedroidChatService.update(mContext);
    }

    /** A new chat: nothing of the old one's status is kept. */
    private void resetStatus() {
        mTodos.clear();
        mTodoCalls.clear();
        mTasks.clear();
        mQueue.clear();
        mBackgrounded.clear();
        mContextPercent = -1;
        mContextTokens = mContextMax = 0;
        mThinking = null;
        statusChanged();
    }

    /** Asks Claude Code how full the context window is (after each answer). */
    private void requestContext() {
        if (mProcess == null) return;
        try {
            sendControlRequest(new JSONObject().put("detail", "summary"), "get_context_usage", (response, error) -> {
                if (response == null) return;
                mContextPercent = (int) Math.round(response.optDouble("percentage", -1));
                mContextTokens = response.optLong("totalTokens");
                mContextMax = response.optLong("maxTokens");
                statusChanged();
            });
        } catch (JSONException ignored) {}
    }

    /** The full context breakdown and the plan's limits, for the usage sheet. Starts Claude Code if needed. */
    void requestUsage(Reply context, Reply plan) {
        if (mProcess == null && (mBusy || !startProcess())) {
            context.on(null, "");
            plan.on(null, "");
            return;
        }
        try {
            sendControlRequest(new JSONObject().put("detail", "summary"), "get_context_usage", (response, error) -> {
                if (response != null) {
                    mContextPercent = (int) Math.round(response.optDouble("percentage", -1));
                    mContextTokens = response.optLong("totalTokens");
                    mContextMax = response.optLong("maxTokens");
                    statusChanged();
                }
                context.on(response, error);
            });
            sendControlRequest(new JSONObject().put("skip_behaviors", true), "get_usage", plan);
        } catch (JSONException ignored) {}
    }

    /** Stops everything left in the background (the notification's button). */
    void stopTasks() {
        for (Task task : getTasks()) stopTask(task.id);
    }

    /** Stops a background command or agent. */
    void stopTask(String taskId) {
        try {
            sendControlRequest(new JSONObject().put("task_id", taskId), "stop_task", (response, error) -> {
                if (error == null) {
                    mTasks.remove(taskId);
                    tasksChanged();
                }
            });
        } catch (JSONException ignored) {}
    }

    /** The end of a background command's output. */
    void taskOutput(String taskId, Reply reply) {
        try {
            sendControlRequest(new JSONObject().put("task_id", taskId), "get_task_output", reply);
        } catch (JSONException ignored) {}
    }

    /**
     * Undoes the file changes Claude made since this message of yours (with dryRun, only says what
     * would change). Starts Claude Code with the chat's session if needed.
     */
    boolean rewind(Item message, boolean dryRun, Reply reply) {
        if (message.uuid == null || mBusy) return false;
        if (mProcess == null && !startProcess()) return false;
        try {
            JSONObject request = new JSONObject().put("user_message_id", message.uuid);
            if (dryRun) request.put("dry_run", true);
            sendControlRequest(request, "rewind_files", reply);
        } catch (JSONException e) {
            return false;
        }
        return true;
    }

    // ---------------------------------------------------------------- actions from the screen

    /**
     * Sends a message, with pictures (paths from {@link ClaudedroidImages#importImage}) and other
     * files (from {@link ClaudedroidImages#importFile}): Claude gets their paths and reads them.
     * False when it did not reach Claude (the chat says why).
     */
    boolean send(String text, List<String> images, List<String> files) {
        if (mBusy || text.trim().isEmpty() && images.isEmpty() && files.isEmpty()) return false;
        if (isClear(text) && images.isEmpty() && files.isEmpty()) {
            List<Queued> waiting = getQueue(); // written for the new chat
            clear();
            mQueue.addAll(waiting);
            if (!waiting.isEmpty()) sendQueued(waiting.get(0));
            return true;
        }
        mDate = System.currentTimeMillis(); // the chat goes up in the side menu
        mOrder = 0;
        mArchived = false;
        if (mRestartPending) {
            boolean cut = hasTasks();
            stopProcess(); // this message already uses the new account or settings
            if (cut) addItem(new Item(Type.NOTICE, getString(com.termux.R.string.claudedroid_tasks_restarted)));
        }
        if (mProcess == null && !startProcess()) {
            // The message is kept in the chat, before the reason.
            Item unsent = new Item(Type.USER, text);
            unsent.images.addAll(images);
            unsent.files.addAll(files);
            addItem(unsent);
            String reason = mStartError != null ? mStartError : "";
            addItem(new Item(Type.ERROR, reason));
            save();
            if (mListener == null) ClaudedroidNotifications.notifyReply(mContext, true, reason);
            return false;
        }

        mTurnStart = mItems.size();
        Item item = new Item(Type.USER, text);
        item.images.addAll(images);
        item.files.addAll(files);
        item.uuid = UUID.randomUUID().toString();
        addItem(item);
        mInterrupted = false;
        mApiError = null;
        setBusy(true);
        deliver(item);
        save(); // Android may close the app before the answer ends
        return true;
    }

    /** "/clear", as in the terminal: a new chat (this one stays in the history). */
    static boolean isClear(String text) {
        String command = text.trim();
        return "/clear".equals(command) || "/new".equals(command) || "/reset".equals(command);
    }

    /** Gives a message of the chat to Claude Code. */
    private void deliver(Item item) {
        String before = "";
        if (mStartedOver && !item.text.toString().trim().startsWith("/")) { // a command must go alone
            mStartedOver = false;
            before = earlierMessages(item);
            if (!before.isEmpty()) addItem(new Item(Type.NOTICE, getString(com.termux.R.string.claudedroid_session_lost)));
        }
        final String uuid = item.uuid;
        final OutputStream stdin = mStdin;
        final List<String> paths = new ArrayList<>(item.images);
        StringBuilder withFiles = new StringBuilder(before).append(item.text);
        for (String file : item.files)
            withFiles.append(withFiles.length() > 0 ? "\n" : "").append("[Attached file: ").append(ClaudedroidProot.toVirtualPath(file)).append(']');
        final String fullText = withFiles.toString();
        // Built on the writer thread: reading and encoding the pictures takes a moment.
        mWriter.execute(() -> {
            try {
                Object content = fullText;
                if (!paths.isEmpty()) {
                    JSONArray blocks = new JSONArray();
                    for (String path : paths) {
                        String data = ClaudedroidImages.toBase64(path);
                        if (data == null) continue;
                        blocks.put(new JSONObject().put("type", "image").put("source", new JSONObject()
                            .put("type", "base64").put("media_type", "image/jpeg").put("data", data)));
                    }
                    if (!fullText.trim().isEmpty()) blocks.put(new JSONObject().put("type", "text").put("text", fullText));
                    // Claude Code rejects an empty message.
                    content = blocks.length() > 0 ? blocks : "[The attached picture could not be read]";
                }
                JSONObject message = new JSONObject()
                    .put("type", "user")
                    .put("message", new JSONObject().put("role", "user").put("content", content))
                    .put("parent_tool_use_id", JSONObject.NULL)
                    .put("uuid", uuid)
                    .put("session_id", "default");
                writeNow(stdin, message);
            } catch (JSONException e) {
                Logger.logStackTraceWithMessage(LOG_TAG, "Could not build the message", e);
            }
        });
    }

    /** The error of a session (--resume) that is not there. */
    private static final String NO_SESSION = "No conversation found with session ID";
    /** How much of the chat a conversation that starts over gets. */
    private static final int MAX_EARLIER_MESSAGE = 3000, MAX_EARLIER = 24_000;

    /**
     * Claude Code no longer has this conversation: it deletes them after 30 days, and a restored
     * backup does not bring them. Every message would fail: a new conversation takes its place,
     * with the chat's last messages, and the message that was waiting is sent to it.
     */
    private void startOver() {
        mSessionId = null;
        mStartedOver = true;
        stopProcess(); // it is closing by itself
        if (!mBusy) { // it had started for something else (the context, the models)
            save();
            return;
        }
        Item message = null;
        for (int i = mItems.size() - 1; i >= 0 && message == null; i--)
            if (mItems.get(i).type == Type.USER) message = mItems.get(i);
        if (mInterrupted || message == null || !startProcess()) {
            endTurn(true);
            addItem(new Item(Type.ERROR, mStartError != null && !mInterrupted ? mStartError
                : getString(com.termux.R.string.claudedroid_chat_stopped)));
            setBusy(false);
            save();
            return;
        }
        deliver(message);
        save();
    }

    /** The messages before this one as text, for a conversation that starts over ("": there are none). */
    private String earlierMessages(Item until) {
        ArrayDeque<String> messages = new ArrayDeque<>();
        int length = 0;
        for (int i = mItems.indexOf(until) - 1; i >= 0 && length < MAX_EARLIER; i--) {
            Item item = mItems.get(i);
            String text = item.text.toString().trim();
            if (text.isEmpty() || item.type != Type.USER && item.type != Type.ASSISTANT) continue;
            if (text.length() > MAX_EARLIER_MESSAGE) text = text.substring(0, MAX_EARLIER_MESSAGE) + "…";
            messages.addFirst((item.type == Type.USER ? "User: " : "Claude: ") + text);
            length += text.length();
        }
        if (messages.isEmpty()) return "";
        return "[This chat continues an earlier conversation that is no longer stored on this device. Its last messages, for context:]\n\n"
            + TextUtils.join("\n\n", messages) + "\n\n[End of the earlier messages. What the user writes now:]\n\n";
    }

    /** Stops the current answer, like Esc in the terminal. */
    void interrupt() {
        if (mProcess == null || !mBusy) return;
        if (!mInterrupted) mHandler.postDelayed(mForceStop, STOP_TIMEOUT_MS);
        mInterrupted = true;
        sendControlRequest(new JSONObject(), "interrupt");
    }

    /** Claude Code did not end the answer (it hangs, or there was none): the chat must not stay blocked. */
    private final Runnable mForceStop = this::forceStop;

    private void forceStop() {
        if (!mBusy || !mInterrupted) return;
        stopProcess();
        endTurn(true);
        addItem(new Item(Type.ERROR, getString(com.termux.R.string.claudedroid_chat_stopped)));
        setBusy(false);
        save();
    }

    /** The answer is over, for whatever reason: nothing of it is left open. @param cut it did not get to its end. */
    private void endTurn(boolean cut) {
        mHandler.removeCallbacks(mForceStop);
        mStreaming = null;
        mThinking = null;
        setActivity(null);
        for (Item item : mItems) {
            if (item.type != Type.TOOL || item.output != null) continue;
            item.output = ""; // it will never return: not "working" any more
            item.toolError = cut;
            item.progress = null;
            notifyChanged(item);
        }
        // With something in the background, what still waits is an agent's: it can be answered later.
        if (!hasTasks()) denyPending();
    }

    /** Answer from the notification buttons. */
    void answerPermission(String requestId, boolean allow) {
        for (Item item : mItems)
            if (item.type == Type.PERMISSION && requestId.equals(item.requestId)) {
                if (allow && item.isPower()) return; // only from the chat, where the whole command is shown
                answerPermission(item, allow);
                return;
            }
    }

    void answerPermission(Item item, boolean allow) {
        // A question needs its answers: "allow" from a notification cannot answer it.
        if (allow && item.isQuestion()) return;
        respond(item, allow, item.input);
    }

    /** "Always allow": allows and adds the rules Claude Code suggested, so it does not ask again. */
    void allowAlways(Item item) {
        if (item.suggestions == null || item.isQuestion()) return;
        respond(item, true, item.input, item.suggestions);
    }

    /**
     * AskUserQuestion: picks an option. A single-choice question set is sent as soon as every
     * question has an answer; with multiple choice the card shows "Send answers".
     */
    void chooseOption(Item item, int question, String label) {
        if (item.permission != PENDING || item.input == null) return;
        JSONArray questions = item.input.optJSONArray("questions");
        JSONObject entry = questions != null ? questions.optJSONObject(question) : null;
        if (entry == null) return;
        Set<String> chosen = item.choices.get(question);
        if (chosen == null) item.choices.put(question, chosen = new LinkedHashSet<>());
        if (entry.optBoolean("multiSelect")) {
            if (!chosen.remove(label)) chosen.add(label);
        } else {
            chosen.clear();
            chosen.add(label);
        }
        boolean anyMultiple = false;
        for (int i = 0; i < questions.length(); i++)
            if (questions.optJSONObject(i) != null && questions.optJSONObject(i).optBoolean("multiSelect")) anyMultiple = true;
        if (!anyMultiple && allAnswered(item)) sendAnswers(item);
        else notifyChanged(item);
    }

    static boolean allAnswered(Item item) {
        JSONArray questions = item.input == null ? null : item.input.optJSONArray("questions");
        if (questions == null) return false;
        for (int i = 0; i < questions.length(); i++) {
            Set<String> chosen = item.choices.get(i);
            if (chosen == null || chosen.isEmpty()) return false;
        }
        return true;
    }

    /** AskUserQuestion: answers go back in the tool input, as "answers": {question: labels}. */
    void sendAnswers(Item item) {
        if (item.permission != PENDING || !allAnswered(item)) return;
        try {
            JSONArray questions = item.input.getJSONArray("questions");
            JSONObject answers = new JSONObject();
            for (int i = 0; i < questions.length(); i++)
                answers.put(questions.getJSONObject(i).optString("question"), TextUtils.join(", ", item.choices.get(i)));
            JSONObject updated = new JSONObject(item.input.toString()).put("answers", answers);
            respond(item, true, updated);
        } catch (JSONException e) {
            Logger.logStackTraceWithMessage(LOG_TAG, "Could not send the answers", e);
        }
    }

    private void respond(Item item, boolean allow, @Nullable JSONObject updatedInput) {
        respond(item, allow, updatedInput, null);
    }

    /** @param always rules to add with an "allow" ("Always allow"), or null. */
    private void respond(Item item, boolean allow, @Nullable JSONObject updatedInput, @Nullable JSONArray always) {
        if (item.permission != PENDING) return;
        item.permission = allow ? ALLOWED : DENIED;
        if (allow && item.isPower()) ClaudedroidPower.approve(item.toolName, item.input);
        notifyChanged(item);
        // An approved plan ends plan mode in Claude Code: the mode button goes back to Ask.
        if (allow && item.isPlan()) {
            mMode = 0;
            save();
            settingsChanged();
        }
        writeAnswer(item, allow, updatedInput, always);
        notifyPermissions(false); // the next one, when there are several
    }

    /** What Claude is told when the user says no. */
    private static final String SAY_DENIED = "The user denied this action.", SAY_KEEP_PLANNING = "The user wants to keep planning.",
        SAY_SKIPPED = "The user skipped the question; they may answer in their next message.";

    private void writeAnswer(Item item, boolean allow, @Nullable JSONObject updatedInput, @Nullable JSONArray always) {
        try {
            JSONObject answer = new JSONObject().put("behavior", allow ? "allow" : "deny");
            if (allow) answer.put("updatedInput", updatedInput != null ? updatedInput : new JSONObject());
            if (allow && always != null) answer.put("updatedPermissions", always);
            if (!allow) answer.put("message", item.isQuestion() ? SAY_SKIPPED : item.isPlan() ? SAY_KEEP_PLANNING : SAY_DENIED);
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

    /** A permission mode of {@link #MODES}. */
    void setMode(String mode) {
        int index = java.util.Arrays.asList(MODES).indexOf(mode);
        if (index < 0 || index == mMode) return;
        mMode = index;
        if (mProcess != null) {
            try {
                mModeRequests++;
                sendControlRequest(new JSONObject().put("mode", MODES[mMode]), "set_permission_mode", (response, error) -> mModeRequests--);
            } catch (JSONException ignored) {}
        }
        save(); // the mode is kept with the chat
        settingsChanged();
    }

    /** Claude Code changed its mode (a plan was approved, or Claude started one): the button shows it. */
    private void syncMode(String mode) {
        int index = java.util.Arrays.asList(MODES).indexOf(mode);
        if (index < 0 || index == mMode || mModeRequests > 0) return; // the user's change is on its way
        mMode = index;
        save();
        settingsChanged();
    }

    /** The mode, model or effort changed: the screen and the web page show it. */
    private void settingsChanged() {
        mVersion++;
        if (mListener != null) mListener.onSettingsChanged();
    }

    /** New conversation: stops Claude Code and keeps the old one in the history. */
    void clear() {
        keep(null);
        empty();
    }

    /** Deletes the open chat, without keeping it in the history. Not while Claude answers (false). */
    boolean deleteOpen() {
        if (mBusy) return false;
        empty();
        return true;
    }

    private void empty() {
        stopProcess();
        ClaudedroidNotifications.cancelChat(mContext);
        endTurn(true);
        forget();
        setBusy(false);
        save();
        chatReplaced();
    }

    /** Gives the open chat a name of the user's. */
    void rename(String title) {
        mTitle = title.trim();
        settingsChanged();
        save();
    }

    // ---------------------------------------------------------------- process

    /** Why Claude Code could not start the last time, or null. */
    @Nullable private String mStartError;

    /**
     * Without a terminal, Claude Code stops the commands left in the background after 30 minutes
     * (2 hours at most): here they may run for a day. That also raises how long Claude waits for a
     * command, so after 2 minutes (as usual) it goes on in the background. The user's own values win.
     */
    static final String LONG_COMMANDS = "export BASH_DEFAULT_TIMEOUT_MS=\"${BASH_DEFAULT_TIMEOUT_MS:-86400000}\""
        + " BASH_MAX_TIMEOUT_MS=\"${BASH_MAX_TIMEOUT_MS:-86400000}\""
        + " CLAUDE_CODE_AUTO_BACKGROUND_TIMEOUT_MS=\"${CLAUDE_CODE_AUTO_BACKGROUND_TIMEOUT_MS:-120000}\"; ";

    private boolean startProcess() {
        mStartError = null;
        if (!ClaudedroidInstaller.isInstalled()) {
            mStartError = ClaudedroidLocale.getString(mContext, com.termux.R.string.claudedroid_not_installed_chat);
            return false;
        }
        List<String> command = new ArrayList<>();
        // RAM and CPU limits (Settings); file checkpoints so "Undo changes" can restore files;
        // task tools (off by default in print mode) feed the live task list.
        command.add(LONG_COMMANDS + "export CLAUDE_CODE_ENABLE_SDK_FILE_CHECKPOINTING=true CLAUDE_CODE_ENABLE_TODO_TOOLS=1; " + ClaudedroidLimits.wrap(mContext, "claude \"$@\""));
        command.add("claude");
        command.add("-p");
        command.add("--input-format");
        command.add("stream-json");
        command.add("--output-format");
        command.add("stream-json");
        command.add("--verbose");
        command.add("--include-partial-messages");
        command.add("--replay-user-messages"); // gives back each message's uuid, for "Undo changes"
        command.add("--permission-prompt-tool");
        command.add("stdio");
        command.add("--permission-mode");
        command.add(MODES[mMode]);
        String model = getModel();
        if (!"default".equals(model)) {
            command.add("--model");
            command.add(model);
        }
        String effort = getEffort();
        if (!effort.isEmpty() && getEffortLevels().contains(effort)) {
            command.add("--effort");
            command.add(effort);
        }
        // Attached files are kept there: Claude reads them without asking.
        command.add("--add-dir");
        command.add(ClaudedroidProot.toVirtualPath(ClaudedroidImages.getAttachmentsDirectory().getAbsolutePath()));
        if (!ClaudedroidImages.getAttachmentsDirectory().equals(ClaudedroidImages.getPrivateDirectory())) {
            // Files attached before v2.4 stay in the private folder.
            command.add("--add-dir");
            command.add(ClaudedroidProot.toVirtualPath(ClaudedroidImages.getPrivateDirectory().getAbsolutePath()));
        }
        // Chat panel: the phone's tools (an MCP server inside the app) and the user's MCP servers.
        command.addAll(ClaudedroidMcp.claudeArguments(mContext));
        if (mSessionId != null) {
            command.add("--resume");
            command.add(mSessionId);
        }
        command.add(0, "-c");
        ClaudedroidProfile.update(mContext); // the profile in ~/.claude/CLAUDE.md, up to date

        final Process process;
        try {
            File directory = mProject.getDirectory();
            //noinspection ResultOfMethodCallIgnored
            directory.mkdirs();
            process = ClaudedroidProcess.startBashIn(mContext, directory, false, command.toArray(new String[0]));
        } catch (Exception e) {
            Logger.logStackTraceWithMessage(LOG_TAG, "Could not start Claude Code", e);
            mStartError = ClaudedroidLocale.getString(mContext, com.termux.R.string.claudedroid_chat_start_failed)
                + "\n" + e.getMessage();
            return false;
        }
        mProcess = process;
        mStdin = process.getOutputStream();
        mCostBase = mChatCost;
        mStderrTail.clear();
        mInitRequestId = sendControlRequest(new JSONObject(), "initialize");
        try {
            // Thinking as readable summaries (the "Thinking" item); a CLI without it just answers an error.
            sendControlRequest(new JSONObject().put("max_thinking_tokens", JSONObject.NULL)
                .put("thinking_display", "summarized"), "set_max_thinking_tokens");
        } catch (JSONException ignored) {}

        new Thread(() -> readStdout(process), "claudedroid-chat-out").start();
        new Thread(() -> readStderr(process), "claudedroid-chat-err").start();
        return true;
    }

    private void stopProcess() {
        Process process = mProcess;
        final OutputStream stdin = mStdin;
        mProcess = null;
        mStdin = null;
        mRestartPending = false;
        if (process != null) {
            // destroy() alone leaves Claude working inside proot until its answer ends.
            ClaudedroidProcess.terminate(process, 1);
            mWriter.execute(() -> {
                try { stdin.close(); } catch (Exception ignored) {}
            });
        }
        failReplies();
        if (hasTasks()) {
            mTasks.clear();
            tasksChanged();
        }
    }

    /** Claude Code closed: requests still waiting get no answer. */
    private void failReplies() {
        if (mReplies.isEmpty()) return;
        List<Reply> waiting = new ArrayList<>(mReplies.values());
        mReplies.clear();
        for (Reply reply : waiting) reply.on(null, "closed");
    }

    private void readStdout(Process process) {
        try (BufferedReader reader = new BufferedReader(
            new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                if (!line.startsWith("{")) continue;
                final JSONObject message;
                try {
                    message = new JSONObject(line); // here: a file's content can be long
                } catch (JSONException e) {
                    Logger.logError(LOG_TAG, "Bad line from Claude Code: " + e.getMessage());
                    continue;
                }
                mHandler.post(() -> {
                    if (mProcess != process) return; // an old process
                    try {
                        handle(message);
                    } catch (Exception e) {
                        // A message this version does not understand must not close the app.
                        Logger.logStackTraceWithMessage(LOG_TAG, "Could not handle a message from Claude Code", e);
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
                    if (mProcess != process) return;
                    mStderrTail.addLast(text);
                    while (mStderrTail.size() > 6) mStderrTail.removeFirst();
                });
            }
        } catch (Exception ignored) {}
    }

    private void onProcessExited(Process process) {
        if (mProcess != process) return; // stopped on purpose (new chat)
        if (mSessionId != null && TextUtils.join("\n", mStderrTail).contains(NO_SESSION)) {
            startOver();
            return;
        }
        mProcess = null;
        mStdin = null;
        mRestartPending = false;
        failReplies();
        boolean hadTasks = hasTasks();
        if (hadTasks) {
            mTasks.clear(); // they ended with Claude Code
            tasksChanged();
        }
        endTurn(true);
        if (mBusy || hadTasks) {
            StringBuilder message = new StringBuilder(ClaudedroidLocale.getString(mContext,
                mBusy ? com.termux.R.string.claudedroid_chat_exited : com.termux.R.string.claudedroid_tasks_cut));
            for (String line : mStderrTail) message.append('\n').append(line);
            if (ClaudedroidProcess.wasKilled(process)) ClaudedroidDiagnostics.saveCut(mContext, ClaudedroidDiagnostics.Cut.CLAUDE);
            addItem(new Item(Type.ERROR, message.toString()));
            setBusy(false);
            if (mListener == null) ClaudedroidNotifications.notifyReply(mContext, true, message.toString());
        }
        save();
    }

    private void write(JSONObject object) {
        final OutputStream stdin = mStdin;
        if (stdin == null) return;
        final String line = object.toString();
        mWriter.execute(() -> writeNow(stdin, line));
    }

    /** On the writer thread. */
    private static void writeNow(@Nullable OutputStream stdin, Object line) {
        if (stdin == null) return;
        try {
            stdin.write((line + "\n").getBytes(StandardCharsets.UTF_8));
            stdin.flush();
        } catch (Exception e) {
            Logger.logDebug(LOG_TAG, "Could not write to Claude Code: " + e.getMessage());
        }
    }

    /** Returns the request's id. */
    private String sendControlRequest(JSONObject request, String subtype) {
        return sendControlRequest(request, subtype, null);
    }

    /** With a reply: called on the main thread when Claude Code answers (or closes). */
    private String sendControlRequest(JSONObject request, String subtype, @Nullable Reply reply) {
        String id = UUID.randomUUID().toString();
        if (reply != null) {
            if (mStdin == null) {
                mHandler.post(() -> reply.on(null, "closed"));
                return id;
            }
            mReplies.put(id, reply);
        }
        try {
            write(new JSONObject()
                .put("type", "control_request")
                .put("request_id", id)
                .put("request", request.put("subtype", subtype)));
        } catch (JSONException ignored) {}
        return id;
    }

    // ---------------------------------------------------------------- protocol

    private void handle(JSONObject message) throws JSONException {
        // Messages from subagents (Task tool): their tools are listed on the subagent's line.
        if (!message.isNull("parent_tool_use_id") && message.has("parent_tool_use_id")) {
            handleSubagent(message);
            return;
        }

        switch (message.optString("type")) {
            case "system":
                handleSystem(message);
                break;
            case "rate_limit_event":
                mRateLimit = message.optJSONObject("rate_limit_info");
                statusChanged();
                break;
            case "stream_event":
                handleStreamEvent(message);
                break;
            case "assistant":
                handleAssistant(message);
                break;
            case "user":
                handleUser(message);
                break;
            case "control_request":
                handleControlRequest(message);
                break;
            case "control_response":
                handleControlResponse(message.optJSONObject("response"));
                break;
            case "control_cancel_request":
                cancelPermission(message.optString("request_id"));
                break;
            case "result":
                handleResult(message);
                break;
        }
    }

    /** Claude goes on by itself when a background command ends: that is an answer like any other. */
    private void onTurnActivity() {
        if (mBusy) return;
        mTurnStart = mItems.size();
        mInterrupted = false;
        mApiError = null;
        setBusy(true);
    }

    private void handleStreamEvent(JSONObject message) {
        JSONObject event = message.optJSONObject("event");
        if (event == null) return;
        String type = event.optString("type");
        if ("message_start".equals(type)) {
            onTurnActivity();
            setActivity(null);
            // The id of the message being streamed: its full copy ("assistant") must not be shown again.
            JSONObject started = event.optJSONObject("message");
            mStreamingMessageId = started != null ? started.optString("id", "") : "";
        } else if ("content_block_start".equals(type)) {
            JSONObject block = event.optJSONObject("content_block");
            if (block != null && "thinking".equals(block.optString("type"))) {
                // Added with its first text: a hidden (empty) thinking block shows nothing.
                mThinking = new Item(Type.THINKING, block.optString("thinking"));
                if (mThinking.text.length() > 0) addItem(mThinking);
                String messageId = message.optString("api_message_id", mStreamingMessageId);
                if (!messageId.isEmpty()) mStreamedMessages.add(messageId);
            } else if (block != null && "text".equals(block.optString("type"))) {
                mStreaming = new Item(Type.ASSISTANT, "");
                mStreamingShown = false;
                String messageId = message.optString("api_message_id", mStreamingMessageId);
                if (!messageId.isEmpty()) mStreamedMessages.add(messageId);
            } else if (block != null && "tool_use".equals(block.optString("type")) && WRITING_TOOLS.contains(block.optString("name"))) {
                // The whole file goes by before the tool shows.
                setActivity(getString(com.termux.R.string.claudedroid_activity_file));
            }
        } else if ("content_block_delta".equals(type)) {
            JSONObject delta = event.optJSONObject("delta");
            if (mStreaming != null && delta != null && "text_delta".equals(delta.optString("type"))) {
                mStreaming.text.append(delta.optString("text"));
                if (mStreamingShown) {
                    notifyChanged(mStreaming);
                } else if (!mStreaming.text.toString().trim().isEmpty()) { // some answers start with an empty text
                    mStreamingShown = true;
                    addItem(mStreaming);
                }
            } else if (mThinking != null && delta != null && "thinking_delta".equals(delta.optString("type"))) {
                String thinking = delta.optString("thinking");
                if (thinking.isEmpty()) return;
                boolean added = mThinking.text.length() > 0;
                mThinking.text.append(thinking);
                if (added) notifyChanged(mThinking);
                else addItem(mThinking);
            }
        } else if ("content_block_stop".equals(type)) {
            boolean wrote = isWriting();
            mStreaming = null;
            mThinking = null;
            if (wrote) activityChanged(); // Claude goes on, but not writing here
        }
    }

    /** Tools whose input is a file's text. */
    private static final List<String> WRITING_TOOLS = java.util.Arrays.asList("Write", "Edit", "MultiEdit", "NotebookEdit");

    /** "system" messages: the start, and the tasks that run in the background or as subagents. */
    private void handleSystem(JSONObject message) {
        String taskId = message.optString("task_id");
        switch (message.optString("subtype")) {
            case "init": {
                String session = message.optString("session_id");
                if (!session.isEmpty() && !session.equals(mSessionId)) {
                    mSessionId = session;
                    save(); // the chat goes on from here, also if Android closes the app now
                }
                syncMode(message.optString("permissionMode"));
                ClaudedroidMcp.onInit(message.optJSONArray("mcp_servers"));
                break;
            }
            case "status":
                if ("requesting".equals(message.optString("status"))) onTurnActivity();
                if ("compacting".equals(message.optString("status")))
                    setActivity(getString(com.termux.R.string.claudedroid_activity_compacting));
                else setActivity(null);
                syncMode(message.optString("permissionMode"));
                break;
            case "compact_boundary": {
                JSONObject compact = message.optJSONObject("compact_metadata");
                long before = compact == null ? 0 : compact.optLong("pre_tokens"), after = compact == null ? 0 : compact.optLong("post_tokens");
                addItem(new Item(Type.NOTICE, before > 0 && after > 0
                    ? getString(com.termux.R.string.claudedroid_compacted_tokens, formatTokens(before), formatTokens(after))
                    : getString(com.termux.R.string.claudedroid_compacted)));
                break;
            }
            case "api_retry":
                // Up to 10 times, minutes in all: without this it looks as if Claude were still thinking.
                if (message.optInt("error_status") == 401)
                    setActivity(getString(com.termux.R.string.claudedroid_activity_retry_login, message.optInt("attempt"), message.optInt("max_retries")));
                else setActivity(message.isNull("error_status")
                    ? getString(com.termux.R.string.claudedroid_activity_retry, message.optInt("attempt"), message.optInt("max_retries"))
                    : getString(com.termux.R.string.claudedroid_activity_retry_error, message.optInt("error_status"),
                        message.optInt("attempt"), message.optInt("max_retries")));
                break;
            case "task_started": {
                Item agent = findTool(message.optString("tool_use_id"));
                if (agent != null) {
                    if (message.optString("task_type").contains("bash")) agent.taskId = taskId;
                    else agent.progress = message.optString("description");
                    notifyChanged(agent);
                }
                if (message.optBoolean("is_backgrounded") && !message.optBoolean("ambient") && !taskId.isEmpty()) {
                    mTasks.put(taskId, new Task(taskId, message.optString("task_type"), message.optString("description")));
                    tasksChanged();
                }
                break;
            }
            case "task_progress": {
                Item agent = findTool(message.optString("tool_use_id"));
                if (agent == null || agent.output != null) break;
                JSONObject usage = message.optJSONObject("usage");
                String summary = message.optString("summary");
                if (summary.isEmpty()) summary = message.optString("last_tool_name", message.optString("description"));
                int tools = usage == null ? 0 : usage.optInt("tool_uses");
                agent.progress = summary + (tools > 0 ? " · " + ClaudedroidLocale.getString(mContext,
                    com.termux.R.string.claudedroid_agent_tools, tools) : "");
                notifyChanged(agent);
                break;
            }
            case "task_notification":
                if (mTasks.remove(taskId) != null) tasksChanged();
                if (mBackgrounded.remove(taskId)) notifyTaskEnd(message);
                break;
            case "task_updated": {
                JSONObject patch = message.optJSONObject("patch");
                String status = patch == null ? "" : patch.optString("status");
                if (("completed".equals(status) || "failed".equals(status) || "killed".equals(status))
                    && mTasks.remove(taskId) != null) tasksChanged();
                break;
            }
            case "background_tasks_changed": {
                JSONArray tasks = message.optJSONArray("tasks");
                if (tasks == null) break;
                mTasks.clear();
                for (int i = 0; i < tasks.length(); i++) {
                    JSONObject task = tasks.optJSONObject(i);
                    if (task == null || task.optBoolean("ambient")) continue;
                    String id = task.optString("task_id");
                    mTasks.put(id, new Task(id, task.optString("task_type"), task.optString("description")));
                }
                tasksChanged();
                break;
            }
        }
    }

    /** Shorter commands end while the user is still looking. */
    private static final long LONG_COMMAND_MS = 60_000;

    /** A long command ended while the app was closed: a notification with the end of what it wrote. */
    private void notifyTaskEnd(JSONObject message) {
        String status = message.optString("status");
        boolean failed = "failed".equals(status);
        if (mListener != null || message.optLong("duration_ms") < LONG_COMMAND_MS || !failed && !"completed".equals(status)) return;
        String summary = message.optString("summary");
        taskOutput(message.optString("task_id"), (response, error) -> {
            String output = response == null ? "" : ClaudedroidTaskOutput.tail(response.optString("output"));
            if (output.length() > 400) output = "…" + output.substring(output.length() - 400);
            ClaudedroidNotifications.notifyTaskEnd(mContext, failed, output.isEmpty() ? summary : summary + "\n\n" + output);
        });
    }

    @Nullable
    private Item findTool(String toolUseId) {
        if (toolUseId == null || toolUseId.isEmpty()) return null;
        for (int i = mItems.size() - 1; i >= 0; i--) {
            Item item = mItems.get(i);
            if (item.type == Type.TOOL && toolUseId.equals(item.toolUseId)) return item;
        }
        return null;
    }

    /** A subagent's message: its tool calls are listed on its line and in its detail view. */
    private void handleSubagent(JSONObject message) {
        if (!"assistant".equals(message.optString("type"))) return;
        Item agent = findTool(message.optString("parent_tool_use_id"));
        JSONObject inner = message.optJSONObject("message");
        JSONArray content = inner == null ? null : inner.optJSONArray("content");
        if (agent == null || content == null || agent.output != null) return;
        for (int i = 0; i < content.length(); i++) {
            JSONObject block = content.optJSONObject(i);
            if (block == null || !"tool_use".equals(block.optString("type"))) continue;
            String line = toolLabel(block.optString("name"));
            String detail = describeTool(block.optJSONObject("input"));
            if (!detail.isEmpty()) line += " · " + (detail.length() > 120 ? detail.substring(0, 120) + "…" : detail);
            if (agent.agentLog == null) agent.agentLog = new StringBuilder();
            if (agent.agentLog.length() < MAX_SAVED_DETAIL) agent.agentLog.append("• ").append(line).append('\n');
            agent.progress = line;
            notifyChanged(agent);
        }
    }

    /**
     * Claude's task list: TodoWrite sends the whole list, TaskCreate / TaskUpdate one task. Shown
     * above the message box instead of as tool lines (returns true then).
     */
    private boolean todoTool(String name, String toolUseId, @Nullable JSONObject input) {
        if (input == null) return false;
        switch (name) {
            case "TodoWrite": {
                JSONArray todos = input.optJSONArray("todos");
                if (todos == null) return false;
                mTodos.clear();
                for (int i = 0; i < todos.length(); i++) {
                    JSONObject entry = todos.optJSONObject(i);
                    if (entry == null) continue;
                    Todo todo = new Todo();
                    todo.id = String.valueOf(i + 1);
                    todo.text = entry.optString("content");
                    todo.active = entry.optString("activeForm");
                    todo.status = entry.optString("status", "pending");
                    mTodos.add(todo);
                }
                break;
            }
            case "TaskCreate": {
                Todo todo = new Todo();
                // Claude Code numbers tasks 1, 2, 3...; the real id comes with the result.
                todo.id = String.valueOf(mTodos.size() + 1);
                todo.text = input.optString("subject");
                todo.active = input.optString("activeForm");
                mTodos.add(todo);
                mTodoCalls.put(toolUseId, todo);
                break;
            }
            case "TaskUpdate": {
                String id = input.optString("taskId");
                for (Todo todo : new ArrayList<>(mTodos)) {
                    if (!id.equals(todo.id)) continue;
                    String status = input.optString("status");
                    if ("deleted".equals(status)) mTodos.remove(todo);
                    else if (!status.isEmpty()) todo.status = status;
                    if (input.has("subject")) todo.text = input.optString("subject");
                    if (input.has("activeForm")) todo.active = input.optString("activeForm");
                }
                break;
            }
            case "TaskList":
            case "TaskGet":
                return true; // reading the list: nothing to show
            default:
                return false;
        }
        statusChanged();
        return true;
    }

    private void handleAssistant(JSONObject outer) {
        JSONObject message = outer.optJSONObject("message");
        JSONArray content = message == null ? null : message.optJSONArray("content");
        if (content == null) return;
        boolean streamed = mStreamedMessages.contains(message.optString("id"));
        onTurnActivity();
        setActivity(null);
        if (outer.optBoolean("is_api_error_message") || !outer.isNull("error")) {
            mApiError = resultText(content); // the result says it again, as an error
            return;
        }
        for (int i = 0; i < content.length(); i++) {
            JSONObject block = content.optJSONObject(i);
            if (block == null) continue;
            String type = block.optString("type");
            if ("text".equals(type) && !streamed) {
                String text = block.optString("text");
                if (!text.trim().isEmpty()) addItem(new Item(Type.ASSISTANT, text));
            } else if ("thinking".equals(type) && !streamed) {
                String text = block.optString("thinking");
                if (!text.trim().isEmpty()) addItem(new Item(Type.THINKING, text));
            } else if ("tool_use".equals(type)) {
                JSONObject input = block.optJSONObject("input");
                if (todoTool(block.optString("name"), block.optString("id"), input)) continue;
                Item item = new Item(Type.TOOL, describeTool(input));
                item.tool = toolLabel(block.optString("name"));
                item.toolUseId = block.optString("id");
                item.toolInput = input != null ? limitInput(input) : null;
                addItem(item);
            }
        }
    }

    /**
     * A "user" message: the echo of the user's own message (its uuid, for "Undo changes"), or what
     * the tools returned.
     */
    private void handleUser(JSONObject outer) {
        JSONObject message = outer.optJSONObject("message");
        Object content = message == null ? null : message.opt("content");
        boolean toolResult = false;
        if (content instanceof JSONArray)
            for (int i = 0; i < ((JSONArray) content).length(); i++) {
                JSONObject block = ((JSONArray) content).optJSONObject(i);
                if (block != null && "tool_result".equals(block.optString("type"))) toolResult = true;
            }
        if (!toolResult) {
            // Only the echo (--replay-user-messages) of the last message sent, once: other user
            // messages Claude Code adds (hooks, commands) must not take its place.
            String uuid = outer.optString("uuid");
            if (uuid.isEmpty() || outer.optBoolean("isSynthetic") || !outer.optBoolean("isReplay", true)) return;
            for (int i = mItems.size() - 1; i >= 0; i--) {
                Item item = mItems.get(i);
                if (item.type != Type.USER) continue;
                if (mEchoed.add(item)) item.uuid = uuid;
                break;
            }
            return;
        }
        // TaskCreate: the new task's id.
        JSONObject result = outer.optJSONObject("tool_use_result");
        JSONObject task = result == null ? null : result.optJSONObject("task");
        if (task != null) {
            for (int i = 0; i < ((JSONArray) content).length(); i++) {
                JSONObject block = ((JSONArray) content).optJSONObject(i);
                Todo todo = block == null ? null : mTodoCalls.remove(block.optString("tool_use_id"));
                if (todo != null) todo.id = task.optString("id", todo.id);
            }
        }
        handleToolResults(message);
    }

    /** What the tools returned (the "user" messages Claude Code sends back): kept for the detail view. */
    private void handleToolResults(@Nullable JSONObject message) {
        JSONArray content = message == null ? null : message.optJSONArray("content");
        if (content == null) return;
        for (int i = 0; i < content.length(); i++) {
            JSONObject block = content.optJSONObject(i);
            if (block == null || !"tool_result".equals(block.optString("type"))) continue;
            String id = block.optString("tool_use_id");
            for (int j = mItems.size() - 1; j >= 0; j--) {
                Item item = mItems.get(j);
                if (item.type != Type.TOOL || !id.equals(item.toolUseId)) continue;
                String output = forUser(resultText(block.opt("content")));
                if (item.agentLog != null && item.agentLog.length() > 0) output = item.agentLog + "\n" + output;
                item.output = limit(output);
                item.toolError = block.optBoolean("is_error");
                item.progress = null;
                notifyChanged(item);
                break;
            }
        }
    }

    /** What Claude is told about a tool the user refused or stopped, in the user's words. */
    private String forUser(String output) {
        switch (output) {
            case SAY_DENIED: return getString(com.termux.R.string.claudedroid_chat_denied);
            case SAY_SKIPPED: return getString(com.termux.R.string.claudedroid_chat_question_skipped);
            case SAY_KEEP_PLANNING: return getString(com.termux.R.string.claudedroid_chat_plan_rejected);
            default: return isStopped(output) ? "" : output;
        }
    }

    /** Whether a tool's result only says (to Claude) that the user stopped it. */
    static boolean isStopped(String output) {
        return output.startsWith("The user doesn't want to proceed with this tool use");
    }

    /** A tool result is a text or a list of blocks (text, image...). */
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

    /** A tool's input to keep: its long texts are cut one by one, so it can still be read as JSON. */
    static String limitInput(JSONObject input) {
        if (input.toString().length() <= MAX_SAVED_DETAIL) return input.toString();
        try {
            JSONObject copy = new JSONObject(input.toString());
            for (java.util.Iterator<String> keys = input.keys(); keys.hasNext(); ) {
                String key = keys.next();
                if (input.opt(key) instanceof String) copy.put(key, limit(input.optString(key)));
            }
            return copy.toString().length() > 4 * MAX_SAVED_DETAIL ? limit(input.toString()) : copy.toString();
        } catch (JSONException e) {
            return limit(input.toString());
        }
    }

    private static String limit(String text) {
        return text.length() > MAX_SAVED_DETAIL ? text.substring(0, MAX_SAVED_DETAIL) + "\n…" : text;
    }

    /** The answer to "initialize" has the models of this account: kept for the model button. */
    private void handleControlResponse(@Nullable JSONObject response) {
        if (response == null) return;
        Reply reply = mReplies.remove(response.optString("request_id"));
        if (reply != null) {
            boolean ok = "success".equals(response.optString("subtype"));
            JSONObject body = response.optJSONObject("response");
            reply.on(ok ? (body != null ? body : new JSONObject()) : null, ok ? null : response.optString("error", "error"));
            return;
        }
        if (!response.optString("request_id").equals(mInitRequestId)) return;
        JSONObject result = response.optJSONObject("response");
        JSONArray commands = result == null ? null : result.optJSONArray("commands");
        if (commands != null && commands.length() > 0) ClaudedroidTheme.writeFile(getCommandsFile(), commands.toString());
        JSONArray models = result == null ? null : result.optJSONArray("models");
        if (models == null || models.length() == 0) return;
        ClaudedroidTheme.writeFile(getModelsFile(), models.toString());
        mModelList = models;
        if (mListener != null) mListener.onModelsChanged();
    }

    private void handleControlRequest(JSONObject message) throws JSONException {
        JSONObject request = message.getJSONObject("request");
        String requestId = message.optString("request_id");
        if ("can_use_tool".equals(request.optString("subtype"))) {
            String toolName = request.optString("tool_name");
            JSONObject input = request.optJSONObject("input");
            String detail = describeTool(input);
            boolean partial = !detail.equals(describeWhole(input));
            // Root and Shizuku commands are shown whole, exactly as they will run.
            if (ClaudedroidPower.isTool(toolName) && input != null) detail = input.optString("command");
            String plan = input != null ? input.optString("plan") : "";
            if (PLAN_TOOL.equals(toolName) && !plan.trim().isEmpty()) {
                // The plan is the answer the user has to read: shown in full, as Markdown.
                addItem(new Item(Type.ASSISTANT, plan));
                detail = "";
            } else if (ASK_TOOL.equals(toolName)) {
                detail = firstQuestion(input);
            }
            Item item = new Item(Type.PERMISSION, detail);
            item.tool = toolName.startsWith(PHONE_TOOL) || ClaudedroidPower.isTool(toolName) ? toolLabel(toolName) : request.optString("display_name", toolName);
            item.toolName = toolName;
            item.requestId = requestId;
            item.input = input;
            item.partial = partial;
            JSONArray suggestions = request.optJSONArray("permission_suggestions");
            if (suggestions != null && suggestions.length() > 0 && !request.optBoolean("suppress_always_allow_rule")
                && !ClaudedroidPower.isTool(toolName) && !PLAN_TOOL.equals(toolName) && !ASK_TOOL.equals(toolName))
                item.suggestions = suggestions;
            addItem(item);
            notifyPermissions(false);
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
        boolean fine = !mInterrupted && !message.optBoolean("is_error") && "success".equals(message.optString("subtype"));
        String error = null;
        if (!fine && !mInterrupted) {
            error = message.optString("result");
            JSONArray errors = message.optJSONArray("errors");
            if (error.isEmpty() && errors != null) error = errors.optString(0);
            if (error.isEmpty()) error = mApiError != null ? mApiError : message.optString("subtype");
        } else if (fine && mApiError != null && mApiError.equals(message.optString("result"))) {
            error = mApiError; // not marked as an error, but it is all there is
        }
        if (error != null) fine = false;
        if (mSessionId != null && ("resume_target_not_found".equals(message.optString("startup_failure_reason"))
            || error != null && error.contains(NO_SESSION))) {
            startOver();
            return;
        }
        endTurn(!fine);
        if (mInterrupted) {
            addItem(new Item(Type.ERROR, getString(com.termux.R.string.claudedroid_chat_stopped)));
        } else if (error != null) {
            if (isLoginError(error)) error += "\n\n" + getString(com.termux.R.string.claudedroid_chat_login_hint);
            addItem(new Item(Type.ERROR, error));
        }
        mApiError = null;
        addUsage(message);
        setBusy(false);
        save();
        requestContext();
        if (mRestartPending && !hasTasks()) stopProcess(); // otherwise, at the next message
        if (mListener == null && !mInterrupted) notifyTurnReply();
        // After a stop or an error the messages wait: the user decides.
        if (fine && !mQueue.isEmpty()) sendQueued(mQueue.get(0));
    }

    /** Whether an error is about the account ("author" or "blog in" are not). */
    static boolean isLoginError(String text) {
        return java.util.regex.Pattern.compile("\\b(log ?in|api key|o?auth|authenticat\\w*|authoriz\\w*|unauthorized)\\b",
            java.util.regex.Pattern.CASE_INSENSITIVE).matcher(text).find();
    }

    /** Tokens and cost of the turn, from the result message, as a small line under the reply. */
    private void addUsage(JSONObject message) {
        JSONObject usage = message.optJSONObject("usage");
        double cost = message.optDouble("total_cost_usd", 0);
        if (usage == null && cost <= 0) return;
        long input = 0, output = 0;
        if (usage != null) {
            input = usage.optLong("input_tokens") + usage.optLong("cache_creation_input_tokens") + usage.optLong("cache_read_input_tokens");
            output = usage.optLong("output_tokens");
        }
        if (cost > 0) mChatCost = mCostBase + cost; // a running total of this Claude Code
        mChatTokens += input + output; // "usage" is the turn's
        // Only counted (saved with the chat): the line under each answer was removed in v1.4.
    }

    /** 1234 → "1.2k". */
    static String formatTokens(long tokens) {
        if (tokens < 1000) return String.valueOf(tokens);
        if (tokens < 1_000_000) return String.format(java.util.Locale.US, "%.1fk", tokens / 1000.0);
        return String.format(java.util.Locale.US, "%.1fM", tokens / 1_000_000.0);
    }

    static String formatCost(double cost) {
        return String.format(java.util.Locale.US, cost < 0.01 ? "$%.4f" : "$%.2f", cost);
    }

    /**
     * Notifies the reply of the turn that just ended: its last text or error. A turn can end with
     * a tool line, so the last item is not always the reply.
     */
    private void notifyTurnReply() {
        Item reply = null;
        for (int i = mItems.size() - 1; i >= Math.min(mTurnStart, mItems.size()); i--) {
            Item item = mItems.get(i);
            if (item.type == Type.ERROR || item.type == Type.ASSISTANT && item.text.toString().trim().length() > 0) {
                reply = item;
                break;
            }
        }
        String text = reply != null ? reply.text.toString().trim()
            : ClaudedroidLocale.getString(mContext, com.termux.R.string.claudedroid_notification_reply_done);
        if (text.length() > 600) text = text.substring(0, 600) + "…";
        ClaudedroidNotifications.notifyReply(mContext, reply != null && reply.type == Type.ERROR, text);
    }

    /** The first question of an AskUserQuestion input, for the notification. */
    private static String firstQuestion(@Nullable JSONObject input) {
        JSONArray questions = input == null ? null : input.optJSONArray("questions");
        JSONObject first = questions == null ? null : questions.optJSONObject(0);
        return first == null ? "" : first.optString("question");
    }

    private static final String PHONE_TOOL = "mcp__" + ClaudedroidPhone.SERVER + "__";

    /** "mcp__phone__tap" → "Phone · tap", in the app's language; other tools keep their name. */
    private String toolLabel(String name) {
        if (ClaudedroidPower.isTool(name)) return ClaudedroidPower.label(name);
        if (!name.startsWith(PHONE_TOOL)) {
            // A server of the panel: "mcp__github__create_issue" → "github · create_issue".
            if (name.startsWith("mcp__")) {
                int split = name.indexOf("__", 5);
                if (split > 5) return name.substring(5, split) + " · " + name.substring(split + 2);
            }
            return name;
        }
        int action;
        switch (name.substring(PHONE_TOOL.length())) {
            case "screenshot": action = com.termux.R.string.claudedroid_phone_tool_screenshot; break;
            case "read_screen": action = com.termux.R.string.claudedroid_phone_tool_read; break;
            case "tap": action = com.termux.R.string.claudedroid_phone_tool_tap; break;
            case "long_press": action = com.termux.R.string.claudedroid_phone_tool_long_press; break;
            case "swipe": action = com.termux.R.string.claudedroid_phone_tool_swipe; break;
            case "type": action = com.termux.R.string.claudedroid_phone_tool_type; break;
            case "press": action = com.termux.R.string.claudedroid_phone_tool_press; break;
            case "open_app": action = com.termux.R.string.claudedroid_phone_tool_open; break;
            case "list_apps": action = com.termux.R.string.claudedroid_phone_tool_apps; break;
            default: return name;
        }
        return ClaudedroidLocale.getString(mContext, com.termux.R.string.claudedroid_phone_tool,
            ClaudedroidLocale.getString(mContext, action));
    }

    /** Short description of a tool call: the file, command, pattern or address it works on. */
    static String describeTool(@Nullable JSONObject input) {
        String value = describeWhole(input);
        return value.length() > 400 ? value.substring(0, 400) + "…" : value;
    }

    /** The same without cutting it: what is approved has to be readable in full. */
    static String describeWhole(@Nullable JSONObject input) {
        if (input == null) return "";
        // The phone's tools: where it taps, or what it types or opens.
        if (input.has("x") && input.has("y")) return "(" + input.optInt("x") + ", " + input.optInt("y") + ")";
        if (input.has("x1")) return "(" + input.optInt("x1") + ", " + input.optInt("y1") + ") → (" + input.optInt("x2") + ", " + input.optInt("y2") + ")";
        for (String key : new String[]{"command", "file_path", "notebook_path", "pattern", "url", "query", "description", "prompt", "text", "name", "key"}) {
            String value = input.optString(key, "");
            if (!value.isEmpty()) return shortenPath(value);
        }
        return "";
    }

    /** The home folder as "~", as the terminal shows it. */
    static String shortenPath(String value) {
        // Claude Code runs in proot and sees /data/data/com.termux/files/home; the app the real path.
        String home = TermuxConstants.TERMUX_HOME_DIR_PATH;
        return value.replace(home, "~").replace(ClaudedroidProot.toVirtualPath(home), "~");
    }

    /** Permission requests left unanswered no longer matter (the turn ended, or Claude Code closed). */
    private void denyPending() {
        for (Item item : mItems)
            if (item.type == Type.PERMISSION && item.permission == PENDING) {
                item.permission = DENIED;
                writeAnswer(item, false, null, null); // in case it still waits
                notifyChanged(item);
            }
        ClaudedroidNotifications.cancelPermission(mContext);
    }

    /** Claude Code no longer waits for this answer (the turn was stopped). */
    private void cancelPermission(String requestId) {
        Item item = findPermission(requestId);
        if (item == null) return;
        item.permission = DENIED;
        notifyChanged(item);
        notifyPermissions(true);
    }

    /**
     * Away from the chat: the newest request that waits for the user, in the only notification for
     * them. Each answer brings the next one.
     */
    private void notifyPermissions(boolean silent) {
        if (mListener != null) return;
        for (int i = mItems.size() - 1; i >= 0; i--) {
            Item item = mItems.get(i);
            if (item.type != Type.PERMISSION || item.permission != PENDING) continue;
            String title = getString(item.isQuestion() ? com.termux.R.string.claudedroid_chat_question
                : item.isPlan() ? com.termux.R.string.claudedroid_chat_plan_title : com.termux.R.string.claudedroid_chat_permission, item.tool);
            // A question is answered in the app (it has options), and so is what does not show whole.
            ClaudedroidNotifications.notifyPermission(mContext, item.requestId, title,
                item.isPlan() && item.input != null ? item.input.optString("plan") : item.text.toString(),
                !item.isQuestion() && !item.isPower() && !item.partial, silent);
            return;
        }
        ClaudedroidNotifications.cancelPermission(mContext);
    }

    // ---------------------------------------------------------------- items

    private void addItem(Item item) {
        mItems.add(item);
        item.changed = ++mVersion;
        if (mListener != null) mListener.onItemAdded(item);
        ClaudedroidWidget.changed(mContext);
        saveSoon();
    }

    private void notifyChanged(Item item) {
        item.changed = ++mVersion;
        if (mListener != null) mListener.onItemChanged(item);
        ClaudedroidWidget.changed(mContext);
        saveSoon();
    }

    private void setBusy(boolean busy) {
        if (mBusy == busy) return;
        mBusy = busy;
        mVersion++;
        workChanged();
        if (mListener != null) mListener.onBusyChanged(busy);
        ClaudedroidWidget.changed(mContext);
        if (!busy) ClaudedroidDrive.saveSignIns(mContext); // Claude Code may have renewed its own meanwhile
    }

    // ---------------------------------------------------------------- web link

    /** Items the web page shows, and how much of a message or a tool line it gets. */
    private static final int WEB_ITEMS = 200;
    private static final int WEB_TEXT = 200000;
    private static final int WEB_TOOL_TEXT = 2000;

    long getVersion() { return mVersion; }

    /** The pending permission card with this request id, or null. */
    @Nullable Item findPermission(String requestId) {
        for (Item item : mItems)
            if (item.type == Type.PERMISSION && item.permission == PENDING && requestId.equals(item.requestId)) return item;
        return null;
    }

    /**
     * The chat for the web page (main thread): the ids of the items it shows, in order, and the
     * items that changed after the version it already has (all of them for -1).
     */
    JSONObject webState(long known) throws JSONException {
        JSONArray ids = new JSONArray();
        JSONObject changed = new JSONObject();
        int first = Math.max(0, mItems.size() - WEB_ITEMS);
        for (Item item : mItems.subList(first, mItems.size())) {
            if (item.type == Type.THINKING) continue; // not on the web page
            ids.put(item.id);
            if (item.changed > known) changed.put(String.valueOf(item.id), webItem(item));
        }
        JSONArray queued = new JSONArray();
        for (Queued message : mQueue) queued.put(message.label());
        return new JSONObject()
            .put("version", mVersion)
            .put("busy", mBusy)
            .put("activity", mActivity == null ? "" : mActivity)
            .put("typing", mBusy && !isWriting() && !isWaitingForUser())
            .put("queue", queued)
            .put("tasks", mTasks.size())
            .put("title", getTitle())
            .put("project", new JSONObject().put("id", mProject.id).put("name", mProject.name).put("general", mProject.isGeneral()))
            .put("mode", MODES[mMode])
            .put("model", getModel())
            .put("modelName", getModelName())
            .put("effort", getEffort())
            .put("ids", ids)
            .put("items", changed);
    }

    private static String cut(String text, int max) {
        return text.length() > max ? text.substring(0, max) + "\n…" : text;
    }

    private JSONObject webItem(Item item) throws JSONException {
        JSONObject entry = new JSONObject()
            .put("type", item.type.name())
            .put("text", cut(item.text.toString(), item.type == Type.TOOL ? WEB_TOOL_TEXT : WEB_TEXT))
            .put("tool", item.tool == null ? "" : item.tool);
        if (item.type == Type.TOOL) {
            if (item.toolError) entry.put("error", true);
            if (item.toolInput != null || item.output != null) entry.put("detail", true);
            if (item.output == null) entry.put("running", true);
        }
        if (item.type == Type.USER && (!item.images.isEmpty() || !item.files.isEmpty())) {
            JSONArray names = new JSONArray();
            for (String path : item.images) names.put(new File(path).getName());
            for (String path : item.files) names.put(new File(path).getName());
            entry.put("attachments", names);
        }
        if (item.type == Type.PERMISSION) {
            entry.put("id", item.requestId).put("state", item.permission).put("toolName", item.toolName);
            // What does not show whole in the card: to read it before allowing it.
            if (item.permission == PENDING && item.hasMore()) entry.put("full", cut(readable(item.input), WEB_TEXT));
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

    /** A tool's input as text: "command: …", one after the other. */
    static String readable(JSONObject input) {
        StringBuilder text = new StringBuilder();
        for (java.util.Iterator<String> keys = input.keys(); keys.hasNext(); ) {
            String key = keys.next();
            text.append(key).append(": ").append(shortenPath(String.valueOf(input.opt(key)))).append('\n');
        }
        return text.toString().trim();
    }

    /** What a tool line did, for the web page's detail view, or null. */
    @Nullable JSONObject webToolDetail(long id) throws JSONException {
        for (Item item : mItems)
            if (item.id == id && item.type == Type.TOOL)
                return new JSONObject()
                    .put("tool", item.tool == null ? "" : item.tool)
                    .put("input", item.toolInput == null ? "" : item.toolInput)
                    .put("output", item.output == null ? "" : item.output)
                    .put("error", item.toolError);
        return null;
    }

    /** The models, effort levels and modes the web page can choose from. */
    JSONObject webOptions() throws JSONException {
        JSONArray models = new JSONArray();
        for (Model model : getModels())
            models.put(new JSONObject().put("value", model.value).put("name", model.name)
                .put("description", model.description).put("more", model.more));
        return new JSONObject()
            .put("models", models)
            .put("efforts", new JSONArray(getEffortLevels()))
            .put("modes", new JSONArray(java.util.Arrays.asList(MODES)));
    }

    /**
     * Every project (General first) with its chats, for the web page: the open one ("open") and
     * the earlier ones (their file names). Only those containing query, when there is one.
     */
    JSONObject webChats(String query) throws JSONException {
        String find = ClaudedroidText.fold(ClaudedroidText.searchable(query));
        JSONArray projects = new JSONArray();
        for (ClaudedroidProjects.Project project : ClaudedroidProjects.list(mContext)) {
            boolean current = project.id.equals(mProject.id);
            JSONArray chats = new JSONArray();
            for (Saved chat : getChats(project.id, false)) {
                if (!find.isEmpty() && !chat.contains(find)) continue;
                boolean open = chat.file.equals(ClaudedroidProjects.getChatFile(project.id));
                chats.put(new JSONObject().put("key", open ? "open" : chat.file.getName()).put("title", chat.title)
                    .put("date", chat.date).put("open", open));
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

    /** The open chat's title and messages as written, for the search (side menu). */
    private String openChatOriginal() {
        StringBuilder text = new StringBuilder(getTitle()).append('\n');
        for (Item item : mItems)
            if (item.type == Type.USER || item.type == Type.ASSISTANT) text.append(item.text).append('\n');
        return text.toString();
    }

    /** A saved chat file as a history entry, or null when it is empty or unreadable. */
    @Nullable
    private static Saved savedChat(String projectId, File file) {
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
            text.toString(), items == null || items.length() == 0);
        sRead.put(file.getPath(), new Read(modified, length, saved));
        return saved;
    }

    /** Reads every chat in the background: the menu then opens at once. */
    static void warmUp(Context context) {
        final Context app = context.getApplicationContext();
        new Thread(() -> {
            for (ClaudedroidProjects.Project project : ClaudedroidProjects.list(app)) {
                getHistory(project.id);
                openChatOf(project.id);
            }
        }, "claudedroid-chats").start();
    }

    @Nullable
    private ClaudedroidProjects.Project findProject(String projectId) {
        for (ClaudedroidProjects.Project project : ClaudedroidProjects.list(mContext))
            if (project.id.equals(projectId)) return project;
        return null;
    }

    /**
     * Opens a chat of any project: its open one ("open") or an earlier one (its file name).
     * Returns null when done, or why not: "busy" while Claude answers, "missing" otherwise.
     */
    @Nullable String openChat(String projectId, String key) {
        if (mBusy) return "busy";
        ClaudedroidProjects.Project project = findProject(projectId);
        if (project == null) return "missing";
        Saved saved = null;
        if (!"open".equals(key)) {
            // Only a file of that project's history: the name comes from the browser.
            if (!key.matches("[0-9]{1,19}\\.json")) return "missing";
            for (Saved entry : getHistory(project.id)) if (entry.file.getName().equals(key)) saved = entry;
            if (saved == null) return "missing";
        }
        if (!switchProject(project)) return "busy";
        if (saved != null && !openSaved(saved)) return "missing";
        return null;
    }

    /** Opens one of the chats of {@link #getChats}. Null when done, or why not (as above). */
    @Nullable String openChat(Saved chat) {
        if (mBusy) return "busy";
        ClaudedroidProjects.Project project = findProject(chat.projectId);
        if (project == null) return "missing";
        if (!switchProject(project)) return "busy";
        return isOpen(chat) || openSaved(chat) ? null : "missing";
    }

    /** Whether it is the chat on screen. */
    boolean isOpen(Saved chat) {
        return chat.file.equals(getChatFile());
    }

    /** A new chat in a project (the open one goes to its history). Null when done, or why not. */
    @Nullable String newChat(String projectId) {
        if (mBusy) return "busy";
        ClaudedroidProjects.Project project = findProject(projectId);
        if (project == null) return "missing";
        if (!switchProject(project)) return "busy";
        clear();
        return null;
    }

    /** The open chat of another project, for the side menu: null when it is empty. */
    @Nullable static Saved openChatOf(String projectId) {
        return savedChat(projectId, ClaudedroidProjects.getChatFile(projectId));
    }

    // ---------------------------------------------------------------- saved chat

    private File getChatFile() {
        return ClaudedroidProjects.getChatFile(mProject.id);
    }

    private final Runnable mSaveSoon = this::save;
    private boolean mSaveScheduled;

    private void save() {
        mHandler.removeCallbacks(mSaveSoon);
        mSaveScheduled = false;
        writeChat(getChatFile());
    }

    /** While Claude answers, every few seconds: what it did is not lost if Android closes the app. */
    private void saveSoon() {
        if (mSaveScheduled || !mBusy) return; // the end of the answer saves it too
        mSaveScheduled = true;
        mHandler.postDelayed(mSaveSoon, SAVE_EVERY_MS);
    }

    /** The visible chat as JSON (permission cards are left out: they end with the answer). */
    private void writeChat(File file) {
        final JSONObject chat;
        try {
            chat = toJson();
        } catch (JSONException e) {
            Logger.logStackTraceWithMessage(LOG_TAG, "Could not save the chat", e);
            return;
        }
        if (!file.equals(getChatFile())) chat.remove("archived"); // its folder says it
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

    /** The visible chat, as it is saved. */
    private JSONObject toJson() throws JSONException {
        JSONArray items = new JSONArray();
        int first = Math.max(0, mItems.size() - MAX_SAVED_ITEMS);
        int tools = 0;
        for (Item item : mItems) if (item.type == Type.TOOL) tools++;
        for (int i = 0; i < mItems.size(); i++) {
            Item item = mItems.get(i);
            boolean detail = item.type != Type.TOOL || tools-- <= MAX_SAVED_TOOLS;
            if (i < first || item.type == Type.PERMISSION) continue;
            JSONObject saved = new JSONObject()
                .put("type", item.type.name())
                .put("text", item.text.toString())
                .put("tool", item.tool == null ? "" : item.tool);
            if (!item.images.isEmpty()) saved.put("images", new JSONArray(item.images));
            if (!item.files.isEmpty()) saved.put("files", new JSONArray(item.files));
            if (item.toolInput != null && detail) saved.put("input", item.toolInput);
            if (item.output != null && detail) saved.put("output", item.output);
            if (item.toolError) saved.put("error", true);
            if (item.uuid != null) saved.put("uuid", item.uuid);
            items.put(saved);
        }
        JSONObject chat = new JSONObject();
        if (mOrder > 0) chat.put("order", mOrder);
        if (mArchived) chat.put("archived", true);
        return chat
            .put("session_id", mSessionId == null ? "" : mSessionId)
            .put("mode", mMode)
            .put("title", mTitle != null ? mTitle : title())
            .put("renamed", mTitle != null)
            .put("cost", mChatCost)
            .put("tokens", mChatTokens)
            .put("date", mDate > 0 ? mDate : System.currentTimeMillis())
            .put("todos", todosJson())
            .put("queue", queueJson())
            .put("items", items);
    }

    private JSONArray queueJson() throws JSONException {
        JSONArray queue = new JSONArray();
        for (Queued queued : mQueue)
            queue.put(new JSONObject().put("text", queued.text)
                .put("images", new JSONArray(queued.images)).put("files", new JSONArray(queued.files)));
        return queue;
    }

    private static List<String> strings(@Nullable JSONArray array) {
        List<String> list = new ArrayList<>();
        for (int i = 0; array != null && i < array.length(); i++) list.add(array.optString(i));
        return list;
    }

    private JSONArray todosJson() throws JSONException {
        JSONArray todos = new JSONArray();
        for (Todo todo : mTodos)
            todos.put(new JSONObject().put("id", todo.id).put("text", todo.text)
                .put("active", todo.active == null ? "" : todo.active).put("status", todo.status));
        return todos;
    }

    // ---------------------------------------------------------------- export

    /** The open chat as Markdown, to share it. */
    String exportCurrent() {
        try {
            return markdown(toJson());
        } catch (JSONException e) {
            return "";
        }
    }

    /** A chat as Markdown ("" if it cannot be read). */
    String export(Saved saved) {
        if (isOpen(saved)) return exportCurrent();
        flush();
        try {
            return markdown(new JSONObject(ClaudedroidTheme.readFile(saved.file)));
        } catch (Exception e) {
            return "";
        }
    }

    /** "# Title", then each message under "**You:**" / "**Claude:**"; tools as one line each. */
    private String markdown(JSONObject chat) {
        StringBuilder out = new StringBuilder();
        String title = chat.optString("title");
        out.append("# ").append(title.isEmpty() ? "Claudedroid" : title).append("\n\n");
        out.append("_").append(ClaudedroidLocale.getString(mContext, com.termux.R.string.claudedroid_export_from,
            java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.MEDIUM, java.text.DateFormat.SHORT)
                .format(new java.util.Date(chat.optLong("date", System.currentTimeMillis()))))).append("_\n\n");
        String you = ClaudedroidLocale.getString(mContext, com.termux.R.string.claudedroid_export_you);
        JSONArray items = chat.optJSONArray("items");
        for (int i = 0; items != null && i < items.length(); i++) {
            JSONObject item = items.optJSONObject(i);
            if (item == null) continue;
            String text = item.optString("text").trim();
            switch (item.optString("type")) {
                case "USER": {
                    out.append("**").append(you).append(":** ").append(text);
                    JSONArray files = item.optJSONArray("files");
                    for (int j = 0; files != null && j < files.length(); j++)
                        out.append("\n📎 ").append(new File(files.optString(j)).getName());
                    JSONArray images = item.optJSONArray("images");
                    if (images != null && images.length() > 0)
                        out.append("\n🖼 ").append(images.length()).append(' ')
                            .append(ClaudedroidLocale.getString(mContext, com.termux.R.string.claudedroid_export_pictures));
                    out.append("\n\n");
                    break;
                }
                case "ASSISTANT":
                    if (!text.isEmpty()) out.append("**Claude:**\n\n").append(text).append("\n\n");
                    break;
                case "TOOL":
                    out.append("> 🔧 ").append(item.optString("tool")).append(text.isEmpty() ? "" : " · `" + text.replace("`", "'") + "`").append("\n\n");
                    break;
                case "ERROR":
                    if (!text.isEmpty()) out.append("> ⚠️ ").append(text.replace("\n", " ")).append("\n\n");
                    break;
            }
        }
        return out.toString().trim() + "\n";
    }

    private void load() {
        load(getChatFile());
    }

    private void load(File file) {
        flush();
        if (file.isFile()) loadJson(ClaudedroidTheme.readFile(file));
    }

    private void loadJson(String json) {
        try {
            JSONObject chat = new JSONObject(json);
            String sessionId = chat.optString("session_id");
            mSessionId = sessionId.isEmpty() ? null : sessionId;
            mMode = Math.max(0, Math.min(MODES.length - 1, chat.optInt("mode")));
            mChatCost = chat.optDouble("cost", 0);
            mChatTokens = chat.optLong("tokens");
            mDate = chat.optLong("date");
            mOrder = chat.optLong("order");
            mArchived = chat.optBoolean("archived");
            mTitle = chat.optBoolean("renamed") ? chat.optString("title") : null;
            mFirstTitle = chat.optString("title");
            JSONArray items = chat.optJSONArray("items");
            if (items == null) return;
            for (int i = 0; i < items.length(); i++) {
                JSONObject saved = items.optJSONObject(i);
                Type type = saved == null ? null : typeOf(saved.optString("type"));
                if (type == null) continue; // damaged, or from a newer version: the rest is still good
                Item item = new Item(type, saved.optString("text"));
                String tool = saved.optString("tool");
                item.tool = tool.isEmpty() ? null : tool;
                JSONArray images = saved.optJSONArray("images");
                for (int j = 0; images != null && j < images.length(); j++) item.images.add(ClaudedroidImages.find(images.optString(j)));
                JSONArray files = saved.optJSONArray("files");
                for (int j = 0; files != null && j < files.length(); j++) item.files.add(ClaudedroidImages.find(files.optString(j)));
                item.toolInput = saved.has("input") ? saved.optString("input") : null;
                // Without a result, it was cut or only its line was kept: either way it is not working now.
                item.output = saved.has("output") || type == Type.TOOL ? saved.optString("output") : null;
                item.toolError = saved.optBoolean("error");
                item.uuid = saved.has("uuid") ? saved.optString("uuid") : null;
                mItems.add(item);
            }
            JSONArray queue = chat.optJSONArray("queue");
            for (int i = 0; queue != null && i < queue.length(); i++) {
                JSONObject saved = queue.optJSONObject(i);
                if (saved != null) mQueue.add(new Queued(saved.optString("text"),
                    strings(saved.optJSONArray("images")), strings(saved.optJSONArray("files"))));
            }
            JSONArray todos = chat.optJSONArray("todos");
            for (int i = 0; todos != null && i < todos.length(); i++) {
                JSONObject saved = todos.optJSONObject(i);
                if (saved == null) continue;
                Todo todo = new Todo();
                todo.id = saved.optString("id");
                todo.text = saved.optString("text");
                todo.active = saved.optString("active");
                todo.status = saved.optString("status", "pending");
                mTodos.add(todo);
            }
        } catch (Exception e) {
            Logger.logStackTraceWithMessage(LOG_TAG, "Could not load the saved chat", e);
        }
    }

    @Nullable
    private static Type typeOf(String name) {
        for (Type type : Type.values()) if (type.name().equals(name)) return type;
        return null;
    }

    /** Tokens of the open chat (in and out), for the usage line. */
    long getChatTokens() {
        return mChatTokens;
    }

    /** Cost of the open chat in US dollars, as Claude Code reports it. */
    double getChatCost() {
        return mChatCost;
    }

    /** The open chat's title: the user's name for it, or the start of the first message. */
    String getTitle() {
        return mTitle != null ? mTitle : title();
    }

    private String title() {
        if (mFirstTitle != null && !mFirstTitle.isEmpty()) return mFirstTitle;
        for (Item item : mItems)
            if (item.type == Type.USER) {
                String text = item.text.toString().trim().replaceAll("\\s+", " ");
                if (text.isEmpty() && !item.images.isEmpty())
                    text = ClaudedroidLocale.getString(mContext, com.termux.R.string.claudedroid_chat_picture_title);
                if (text.isEmpty() && !item.files.isEmpty()) text = new File(item.files.get(0)).getName();
                return mFirstTitle = text.length() > 80 ? text.substring(0, 80) + "…" : text;
            }
        return "";
    }

    // ---------------------------------------------------------------- history

    /** A chat as the lists show it: a project's open one, an earlier one or an archived one. */
    static final class Saved {
        final String projectId;
        final File file;
        final String title;
        final long date;
        /** Its place among the others: the date, unless the user moved it. */
        final long order;
        final boolean archived;
        /** Everything written in it, for the search and the excerpt of its results. */
        final String original;
        /** Without any message. */
        final boolean empty;
        /** The text as it is searched, from the first search on. */
        private String mFolded;

        Saved(String projectId, File file, String title, long date, long order, boolean archived, String original, boolean empty) {
            this.projectId = projectId;
            this.file = file;
            this.title = title;
            this.date = date;
            this.order = order;
            this.archived = archived;
            this.original = original;
            this.empty = empty;
        }

        /** Whether it has these words. @param find through {@link ClaudedroidText#fold} */
        boolean contains(String find) {
            if (mFolded == null) mFolded = ClaudedroidText.fold(ClaudedroidText.searchable(original));
            return mFolded.contains(find);
        }
    }

    private File getHistoryDirectory() {
        return ClaudedroidProjects.getHistoryDirectory(mProject.id);
    }

    /** Keeps the open chat with the others (when it has something). @param leaving a saved one about to be opened, or null. */
    private void keep(@Nullable File leaving) {
        if (mItems.isEmpty()) return;
        File kept = new File(mArchived ? ClaudedroidProjects.getArchiveDirectory(mProject.id) : getHistoryDirectory(),
            System.currentTimeMillis() + ".json");
        writeChat(kept);
        // The list has the newest ones; the rest are archived. Never the one just left: it may be an old chat the user was reading.
        List<Saved> saved = getHistory();
        for (int i = saved.size() - 1; i >= 0; i--) if (saved.get(i).file.equals(leaving)) saved.remove(i);
        for (int i = saved.size() - 1, extra = saved.size() - MAX_HISTORY; i >= 0 && extra > 0; i--) {
            if (saved.get(i).file.equals(kept)) continue;
            moveTo(saved.get(i).file, ClaudedroidProjects.getArchiveDirectory(mProject.id));
            extra--;
        }
    }

    /** Moves a chat's file to another folder of chats, where its name is a moment not taken yet. Null when it could not. */
    @Nullable
    private static File moveTo(File file, File folder) {
        //noinspection ResultOfMethodCallIgnored
        folder.mkdirs();
        String name = file.getName();
        File target = new File(folder, name.matches("[0-9]{1,19}\\.json") ? name : System.currentTimeMillis() + ".json");
        for (long time = System.currentTimeMillis(); target.exists(); time++) target = new File(folder, time + ".json");
        sRead.remove(file.getPath());
        return file.renameTo(target) ? target : null;
    }

    /** Earlier chats of the current project, newest first. */
    List<Saved> getHistory() {
        return getHistory(mProject.id);
    }

    /** Earlier chats of a project, newest first (or where the user moved them). */
    static List<Saved> getHistory(String projectId) {
        return readAll(projectId, ClaudedroidProjects.getHistoryDirectory(projectId));
    }

    private static final java.util.Comparator<Saved> BY_ORDER = (a, b) -> Long.compare(b.order, a.order);

    private static List<Saved> readAll(String projectId, File folder) {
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

    /** The chats of a project as the lists show them, its open one in its place. @param archived those, or the others. */
    List<Saved> getChats(String projectId, boolean archived) {
        List<Saved> chats = archived ? readAll(projectId, ClaudedroidProjects.getArchiveDirectory(projectId)) : getHistory(projectId);
        Saved open = !projectId.equals(mProject.id) ? openChatOf(projectId) : mItems.isEmpty() ? null
            : new Saved(projectId, getChatFile(), getTitle(), mDate, mOrder > 0 ? mOrder : mDate, mArchived, openChatOriginal(), false);
        if (open != null && open.archived == archived) {
            chats.add(open);
            Collections.sort(chats, BY_ORDER);
        }
        return chats;
    }

    /** How many archived chats there are, in all the projects. */
    int countArchived() {
        flush();
        int count = 0;
        for (ClaudedroidProjects.Project project : ClaudedroidProjects.list(mContext)) {
            String[] names = ClaudedroidProjects.getArchiveDirectory(project.id).list((dir, name) -> name.endsWith(".json"));
            if (names != null) count += names.length;
            Saved open = project.id.equals(mProject.id) ? null : openChatOf(project.id);
            if (open != null ? open.archived : project.id.equals(mProject.id) && mArchived && !mItems.isEmpty()) count++;
        }
        return count;
    }

    /**
     * Puts a chat with the archived ones, or back in the list, before the others: it is in sight.
     * The one on screen leaves it when it is archived (a new chat starts). False when it cannot be
     * done: Claude is answering in it, or its file cannot be moved.
     */
    boolean setArchived(Saved chat, boolean archived) {
        File file = chat.file;
        if (isOpen(chat)) {
            if (mBusy) return false;
            mArchived = archived;
            if (archived) clear();
            else save();
        } else if (!archived && file.equals(ClaudedroidProjects.getChatFile(chat.projectId))) { // another project's open one
            if (!edit(chat, json -> json.remove("archived"))) return false;
        } else {
            flush();
            file = moveTo(file, archived ? ClaudedroidProjects.getArchiveDirectory(chat.projectId)
                : ClaudedroidProjects.getHistoryDirectory(chat.projectId));
            if (file == null) return false;
        }
        if (archived) return true;
        List<Saved> chats = getChats(chat.projectId, false);
        for (Saved other : chats)
            if (other.file.equals(file) && other != chats.get(0)) setOrder(other, chats.get(0).order + 1);
        return true;
    }

    /** Moves a chat one place up or down among those of its project. False when there is no such place. */
    boolean move(Saved chat, boolean up) {
        List<Saved> chats = getChats(chat.projectId, chat.archived);
        int at = placeOf(chat, chats), to = up ? at - 1 : at + 1;
        if (at < 0 || to < 0 || to >= chats.size()) return false;
        // The places keep their values (from the dates) and the chats change places. No two are the same.
        long[] orders = new long[chats.size()];
        for (int i = orders.length - 1; i >= 0; i--)
            orders[i] = i == orders.length - 1 ? chats.get(i).order : Math.max(chats.get(i).order, orders[i + 1] + 1);
        Collections.swap(chats, at, to);
        for (int i = 0; i < orders.length; i++) if (chats.get(i).order != orders[i]) setOrder(chats.get(i), orders[i]);
        return true;
    }

    /** Its place among these chats, or -1. */
    static int placeOf(Saved chat, List<Saved> chats) {
        for (int i = 0; i < chats.size(); i++) if (chats.get(i).file.equals(chat.file)) return i;
        return -1;
    }

    private void setOrder(Saved chat, long order) {
        if (isOpen(chat)) {
            mOrder = order;
            save();
        } else {
            edit(chat, json -> json.put("order", order));
        }
    }

    private interface Edit {
        void on(JSONObject chat) throws JSONException;
    }

    /** Changes something in the file of a chat that is not on screen. */
    private static boolean edit(Saved chat, Edit edit) {
        flush();
        sRead.remove(chat.file.getPath());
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

    /**
     * Opens an earlier chat: the current one goes to the history and Claude Code continues the
     * old conversation. Not while Claude is answering (returns false then).
     */
    boolean openSaved(Saved saved) {
        if (mBusy) return false;
        flush();
        String json = ClaudedroidTheme.readFile(saved.file);
        try {
            new JSONObject(json);
        } catch (Exception e) {
            return false; // unreadable: keep the file
        }
        keep(saved.file);
        stopProcess();
        forget();
        loadJson(json);
        mArchived = saved.archived;
        save();
        flush();
        //noinspection ResultOfMethodCallIgnored
        saved.file.delete(); // it is the open chat now, and it is already written as such
        chatReplaced();
        return true;
    }

    /** Settings > Security: every chat of every project, the open one too. Not while Claude answers (false). */
    boolean deleteAllChats() {
        if (!deleteOpen()) return false;
        flush();
        for (ClaudedroidProjects.Project project : ClaudedroidProjects.list(mContext)) {
            ClaudedroidProjects.deleteHistory(project.id);
            if (!project.id.equals(mProject.id)) //noinspection ResultOfMethodCallIgnored
                ClaudedroidProjects.getChatFile(project.id).delete();
        }
        return true;
    }

    /** Deletes a chat. Not the one on screen while Claude answers in it (false). */
    boolean delete(Saved chat) {
        if (isOpen(chat)) return deleteOpen();
        flush();
        sRead.remove(chat.file.getPath());
        return chat.file.delete();
    }

    /** Gives a chat a name of the user's (kept when it is opened and saved again). */
    void rename(Saved chat, String title) {
        if (isOpen(chat)) rename(title);
        else edit(chat, json -> json.put("title", title.trim()).put("renamed", true));
    }
}
