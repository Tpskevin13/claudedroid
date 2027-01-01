package com.termux.app;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;

import androidx.annotation.Nullable;

import com.termux.shared.logger.Logger;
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

/**
 * Claudedroid: the chat with Claude Code. Runs "claude -p" in stream-json mode (the same protocol
 * the Claude Agent SDK uses) and turns its JSON lines into chat items. Permission requests arrive
 * as "can_use_tool" control requests and are answered with the chat's Allow / Deny buttons.
 *
 * The one on screen is {@link #get}: it survives the screen being closed or recreated. When another
 * chat takes its place while it is working, it goes on apart, with its own Claude Code, until it
 * ends. The visible items are saved to ~/.claudedroid/chat.json and the Claude Code session id is
 * used with --resume, so the chat also continues after the app is restarted.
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
        /** TOOL: what it did to the files, also the ones a subagent changed. */
        final List<ClaudedroidChanges.Change> changes = new ArrayList<>();
        /** TOOL: the user undid what it changed. */
        boolean undone;
        /**
         * The message's uuid in Claude Code's session. USER: to undo the file changes made after it
         * (rewind_files). USER and ASSISTANT: where a copy of the chat ends.
         */
        String uuid;
        /** USER and ASSISTANT: when the user marked it with a star, or 0. It also tells it from the others. */
        long starred;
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

        /** PERMISSION: a command that does not fit in its card was opened, to read all of it. */
        boolean read;

        /** PERMISSION: there is more to read than its text (what is written in a file, other fields). */
        boolean hasMore() {
            if (input == null || isPlan() || isQuestion() || !partial && ClaudedroidToolText.describeNumbers(input) != null) return false;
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
        /** Another chat is on screen (maybe in another object), or this one was emptied: it is drawn from the start. */
        void onCleared(ClaudedroidChat chat);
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

    /** Fields of a tool's input that say nothing about what it will do. */
    private static final List<String> SMALL_FIELDS = java.util.Arrays.asList("description", "timeout", "run_in_background",
        "offset", "limit", "replace_all", "output_mode");

    /** Claude asks the user questions with options. */
    static final String ASK_TOOL = "AskUserQuestion";
    /** Plan mode: Claude shows its plan and asks to start. */
    static final String PLAN_TOOL = "ExitPlanMode";

    /** Permission modes, in the order the mode button cycles through them (like Shift+Tab). */
    static final String[] MODES = {"default", "acceptEdits", "plan"};

    private static final String LOG_TAG = "ClaudedroidChat";
    /** While Claude answers the chat is saved this often: Android can close the app at any time. */
    private static final long SAVE_EVERY_MS = 4000;
    /** After Stop, Claude Code has this long to end the answer before it is closed. */
    private static final long STOP_TIMEOUT_MS = 10_000;
    /** Earlier chats kept per project. */
    private static final int MAX_HISTORY = 50;
    static final String PREFS = "claudedroid";
    private static final String KEY_DEFAULT_MODE = "default_mode";

    /** The chat on screen. */
    private static volatile ClaudedroidChat sInstance;
    /** The ones that work while another one is on screen, and those that have just ended. Changed on the main thread only. */
    private static final List<ClaudedroidChat> sApart = new java.util.concurrent.CopyOnWriteArrayList<>();
    /** Each chat that works is a Claude Code, with its own memory. */
    private static final int MAX_WORKING = 3;
    /**
     * How long a chat apart keeps its Claude Code once it is done: when a command ends in the
     * background, Claude goes on by itself a moment later.
     */
    private static final long APART_END_MS = 30_000;
    private static int sNextId;

    /** Which chat it is, while the app runs. */
    final int id = ++sNextId;
    private final Handler mHandler = new Handler(Looper.getMainLooper());
    /** Writes to claude's stdin off the main thread, in order. */
    private final ExecutorService mWriter = newWriter();
    private final List<Item> mItems = new ArrayList<>();
    private final Set<String> mStreamedMessages = new HashSet<>();
    private final ArrayDeque<String> mStderrTail = new ArrayDeque<>();

    private Context mContext;
    private Listener mListener;
    /** Goes up with every change to the chat on screen, whichever it is: the web link waits for it. */
    private static volatile long sVersion;
    /** Where a chat that is apart is saved: null when it is the open one of its project. */
    @Nullable private File mOwnFile;
    /** The project this chat belongs to: Claude works in its folder. */
    private ClaudedroidProjects.Project mProject;
    private Process mProcess;
    private OutputStream mStdin;
    private String mSessionId;
    private int mMode;
    /** Each chat has its own; a new one starts with those of Settings > Claude. */
    private String mModel = "default", mEffort = "";
    private boolean mUltracode;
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
    /** The last answer stopped because the plan was used up: it can go on when the plan is back. */
    private boolean mPlanBlocked;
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
    /** Always on top of the side menu. */
    private boolean mPinned;
    /** See {@link ClaudedroidChats.Saved#shortcut}. */
    @Nullable private String mShortcut;
    /**
     * The chat is a copy of another one up to this message (its uuid, or "" for all of them): until
     * Claude Code gives the copy a session of its own, mSessionId is the other chat's.
     */
    @Nullable private String mForkAt;
    /** Index of the first item of the current turn, to find its reply for the notification. */
    private int mTurnStart;
    /** Id of the "initialize" request: its answer has the list of models. */
    private String mInitRequestId;
    /** Answers awaited for control requests, by request id. */
    private final Map<String, Reply> mReplies = new HashMap<>();
    private final ClaudedroidTodos mTodos = new ClaudedroidTodos();
    /** Background commands and agents, by task id. */
    private final Map<String, Task> mTasks = new java.util.LinkedHashMap<>();
    private final ClaudedroidAgents mAgents = new ClaudedroidAgents();
    /** Context window used, 0-100, or -1 while unknown. */
    private int mContextPercent = -1;
    /** Messages whose echo already gave their uuid. */
    private final Set<Item> mEchoed = Collections.newSetFromMap(new java.util.WeakHashMap<>());
    /** Thinking item receiving streamed text, or null. */
    private Item mThinking;

    /** The chat on screen. Another one can take its place: it is asked for each time. */
    static synchronized ClaudedroidChat get(Context context) {
        if (sInstance == null) {
            sInstance = create(context.getApplicationContext(), ClaudedroidProjects.current(context));
            ClaudedroidProjects.writeCurrentDir(sInstance.mProject);
            sInstance.load();
            ClaudedroidDiagnostics.findCut(sInstance.mContext);
        }
        return sInstance;
    }

    private static ClaudedroidChat create(Context app, ClaudedroidProjects.Project project) {
        ClaudedroidChat chat = new ClaudedroidChat();
        chat.mContext = app;
        chat.mProject = project;
        chat.useDefaults();
        return chat;
    }

    /** A thread for each chat, that ends when it has nothing to write: chats come and go. */
    private static ExecutorService newWriter() {
        java.util.concurrent.ThreadPoolExecutor writer = new java.util.concurrent.ThreadPoolExecutor(1, 1, 30,
            java.util.concurrent.TimeUnit.SECONDS, new java.util.concurrent.LinkedBlockingQueue<>());
        writer.allowCoreThreadTimeOut(true);
        return writer;
    }

    /** The app's context once the chat exists (the phone server needs it), or null. */
    @Nullable
    static Context appContext() {
        ClaudedroidChat chat = sInstance;
        return chat == null ? null : chat.mContext;
    }

    List<Item> getItems() { return mItems; }
    ClaudedroidProjects.Project getProject() { return mProject; }

    // ---------------------------------------------------------------- several chats at once

    /** The chat on screen and the ones that go on apart. */
    private static List<ClaudedroidChat> all() {
        List<ClaudedroidChat> all = new ArrayList<>(sApart);
        if (sInstance != null) all.add(0, sInstance);
        return all;
    }

    /** The ones that work while another one is on screen, the first that left it first. */
    static List<ClaudedroidChat> getApart() {
        List<ClaudedroidChat> working = new ArrayList<>();
        for (ClaudedroidChat chat : sApart) if (chat.isWorking()) working.add(chat);
        return working;
    }

    /** What every chat is doing: it changes when the lists have something else to show. */
    static String doings() {
        StringBuilder doings = new StringBuilder();
        for (ClaudedroidChat chat : all()) doings.append(chat.id).append(chat.getDoing()).append(' ');
        return doings.toString();
    }

    /** What a chat of the lists is doing now. */
    enum Doing { NOTHING, WORKING, WAITING }

    Doing getDoing() {
        return !isWorking() ? Doing.NOTHING : isWaitingForUser() ? Doing.WAITING : Doing.WORKING;
    }

    static Doing doing(ClaudedroidChats.Saved chat) {
        ClaudedroidChat live = live(chat.file);
        return live == null ? Doing.NOTHING : live.getDoing();
    }

    /** The chat of a file, when it is on screen or apart: what its file says is older than what it knows. */
    @Nullable
    private static ClaudedroidChat live(File file) {
        for (ClaudedroidChat chat : all()) if (chat.getChatFile().equals(file)) return chat;
        return null;
    }

    @Nullable
    private static ClaudedroidChat apart(File file) {
        ClaudedroidChat live = live(file);
        return live == sInstance ? null : live;
    }

    /** Claude is answering in this chat of the lists. */
    static boolean isAnswering(ClaudedroidChats.Saved chat) {
        ClaudedroidChat live = live(chat.file);
        return live != null && live.mBusy;
    }

    static boolean isAnyBusy() {
        for (ClaudedroidChat chat : all()) if (chat.mBusy) return true;
        return false;
    }

    /** Claude is answering in a chat of this project: its files can change at any moment. */
    static boolean isBusyIn(String projectId) {
        for (ClaudedroidChat chat : all()) if (chat.mBusy && chat.mProject.id.equals(projectId)) return true;
        return false;
    }

    static boolean isAnyWorking() {
        for (ClaudedroidChat chat : all()) if (chat.isWorking()) return true;
        return false;
    }

    static boolean hasAnyTasks() {
        for (ClaudedroidChat chat : all()) if (chat.hasTasks()) return true;
        return false;
    }

    static boolean hasTasksIn(String projectId) {
        for (ClaudedroidChat chat : all()) if (chat.hasTasks() && chat.mProject.id.equals(projectId)) return true;
        return false;
    }

    static boolean isWorking(int id) {
        for (ClaudedroidChat chat : all()) if (chat.id == id) return chat.isWorking();
        return false;
    }

    /** What runs in the background, in every chat. */
    static List<Task> getAllTasks() {
        List<Task> tasks = new ArrayList<>();
        for (ClaudedroidChat chat : all()) tasks.addAll(chat.getTasks());
        return tasks;
    }

    /** How many chats Claude is answering in. */
    static int countBusy() {
        int count = 0;
        for (ClaudedroidChat chat : all()) if (chat.mBusy) count++;
        return count;
    }

    /** How many can work at the same time in this phone: one less when it has little memory. */
    static int maxWorking(Context context) {
        android.app.ActivityManager.MemoryInfo memory = new android.app.ActivityManager.MemoryInfo();
        ((android.app.ActivityManager) context.getSystemService(Context.ACTIVITY_SERVICE)).getMemoryInfo(memory);
        return memory.totalMem > 0 && memory.totalMem < 3L << 30 ? MAX_WORKING - 1 : MAX_WORKING;
    }

    /** There are already as many chats working as the phone can take: a message has to wait. */
    boolean isFull() {
        if (isWorking()) return false;
        int working = 0;
        for (ClaudedroidChat chat : all()) if (chat.isWorking()) working++;
        return working >= maxWorking(mContext);
    }

    /** What {@link #isFull} means, for the user. */
    static String fullText(Context context) {
        return ClaudedroidLocale.getString(context, com.termux.R.string.claudedroid_apart_full, maxWorking(context));
    }

    /**
     * This chat takes the place of the one on screen. That one goes on apart if it is working; if it
     * is not, it is over: what happens to it from then on is not saved.
     */
    private void takeScreen() {
        ClaudedroidChat before = sInstance;
        if (before == this) return;
        boolean working = before.isWorking();
        sApart.remove(this);
        if (working) sApart.add(before);
        sInstance = this;
        mHandler.removeCallbacks(mEndApart);
        mListener = before.mListener;
        before.mListener = null;
        if (working) before.notifyPermissions(true); // what it waits for can be answered from there
        else before.stopProcess();
    }

    /** An empty chat on screen, where this one was: with the same object, unless this one goes on apart. */
    private ClaudedroidChat emptyIn(ClaudedroidProjects.Project project) {
        if (isWorking()) {
            ClaudedroidChat next = create(mContext, project);
            next.takeScreen();
            return next;
        }
        stopProcess();
        forget();
        mProject = project;
        return this;
    }

    /** Leaving the place of its project's open chat: it is kept with the others, and it goes on being saved there if it works. */
    private void leavePlace(@Nullable File leaving) {
        File kept = keep(leaving);
        if (isWorking()) mOwnFile = kept != null ? kept : ClaudedroidChats.newFile(ClaudedroidProjects.getHistoryDirectory(mProject.id));
    }

    private final Runnable mEndApart = this::endApart;

    /** A chat apart has nothing else to do: from now on it is only its file, like the others. */
    private void endApart() {
        if (isWorking() || !sApart.contains(this)) return;
        close();
        sInstance.statusChanged();
    }

    /** A chat apart ends, with what it had in the background. */
    private void close() {
        stopProcess();
        save();
        sApart.remove(this);
        mHandler.removeCallbacks(mEndApart);
        if (mItems.isEmpty() && mOwnFile != null) {
            ClaudedroidChats.flush();
            //noinspection ResultOfMethodCallIgnored
            mOwnFile.delete();
        }
    }

    /**
     * A project is about to be removed: what Claude left running in its chats ends, and another
     * project's chat is on screen. False while Claude is answering in one of them.
     */
    static boolean leaveProject(Context context, String projectId, ClaudedroidProjects.Project next) {
        if (isBusyIn(projectId)) return false;
        for (ClaudedroidChat chat : new ArrayList<>(sApart)) if (chat.mProject.id.equals(projectId)) chat.close();
        ClaudedroidChat chat = get(context);
        if (!chat.mProject.id.equals(projectId)) return true;
        chat.stopProcess();
        chat.switchProject(next);
        return true;
    }

    /**
     * The chat a notification is about, wherever it is now. One that is only a file is opened
     * apart, so what is on screen does not change. Null when it is gone.
     *
     * @param shortcut its {@link #stableId}
     */
    @Nullable
    static ClaudedroidChat find(Context context, @Nullable String projectId, @Nullable String shortcut) {
        ClaudedroidChat front = get(context);
        if (shortcut == null) return front;
        for (ClaudedroidChat chat : all()) if (shortcut.equals(chat.mShortcut)) return chat;
        ClaudedroidProjects.Project project = projectId == null || sRestoring ? null : front.findProject(projectId);
        if (project == null) return null;
        for (boolean archived : new boolean[]{false, true})
            for (ClaudedroidChats.Saved saved : front.getChats(projectId, archived)) {
                if (!shortcut.equals(saved.shortcut)) continue;
                boolean open = saved.file.equals(ClaudedroidProjects.getChatFile(projectId));
                File file = saved.file;
                if (archived && !open) file = ClaudedroidChats.moveTo(file, ClaudedroidProjects.getHistoryDirectory(projectId)); // it is going to have a message
                if (file == null) return null;
                ClaudedroidChat chat = create(front.mContext, project);
                chat.mOwnFile = open ? null : file;
                chat.load();
                sApart.add(chat);
                chat.mHandler.postDelayed(chat.mEndApart, APART_END_MS); // if the message cannot be sent
                return chat;
            }
        return null;
    }

    /** A name for this chat that does not change with its file, for the notifications and the icons that open it. */
    String stableId() {
        if (mShortcut == null) {
            mShortcut = UUID.randomUUID().toString();
            save();
        }
        return mShortcut;
    }

    /** Null when nothing had to be told about this chat yet. */
    @Nullable String getStableId() { return mShortcut; }

    /** The answer to a permission's notification. */
    static void answerAny(String requestId, boolean allow) {
        for (ClaudedroidChat chat : all()) chat.answerPermission(requestId, allow);
    }

    /** The notification's Stop button: everything left in the background, in every chat. */
    static void stopAllTasks() {
        for (ClaudedroidChat chat : all()) chat.stopTasks();
    }

    /** Phone control was turned off: whoever was using it stops. */
    static void stopPhone() {
        for (ClaudedroidChat chat : all()) if (chat.mUsedPhone) chat.interrupt();
    }

    /** Claude used the phone in this answer. */
    private boolean mUsedPhone;

    /** Opens the chat of another project. This one goes on by itself if Claude is working in it. */
    void switchProject(ClaudedroidProjects.Project project) {
        if (this != sInstance) {
            sInstance.switchProject(project);
            return;
        }
        if (sRestoring || project.id.equals(mProject.id)) return;
        save(); // it is still the open one of its project
        ClaudedroidChat next = apart(ClaudedroidProjects.getChatFile(project.id));
        if (next != null) {
            next.takeScreen();
        } else {
            next = emptyIn(project);
            next.load();
        }
        ClaudedroidProjects.setCurrent(mContext, project.id);
        ClaudedroidProjects.writeCurrentDir(project);
        next.chatReplaced();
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
        mPinned = false;
        mShortcut = null;
        mForkAt = null;
        useDefaults();
        resetStatus();
    }

    /** Another chat is open: the screens draw it from the start. */
    private void chatReplaced() {
        long version = changed();
        for (Item item : mItems) item.changed = version;
        if (mListener != null) {
            ClaudedroidNotifications.cancelChat(mContext, this);
            mListener.onCleared(this);
        }
        ClaudedroidWidget.changed(mContext);
    }

    /** Something of this chat changed. The web link only shows the one on screen: the others do not wake it. */
    private long changed() {
        return this == sInstance ? ++sVersion : sVersion;
    }

    /**
     * A backup was restored: the open chat and the project are read again from the files. Not
     * while Claude is answering (the caller checks); nothing is saved first, or the restored
     * chat would be written over.
     */
    static void reload(Context context) {
        ClaudedroidChat chat = sInstance;
        if (chat == null) return;
        sRestoring = true; // also when it was not asked before: nothing is saved
        for (ClaudedroidChat other : new ArrayList<>(sApart)) other.close();
        chat.stopProcess();
        sRestoring = false;
        chat.forget();
        ClaudedroidModels.forget();
        chat.mProject = ClaudedroidProjects.current(context);
        ClaudedroidProjects.writeCurrentDir(chat.mProject);
        chat.load();
        chat.chatReplaced();
    }

    /** Before a copy replaces Claude Code's files: it ends (with what it had in the background). False while it answers in some chat. */
    static boolean stopToRestore(Context context) {
        if (isAnyBusy()) return false;
        for (ClaudedroidChat chat : new ArrayList<>(sApart)) chat.close();
        get(context).stopProcess();
        ClaudedroidChats.flush();
        sRestoring = true;
        return true;
    }

    /** From {@link #stopToRestore} to {@link #reload} or {@link #restoreCancelled}. */
    private static volatile boolean sRestoring;

    /** The chats are being replaced by a copy's: a message sent now would be lost with them, and what is saved would replace them. */
    static boolean isRestoring() { return sRestoring; }

    /** Nothing was replaced: the chat goes on as it was. */
    static void restoreCancelled() {
        sRestoring = false;
        if (sInstance != null) sInstance.save(); // what changed meanwhile
    }

    /** The account or a setting changed: the next message of each chat starts Claude Code again. */
    static void restart() {
        for (ClaudedroidChat chat : all()) chat.restartThis();
    }

    /** The same, for a project's settings. */
    static void restartIn(String projectId) {
        for (ClaudedroidChat chat : all()) if (chat.mProject.id.equals(projectId)) chat.restartThis();
    }

    private void restartThis() {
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
    String getDefaultMode() { return getDefaultMode(mContext); }

    static String getDefaultMode(Context context) {
        String mode = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_DEFAULT_MODE, MODES[0]);
        return java.util.Arrays.asList(MODES).contains(mode) ? mode : MODES[0];
    }

    void setDefaultMode(String mode) {
        mContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY_DEFAULT_MODE, mode).apply();
    }

    /** What a new chat starts with. */
    private void useDefaults() {
        mMode = java.util.Arrays.asList(MODES).indexOf(getDefaultMode());
        mModel = ClaudedroidModels.getDefault(mContext);
        mEffort = ClaudedroidModels.getDefaultEffort(mContext);
        mUltracode = false;
    }

    /** Settings > Claude: the model of the new chats. The open one is new while it is empty, unless it has its own. */
    static void setDefaultModel(Context context, String model) {
        ClaudedroidChat chat = get(context);
        boolean follows = chat.mItems.isEmpty() && chat.mModel.equals(ClaudedroidModels.getDefault(context));
        ClaudedroidModels.setDefault(context, model);
        if (follows) chat.setModel(model);
    }

    /** The same with their effort. */
    static void setDefaultEffort(Context context, String effort) {
        ClaudedroidChat chat = get(context);
        boolean follows = chat.mItems.isEmpty() && chat.mEffort.equals(ClaudedroidModels.getDefaultEffort(context));
        ClaudedroidModels.setDefaultEffort(context, effort);
        if (follows) chat.setEffort(effort);
    }

    String getMode() { return MODES[mMode]; }

    /**
     * Starts Claude Code without a message when the list of models is not known yet: its
     * first answer (to "initialize") has it. No message is sent, so it costs nothing.
     */
    void loadModels() {
        if (ClaudedroidInstaller.isInstalled() && mProcess == null && !mBusy && (!ClaudedroidModels.isKnown() || !ClaudedroidModels.hasCommands())) startProcess();
    }

    String getModel() { return mModel; }

    /** The effort levels its model has. */
    List<String> getEffortLevels() { return ClaudedroidModels.getEffortLevels(mModel); }

    /** "" for the model's own, also when it does not have the one that was chosen. */
    String getEffort() { return getEffortLevels().contains(mEffort) ? mEffort : ""; }

    boolean hasUltracode() { return ClaudedroidModels.hasUltracode(mModel); }

    /** Whether Claude plans every big task of this chat as a workflow of several agents. */
    boolean isUltracode() { return mUltracode && hasUltracode(); }

    /** Whether new chats start with another model or effort. */
    boolean isOwnModel() {
        return !mModel.equals(ClaudedroidModels.getDefault(mContext)) || !mEffort.equals(ClaudedroidModels.getDefaultEffort(mContext));
    }

    /** From now on new chats start as this one. */
    void useModelInNewChats() {
        ClaudedroidModels.setDefault(mContext, mModel);
        ClaudedroidModels.setDefaultEffort(mContext, mEffort);
    }

    /** Changes the effort: Claude Code starts again with it (the conversation continues). */
    void setEffort(String effort) {
        if (effort.equals(mEffort)) return;
        mEffort = effort;
        restartThis();
        save();
        settingsChanged();
    }

    void setUltracode(boolean on) {
        if (on == mUltracode) return;
        mUltracode = on;
        restartThis();
        save();
        settingsChanged();
    }

    /**
     * Changes the model. While Claude Code runs it is changed right away (set_model). It also starts
     * again, once it ends its answer, for "default", that has no name to send, and when the new model
     * brings another effort or Ultracode, which it only takes at its start.
     */
    void setModel(String model) {
        if (model.equals(mModel)) return;
        String effort = getEffort();
        boolean ultracode = isUltracode();
        mModel = model;
        save();
        settingsChanged();
        if (mProcess == null) return;
        if (!"default".equals(model)) {
            try {
                sendControlRequest(new JSONObject().put("model", model), "set_model");
            } catch (JSONException ignored) {}
        }
        if ("default".equals(model) || !effort.equals(getEffort()) || ultracode != isUltracode()) restartThis();
    }

    /** The chat screen while it is visible, or null: then replies and permission requests are notified. */
    void setListener(@Nullable Listener listener) {
        mListener = listener;
        if (listener != null) ClaudedroidNotifications.cancelChat(mContext, this);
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

    List<ClaudedroidTodos.Todo> getTodos() { return mTodos.list(); }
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
        changed();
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
    ClaudedroidAgents getAgents() { return mAgents; }
    int getContextPercent() { return mContextPercent; }

    /** Hides the finished task list. */
    void clearTodos() {
        mTodos.clear();
        statusChanged();
        save();
    }

    private void statusChanged() {
        changed();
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
        ClaudedroidDiagnostics.setBusy(mContext, isAnyWorking());
        if (this == sInstance && mBusy) ClaudedroidDiagnostics.setBusySession(mContext, mSessionId);
        // Keeps the app alive while something runs, even with the screen off.
        ClaudedroidChatService.update(mContext);
        doingChanged();
        if (!sApart.contains(this)) return;
        mHandler.removeCallbacks(mEndApart);
        if (!isWorking()) mHandler.postDelayed(mEndApart, APART_END_MS);
    }

    /** The one on screen tells what the others are doing. */
    private void doingChanged() {
        if (sApart.contains(this)) sInstance.statusChanged();
    }

    /** A new chat: nothing of the old one's status is kept. */
    private void resetStatus() {
        mTodos.clear();
        mTasks.clear();
        mAgents.clear();
        mQueue.clear();
        mBackgrounded.clear();
        mContextPercent = -1;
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
                    statusChanged();
                }
                context.on(response, error);
            });
            sendControlRequest(new JSONObject().put("skip_behaviors", true), "get_usage", (response, error) -> {
                if (response != null) {
                    ClaudedroidPlan.readUsage(mContext, response.optJSONObject("rate_limits"));
                    statusChanged();
                }
                plan.on(response, error);
            });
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
                    mAgents.stopped(taskId);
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
            sendControlRequest(request, "rewind_files", (response, error) -> {
                if (!dryRun && response != null && response.optBoolean("canRewind", true)) {
                    int from = mItems.indexOf(message);
                    for (int i = from; from >= 0 && i < mItems.size(); i++) mItems.get(i).undone = true;
                    save();
                }
                reply.on(response, error);
            });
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
        if (mBusy || sRestoring || text.trim().isEmpty() && images.isEmpty() && files.isEmpty()) return false;
        if (isClear(text) && images.isEmpty() && files.isEmpty()) {
            List<Queued> waiting = getQueue(); // written for the new chat
            mQueue.clear();
            ClaudedroidChat next = this == sInstance ? clear() : waiting.isEmpty() ? this : clearApart();
            next.mQueue.addAll(waiting);
            if (!waiting.isEmpty()) next.sendQueued(waiting.get(0));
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
        boolean full = isFull();
        if (full || mProcess == null && !startProcess()) {
            if (full) mStartError = fullText(mContext);
            // The message is kept in the chat, before the reason.
            Item unsent = new Item(Type.USER, text);
            unsent.images.addAll(images);
            unsent.files.addAll(files);
            addItem(unsent);
            String reason = mStartError != null ? mStartError : "";
            addItem(new Item(Type.ERROR, reason));
            save();
            if (mListener == null) ClaudedroidNotifications.notifyReply(mContext, this, true, reason);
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
        if (!mAgents.isWorking()) mAgents.clear(); // the ones of the last answer
        setBusy(true);
        deliver(item);
        save(); // Android may close the app before the answer ends
        return true;
    }

    /** The next messages were said aloud, and their answers are read aloud (hands-free). */
    private boolean mSpoken;

    void setSpoken(boolean spoken) {
        mSpoken = spoken;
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
        if (mSpoken) withFiles.append("\n\n[The user said this aloud and will hear your answer: a few sentences, as when talking,"
            + " without lists, tables or code unless they ask for them.]");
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

    /** The errors of a session (--resume) that is not there, or without the message a copy ends at. */
    private static final String NO_SESSION = "No conversation found with session ID", NO_MESSAGE = "No message found with message.uuid";
    /** How much of the chat a conversation that starts over gets. */
    private static final int MAX_EARLIER_MESSAGE = 3000, MAX_EARLIER = 24_000;

    /**
     * Claude Code no longer has this conversation: it deletes them after 30 days, and a restored
     * backup does not bring them. Every message would fail: a new conversation takes its place,
     * with the chat's last messages, and the message that was waiting is sent to it.
     */
    private void startOver() {
        mSessionId = null;
        mForkAt = null;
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

    private static boolean isLost(String error) {
        return error.contains(NO_SESSION) || error.contains(NO_MESSAGE);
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
        if (mOffline != null) { // Claude Code already ended
            setActivity(null);
            addItem(new Item(Type.ERROR, getString(com.termux.R.string.claudedroid_chat_stopped)));
            setBusy(false);
            save();
            return;
        }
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
        mAgents.keepOnly(mTasks.keySet());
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

    /** Allows what waits in every chat: the user chose to allow everything. */
    static void allowPending() {
        for (ClaudedroidChat chat : all())
            for (Item item : new ArrayList<>(chat.mItems))
                if (item.type == Type.PERMISSION && item.permission == PENDING && !item.isPlan()) chat.answerPermission(item, true);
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
        if (!mItems.contains(item)) { // answered in a window opened before this chat was on screen
            for (ClaudedroidChat chat : all()) if (chat != this && chat.mItems.contains(item)) chat.respond(item, allow, updatedInput, always);
            return;
        }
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
        doingChanged();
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
        changed();
        if (mListener != null) mListener.onSettingsChanged();
    }

    /**
     * New conversation: the old one is kept with the others, and goes on by itself if Claude is
     * working in it. Returns the new one, on screen.
     */
    ClaudedroidChat clear() {
        if (this != sInstance) return sInstance.clear();
        leavePlace(null);
        if (!isWorking()) {
            empty();
            return this;
        }
        ClaudedroidChat next = emptyIn(mProject);
        next.save();
        next.chatReplaced();
        return next;
    }

    /** "/clear" and more messages waited in a chat that is apart now: they go to a new one, apart too. */
    private ClaudedroidChat clearApart() {
        if (mOwnFile == null) {
            keep(null);
        } else {
            save();
            mOwnFile = ClaudedroidChats.newFile(ClaudedroidProjects.getHistoryDirectory(mProject.id));
        }
        empty();
        return this;
    }

    /** Deletes the open chat, without keeping it in the history. Not while Claude answers (false). */
    boolean deleteOpen() {
        if (mBusy) return false;
        empty();
        return true;
    }

    private void empty() {
        stopProcess();
        ClaudedroidNotifications.cancelChat(mContext, this);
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

    /** The conversation Claude Code goes on with: this chat's, or a copy of the one this chat was copied from. */
    private List<String> sessionArguments() {
        List<String> arguments = new ArrayList<>();
        if (mSessionId == null) return arguments;
        Collections.addAll(arguments, "--resume", mSessionId);
        if (mForkAt != null) arguments.add("--fork-session");
        if (mForkAt != null && !mForkAt.isEmpty()) Collections.addAll(arguments, "--resume-session-at", mForkAt);
        return arguments;
    }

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
        command.addAll(ClaudedroidModels.claudeArguments(mModel, mEffort));
        // Attached files are kept there: Claude reads them without asking.
        command.add("--add-dir");
        command.add(ClaudedroidProot.toVirtualPath(ClaudedroidImages.getAttachmentsDirectory().getAbsolutePath()));
        if (!ClaudedroidImages.getAttachmentsDirectory().equals(ClaudedroidImages.getPrivateDirectory())) {
            // Files attached before v2.4 stay in the private folder.
            command.add("--add-dir");
            command.add(ClaudedroidProot.toVirtualPath(ClaudedroidImages.getPrivateDirectory().getAbsolutePath()));
        }
        command.addAll(ClaudedroidRules.claudeArguments(mContext, mProject.id, isUltracode())); // and what it may never do in this project
        // Chat panel: the phone's tools (an MCP server inside the app) and the user's MCP servers.
        command.addAll(ClaudedroidMcp.claudeArguments(mContext, id));
        command.addAll(sessionArguments());
        command.add(0, "-c");
        ClaudedroidVideo.installSkill(mContext, false);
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
        mAgents.keepOnly(Collections.emptySet());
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
        if (mSessionId != null && isLost(TextUtils.join("\n", mStderrTail))) {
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
            boolean killed = ClaudedroidProcess.wasKilled(process), wasBusy = mBusy;
            if (killed && wasBusy && !mInterrupted && canGoOn()) {
                setBusy(false);
                goOn();
                return;
            }
            if (killed) ClaudedroidDiagnostics.saveCut(mContext, ClaudedroidDiagnostics.Cut.CLAUDE);
            addItem(new Item(Type.ERROR, message.toString()));
            setBusy(false);
            if (mListener == null) ClaudedroidNotifications.notifyReply(mContext, this, true, message.toString());
        }
        save();
    }

    /** Whether an answer that Android cut can go on: there is a conversation to go back to, and it is not cut again and again. */
    private boolean canGoOn() {
        return mSessionId != null && ClaudedroidOptions.isGoOn(mContext) && ClaudedroidDiagnostics.takeGoOn(mContext);
    }

    /** Claude Code starts again with the same conversation, and is told to go on. */
    boolean goOn() {
        return goOn(com.termux.R.string.claudedroid_go_on_notice, com.termux.R.string.claudedroid_go_on_message);
    }

    private boolean goOn(int notice, int message) {
        addItem(new Item(Type.NOTICE, getString(notice)));
        return send(getString(message), new ArrayList<>(), new ArrayList<>());
    }

    /** On open: if the plan is back and the last answer was waiting for it, go on by itself (when that is on). */
    void continueIfPlanBack() {
        if (!mPlanBlocked || mBusy || mSessionId == null || ClaudedroidPlan.blockedUntil(mContext) > System.currentTimeMillis()) return;
        mPlanBlocked = false;
        save();
        if (ClaudedroidOptions.isPlanBackContinue(mContext))
            goOn(com.termux.R.string.claudedroid_plan_back_notice, com.termux.R.string.claudedroid_plan_back_message);
    }

    /** The answer Android cut when it closed the whole app was this chat's. */
    boolean wasCut() {
        return !mBusy && mSessionId != null && mSessionId.equals(ClaudedroidDiagnostics.cutSession(mContext));
    }

    /** Android closed the app and started its service again, without any screen: the answer that was cut goes on. */
    void goOnAfterRestart() {
        ClaudedroidDiagnostics.Cut cut = ClaudedroidDiagnostics.recentCut(mContext);
        if ((cut == ClaudedroidDiagnostics.Cut.SYSTEM || cut == ClaudedroidDiagnostics.Cut.MEMORY) && wasCut() && canGoOn()) {
            ClaudedroidDiagnostics.takeUnseenCut(mContext); // solved: nothing to ask the user
            goOn();
        }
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
                for (String warning : ClaudedroidPlan.read(mContext, message.optJSONObject("rate_limit_info"))) {
                    addItem(new Item(Type.NOTICE, warning));
                    if (mListener == null) ClaudedroidNotifications.notifyPlan(mContext, warning);
                }
                statusChanged();
                if (this != sInstance) sInstance.statusChanged(); // the limits are the same for all of them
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
        if (mAgents.handle(message)) statusChanged();
        switch (message.optString("subtype")) {
            case "init": {
                String session = message.optString("session_id");
                if (!session.isEmpty() && !session.equals(mSessionId)) {
                    mSessionId = session;
                    if (this == sInstance && mBusy) ClaudedroidDiagnostics.setBusySession(mContext, mSessionId);
                    mForkAt = null; // the copy has its own now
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
                    ? getString(com.termux.R.string.claudedroid_compacted_tokens, ClaudedroidUsage.formatTokens(before), ClaudedroidUsage.formatTokens(after))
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
                agent.progress = summary + (tools > 0 ? " · " + ClaudedroidLocale.wrap(mContext).getResources().getQuantityString(
                    com.termux.R.plurals.claudedroid_agent_tools, tools, tools) : "");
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
            ClaudedroidNotifications.notifyTaskEnd(mContext, this, failed, output.isEmpty() ? summary : summary + "\n\n" + output);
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
        Item agent = findTool(message.optString("parent_tool_use_id"));
        ClaudedroidChanges.Change change = ClaudedroidChanges.ofResult(message.optJSONObject("tool_use_result"));
        if (agent != null && change != null) agent.changes.add(change); // also from one that works in the background
        if (!"assistant".equals(message.optString("type"))) return;
        JSONObject inner = message.optJSONObject("message");
        JSONArray content = inner == null ? null : inner.optJSONArray("content");
        if (agent == null || content == null || agent.output != null) return;
        for (int i = 0; i < content.length(); i++) {
            JSONObject block = content.optJSONObject(i);
            if (block == null || !"tool_use".equals(block.optString("type"))) continue;
            String line = ClaudedroidToolText.toolLabel(mContext, block.optString("name"));
            String detail = ClaudedroidToolText.describeTool(block.optJSONObject("input"));
            if (!detail.isEmpty()) line += " · " + (detail.length() > 120 ? detail.substring(0, 120) + "…" : detail);
            if (agent.agentLog == null) agent.agentLog = new StringBuilder();
            if (agent.agentLog.length() < ClaudedroidToolText.MAX_SAVED_DETAIL) agent.agentLog.append("• ").append(line).append('\n');
            agent.progress = line;
            notifyChanged(agent);
        }
    }

    /** Claude's task list is shown above the message box, not as tool lines: true for its tools. */
    private boolean todoTool(String name, String toolUseId, @Nullable JSONObject input) {
        if (input == null) return false;
        if (ClaudedroidTodos.isReading(name)) return true;
        if (!mTodos.apply(name, toolUseId, input)) return false;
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
            mApiError = ClaudedroidToolText.resultText(content); // the result says it again, as an error
            return;
        }
        for (int i = 0; i < content.length(); i++) {
            JSONObject block = content.optJSONObject(i);
            if (block == null) continue;
            String type = block.optString("type");
            if ("text".equals(type)) {
                String text = block.optString("text");
                if (!streamed && !text.trim().isEmpty()) addItem(new Item(Type.ASSISTANT, text));
                nameAnswer(text, outer.optString("uuid"));
            } else if ("thinking".equals(type) && !streamed) {
                String text = block.optString("thinking");
                if (!text.trim().isEmpty()) addItem(new Item(Type.THINKING, text));
            } else if ("tool_use".equals(type)) {
                JSONObject input = block.optJSONObject("input");
                if (todoTool(block.optString("name"), block.optString("id"), input)) continue;
                Item item = new Item(Type.TOOL, ClaudedroidToolText.describeTool(input));
                item.tool = ClaudedroidToolText.toolLabel(mContext, block.optString("name"));
                item.toolUseId = block.optString("id");
                item.toolInput = input != null ? ClaudedroidToolText.limitInput(input) : null;
                if (block.optString("name").startsWith(ClaudedroidToolText.PHONE_TOOL)) mUsedPhone = true;
                addItem(item);
            }
        }
    }

    /** The answer just written, streamed or not, gets its uuid: a copy of the chat can end there. */
    private void nameAnswer(String text, String uuid) {
        for (int i = mItems.size() - 1; i >= 0 && !uuid.isEmpty(); i--) {
            Item item = mItems.get(i);
            if (item.type == Type.USER) return;
            if (item.type != Type.ASSISTANT || !item.text.toString().trim().equals(text.trim())) continue;
            item.uuid = uuid;
            return;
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
                if (block != null) mTodos.created(block.optString("tool_use_id"), task);
            }
        }
        ClaudedroidChanges.Change change = ClaudedroidChanges.ofResult(result);
        Item changer = change == null ? null : findTool(resultOf(message));
        if (changer != null && changer.output == null) changer.changes.add(change);
        handleToolResults(message);
    }

    /** The id of the tool call a message has the result of. */
    private static String resultOf(@Nullable JSONObject message) {
        JSONArray content = message == null ? null : message.optJSONArray("content");
        for (int i = 0; content != null && i < content.length(); i++) {
            JSONObject block = content.optJSONObject(i);
            if (block != null && "tool_result".equals(block.optString("type"))) return block.optString("tool_use_id");
        }
        return "";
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
                String output = forUser(ClaudedroidToolText.resultText(block.opt("content")));
                if (item.agentLog != null && item.agentLog.length() > 0) output = item.agentLog + "\n" + output;
                item.output = ClaudedroidToolText.limit(output);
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
            default:
                if (ClaudedroidRules.isBlocked(output) && !ClaudedroidRules.get(mContext, mProject.id).isEmpty())
                    return getString(com.termux.R.string.claudedroid_rules_blocked) + "\n" + output;
                return ClaudedroidToolText.isStopped(output) ? "" : output;
        }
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
        if (commands != null && commands.length() > 0) ClaudedroidModels.saveCommands(commands);
        JSONArray models = result == null ? null : result.optJSONArray("models");
        if (models == null || models.length() == 0) return;
        ClaudedroidModels.save(models);
        if (mListener != null) mListener.onModelsChanged();
    }

    private void handleControlRequest(JSONObject message) throws JSONException {
        JSONObject request = message.getJSONObject("request");
        String requestId = message.optString("request_id");
        if ("can_use_tool".equals(request.optString("subtype"))) {
            String toolName = request.optString("tool_name");
            JSONObject input = request.optJSONObject("input");
            // Settings > Security > Allow everything. A question and a plan need the user: there is nothing to allow.
            if (ClaudedroidOptions.isAllowAll(mContext) && !PLAN_TOOL.equals(toolName) && !ASK_TOOL.equals(toolName)) {
                if (ClaudedroidPower.isTool(toolName)) ClaudedroidPower.approve(toolName, input);
                Item allowed = new Item(Type.PERMISSION, ""); // not shown: the tool's own line says what it does
                allowed.toolName = toolName;
                allowed.requestId = requestId;
                writeAnswer(allowed, true, input, null);
                return;
            }
            String detail = ClaudedroidToolText.describeTool(input);
            boolean partial = !detail.equals(ClaudedroidToolText.describeWhole(input));
            // Root and Shizuku commands are shown whole, exactly as they will run.
            if (ClaudedroidPower.isTool(toolName) && input != null) detail = input.optString("command");
            String plan = input != null ? input.optString("plan") : "";
            if (PLAN_TOOL.equals(toolName) && !plan.trim().isEmpty()) {
                // The plan is the answer the user has to read: shown in full, as Markdown.
                addItem(new Item(Type.ASSISTANT, plan));
                detail = "";
            } else if (ASK_TOOL.equals(toolName)) {
                detail = ClaudedroidToolText.firstQuestion(input);
            }
            Item item = new Item(Type.PERMISSION, detail);
            item.tool = toolName.startsWith(ClaudedroidToolText.PHONE_TOOL) || ClaudedroidPower.isTool(toolName) ? ClaudedroidToolText.toolLabel(mContext, toolName) : request.optString("display_name", toolName);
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
            doingChanged();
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
            || error != null && isLost(error))) {
            startOver();
            return;
        }
        endTurn(!fine);
        if (error != null && mSessionId != null && isOffline(error) && ClaudedroidOptions.isGoOn(mContext)) {
            waitForNetwork(error);
            mApiError = null;
            addUsage(message);
            save();
            return;
        }
        mPlanBlocked = !fine && mSessionId != null && ClaudedroidPlan.blockedUntil(mContext) > System.currentTimeMillis();
        if (mPlanBlocked) ClaudedroidPlan.scheduleBack(mContext);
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

    /** Whether Claude Code gave up because the phone had no Internet, and not because of what Anthropic answered. */
    static boolean isOffline(String error) {
        return java.util.regex.Pattern.compile("\\b(ECONN(REFUSED|RESET|ABORTED)|ENOTFOUND|EAI_AGAIN|ETIMEDOUT|ENETUNREACH|ENETDOWN|EHOSTUNREACH|FailedToOpenSocket)\\b|unable to connect|connection (error|refused|closed)|fetch failed|request timed out",
            java.util.regex.Pattern.CASE_INSENSITIVE).matcher(error).find() && !error.contains("API Error: 5") && !error.contains("API Error: 4");
    }

    private static final long NETWORK_CHECK_MS = 10_000, NETWORK_WAIT_MS = 60 * 60_000;
    /** What the answer ended with, while it waits for the Internet to come back. */
    @Nullable private String mOffline;
    private long mOfflineSince;
    private final Runnable mCheckNetwork = this::checkNetwork;

    /** The chat is still busy: the app stays awake, and Stop works. */
    private void waitForNetwork(String error) {
        mOffline = error;
        mOfflineSince = android.os.SystemClock.elapsedRealtime();
        setActivity(getString(com.termux.R.string.claudedroid_activity_offline));
        mHandler.postDelayed(mCheckNetwork, NETWORK_CHECK_MS);
    }

    private void checkNetwork() {
        String error = mOffline;
        if (error == null) return;
        boolean online = ClaudedroidDiagnostics.isOnline(mContext);
        if (!online && android.os.SystemClock.elapsedRealtime() - mOfflineSince < NETWORK_WAIT_MS) {
            mHandler.postDelayed(mCheckNetwork, NETWORK_CHECK_MS);
            return;
        }
        setActivity(null);
        setBusy(false);
        if (online && canGoOn()) {
            goOn(com.termux.R.string.claudedroid_offline_notice, com.termux.R.string.claudedroid_offline_message);
            return;
        }
        addItem(new Item(Type.ERROR, error));
        save();
        if (mListener == null) notifyTurnReply();
    }

    /** Whether an error is about the account ("author" or "blog in" are not). */
    static boolean isLoginError(String text) {
        return java.util.regex.Pattern.compile("\\b(log ?in|api key|o?auth|authenticat\\w*|authoriz\\w*|unauthorized)\\b",
            java.util.regex.Pattern.CASE_INSENSITIVE).matcher(text).find();
    }

    /** Where Claude Code itself sends whoever has no balance left. */
    static final String ADD_CREDIT_URL = "https://clau.de/add-funds";

    /** The account pays for what it uses, and its balance ran out. */
    static boolean isCreditError(String text) {
        return text.toLowerCase(java.util.Locale.ROOT).contains("credit balance is too low");
    }

    /** An error as the user reads it: Claude Code's are in English. The item keeps the original. */
    static String errorText(Context context, String error) {
        return isCreditError(error) ? ClaudedroidLocale.getString(context, com.termux.R.string.claudedroid_credit_low) : error;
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
        double before = mChatCost;
        if (cost > 0) mChatCost = mCostBase + cost; // a running total of this Claude Code
        mChatTokens += input + output; // "usage" is the turn's
        ClaudedroidUsage.add(mContext, getProject(), input + output, Math.max(0, mChatCost - before));
        // Only counted (saved with the chat): the line under each answer was removed in v1.4.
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
        String text = reply != null ? errorText(mContext, reply.text.toString().trim())
            : ClaudedroidLocale.getString(mContext, com.termux.R.string.claudedroid_notification_reply_done);
        if (text.length() > 600) text = text.substring(0, 600) + "…";
        ClaudedroidNotifications.notifyReply(mContext, this, reply != null && reply.type == Type.ERROR, text);
    }

    /** Permission requests left unanswered no longer matter (the turn ended, or Claude Code closed). */
    private void denyPending() {
        for (Item item : mItems)
            if (item.type == Type.PERMISSION && item.permission == PENDING) {
                item.permission = DENIED;
                writeAnswer(item, false, null, null); // in case it still waits
                notifyChanged(item);
            }
        ClaudedroidNotifications.cancelPermission(mContext, mShortcut);
        doingChanged();
    }

    /** Claude Code no longer waits for this answer (the turn was stopped). */
    private void cancelPermission(String requestId) {
        Item item = findPermission(requestId);
        if (item == null) return;
        item.permission = DENIED;
        notifyChanged(item);
        notifyPermissions(true);
        doingChanged();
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
            ClaudedroidNotifications.notifyPermission(mContext, this, item.requestId, title,
                item.isPlan() && item.input != null ? item.input.optString("plan") : item.text.toString(),
                !item.isQuestion() && !item.isPower() && !item.partial && (item.isPlan() || ClaudedroidToolText.isShownWhole(item.text)), silent);
            return;
        }
        ClaudedroidNotifications.cancelPermission(mContext, mShortcut);
    }

    // ---------------------------------------------------------------- items

    private void addItem(Item item) {
        mItems.add(item);
        item.changed = changed();
        if (mListener != null) mListener.onItemAdded(item);
        ClaudedroidWidget.changed(mContext);
        saveSoon();
    }

    private void notifyChanged(Item item) {
        item.changed = changed();
        if (mListener != null) mListener.onItemChanged(item);
        ClaudedroidWidget.changed(mContext);
        saveSoon();
    }

    private void setBusy(boolean busy) {
        if (mBusy == busy) return;
        mBusy = busy;
        mOffline = null;
        mHandler.removeCallbacks(mCheckNetwork);
        if (busy) mUsedPhone = false;
        changed();
        workChanged();
        if (mListener != null) mListener.onBusyChanged(busy);
        ClaudedroidWidget.changed(mContext);
        if (!busy) ClaudedroidDrive.saveSignIns(mContext); // Claude Code may have renewed its own meanwhile
    }

    // ---------------------------------------------------------------- web link

    static long getVersion() { return sVersion; }

    /** The pending permission card with this request id, or null. */
    @Nullable Item findPermission(String requestId) {
        for (Item item : mItems)
            if (item.type == Type.PERMISSION && item.permission == PENDING && requestId.equals(item.requestId)) return item;
        return null;
    }

    /** The open chat's title and messages as written, for the search (side menu). */
    private String openChatOriginal() {
        StringBuilder text = new StringBuilder(getTitle()).append('\n');
        for (Item item : mItems)
            if (item.type == Type.USER || item.type == Type.ASSISTANT) text.append(item.text).append('\n');
        return text.toString();
    }

    @Nullable
    private ClaudedroidProjects.Project findProject(String projectId) {
        for (ClaudedroidProjects.Project project : ClaudedroidProjects.list(mContext))
            if (project.id.equals(projectId)) return project;
        return null;
    }

    /**
     * Opens a chat of any project: its open one ("open") or an earlier one (its file name).
     * Returns null when done, or why not: "busy" while a copy is being restored, "missing" otherwise.
     */
    @Nullable String openChat(String projectId, String key) {
        if (sRestoring) return "busy";
        ClaudedroidProjects.Project project = findProject(projectId);
        if (project == null) return "missing";
        ClaudedroidChats.Saved saved = null;
        if (!"open".equals(key)) {
            // Only a file of that project's history: the name comes from the browser.
            if (!key.matches("[0-9]{1,19}\\.json")) return "missing";
            for (ClaudedroidChats.Saved entry : ClaudedroidChats.getHistory(project.id)) if (entry.file.getName().equals(key)) saved = entry;
            if (saved == null) return "missing";
        }
        switchProject(project);
        return saved == null || sInstance.openSaved(saved) ? null : "missing";
    }

    /** Opens one of the chats of {@link #getChats}. Null when done, or why not (as above). */
    @Nullable String openChat(ClaudedroidChats.Saved chat) {
        if (sRestoring) return "busy";
        ClaudedroidProjects.Project project = findProject(chat.projectId);
        if (project == null) return "missing";
        switchProject(project);
        return sInstance.isOpen(chat) || sInstance.openSaved(chat) ? null : "missing";
    }

    /** Brings back one that goes on apart. Null when done, or why not (as above). */
    @Nullable String openApart(ClaudedroidChat apart) {
        if (sRestoring) return "busy";
        if (!sApart.contains(apart)) return apart == sInstance ? null : "missing"; // it ended meanwhile: it is in the list
        switchProject(apart.mProject);
        return apart == sInstance || sInstance.openSaved(new ClaudedroidChats.Saved(apart.mProject.id, apart.getChatFile(), apart.getTitle(),
            0, 0, false, false, "", false)) ? null : "missing";
    }

    /** What an icon on the home screen calls this chat from now on. Null when it could not be saved. */
    @Nullable String shortcutOf(ClaudedroidChats.Saved chat) {
        if (chat.shortcut != null) return chat.shortcut;
        ClaudedroidChat live = live(chat.file);
        if (live != null) return live.stableId();
        String id = UUID.randomUUID().toString();
        return ClaudedroidChats.edit(chat, json -> json.put("shortcut", id)) ? id : null;
    }

    /** Whether it is on screen what an icon opens. @param shortcut a chat, or null: whichever is open in the project */
    boolean isShortcut(String projectId, @Nullable String shortcut) {
        return projectId.equals(mProject.id) && (shortcut == null || shortcut.equals(mShortcut));
    }

    /** Opens what an icon on the home screen says. Null when done, or why not (as above). */
    @Nullable String openShortcut(String projectId, @Nullable String shortcut) {
        if (isShortcut(projectId, shortcut)) return null;
        if (shortcut == null) return openChat(projectId, "open");
        for (boolean archived : new boolean[]{false, true})
            for (ClaudedroidChats.Saved chat : getChats(projectId, archived)) if (shortcut.equals(chat.shortcut)) return openChat(chat);
        return "missing";
    }

    /** Whether it is the chat on screen. */
    boolean isOpen(ClaudedroidChats.Saved chat) {
        return chat.file.equals(getChatFile());
    }

    /** A new chat in a project (the open one goes to its history). Null when done, or why not. */
    @Nullable String newChat(String projectId) {
        if (sRestoring) return "busy";
        ClaudedroidProjects.Project project = findProject(projectId);
        if (project == null) return "missing";
        switchProject(project);
        sInstance.clear();
        return null;
    }

    // ---------------------------------------------------------------- saved chat

    private File getChatFile() {
        return mOwnFile != null ? mOwnFile : ClaudedroidProjects.getChatFile(mProject.id);
    }

    private final Runnable mSaveSoon = this::save;
    private boolean mSaveScheduled;

    private void save() {
        mHandler.removeCallbacks(mSaveSoon);
        mSaveScheduled = false;
        if (sRestoring || this != sInstance && !sApart.contains(this)) return; // its file is another chat's now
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
        if (mOwnFile != null || !file.equals(getChatFile())) chat.remove("archived"); // its folder says it
        ClaudedroidChats.write(file, chat);
    }

    /** The visible chat, as it is saved. */
    private JSONObject toJson() throws JSONException {
        JSONObject chat = new JSONObject();
        if (mOrder > 0) chat.put("order", mOrder);
        if (mArchived) chat.put("archived", true);
        if (mPinned) chat.put("pinned", true);
        if (mShortcut != null) chat.put("shortcut", mShortcut);
        if (mForkAt != null) chat.put("fork_at", mForkAt);
        if (mStartedOver) chat.put("started_over", true);
        if (mPlanBlocked) chat.put("plan_blocked", true);
        return chat
            .put("session_id", mSessionId == null ? "" : mSessionId)
            .put("mode", mMode)
            .put("model", mModel)
            .put("effort", mEffort)
            .put("ultracode", mUltracode)
            .put("title", mTitle != null ? mTitle : title())
            .put("renamed", mTitle != null)
            .put("cost", mChatCost)
            .put("tokens", mChatTokens)
            .put("date", mDate > 0 ? mDate : System.currentTimeMillis())
            .put("todos", mTodos.toJson())
            .put("queue", ClaudedroidChatItems.queueToJson(mQueue))
            .put("items", ClaudedroidChatItems.toJson(mItems));
    }

    // ---------------------------------------------------------------- export

    /** The open chat as Markdown, to share it. */
    String exportCurrent() {
        try {
            return ClaudedroidChatExport.markdown(mContext, toJson());
        } catch (JSONException e) {
            return "";
        }
    }

    /** A chat as Markdown ("" if it cannot be read). */
    String export(ClaudedroidChats.Saved saved) {
        ClaudedroidChat live = live(saved.file);
        if (live != null) return live.exportCurrent();
        ClaudedroidChats.flush();
        try {
            return ClaudedroidChatExport.markdown(mContext, new JSONObject(ClaudedroidTheme.readFile(saved.file)));
        } catch (Exception e) {
            return "";
        }
    }

    private void load() {
        load(getChatFile());
    }

    private void load(File file) {
        ClaudedroidChats.flush();
        if (file.isFile()) loadJson(ClaudedroidTheme.readFile(file));
    }

    private void loadJson(String json) {
        try {
            JSONObject chat = new JSONObject(json);
            String sessionId = chat.optString("session_id");
            mSessionId = sessionId.isEmpty() ? null : sessionId;
            mMode = Math.max(0, Math.min(MODES.length - 1, chat.optInt("mode")));
            mModel = chat.optString("model", mModel); // one from before 4.1 has the same as the new ones
            mEffort = chat.optString("effort", mEffort);
            mUltracode = chat.optBoolean("ultracode");
            mChatCost = chat.optDouble("cost", 0);
            mChatTokens = chat.optLong("tokens");
            mDate = chat.optLong("date");
            mOrder = chat.optLong("order");
            mArchived = chat.optBoolean("archived");
            mPinned = chat.optBoolean("pinned");
            mShortcut = chat.has("shortcut") ? chat.optString("shortcut") : null;
            mForkAt = chat.has("fork_at") ? chat.optString("fork_at") : null;
            mStartedOver = chat.optBoolean("started_over");
            mPlanBlocked = chat.optBoolean("plan_blocked");
            mTitle = chat.optBoolean("renamed") ? chat.optString("title") : null;
            mFirstTitle = chat.optString("title");
            JSONArray items = chat.optJSONArray("items");
            if (items == null) return;
            mItems.addAll(ClaudedroidChatItems.read(items));
            mQueue.addAll(ClaudedroidChatItems.readQueue(chat.optJSONArray("queue")));
            mTodos.load(chat.optJSONArray("todos"));
        } catch (Exception e) {
            Logger.logStackTraceWithMessage(LOG_TAG, "Could not load the saved chat", e);
        }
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

    /**
     * Keeps the open chat with the others, when it has something. Returns its file there, or null.
     * @param leaving a saved one about to be opened, or null
     */
    @Nullable
    private File keep(@Nullable File leaving) {
        if (mItems.isEmpty()) return null;
        File kept = ClaudedroidChats.newFile(mArchived ? ClaudedroidProjects.getArchiveDirectory(mProject.id)
            : ClaudedroidProjects.getHistoryDirectory(mProject.id));
        writeChat(kept);
        // The list has the newest ones; the rest are archived. Never the one just left: it may be an old chat the user was reading.
        List<ClaudedroidChats.Saved> saved = getHistory();
        for (int i = saved.size() - 1; i >= 0; i--) if (saved.get(i).file.equals(leaving)) saved.remove(i);
        for (int i = saved.size() - 1, extra = saved.size() - MAX_HISTORY; i >= 0 && extra > 0; i--) {
            if (saved.get(i).file.equals(kept) || saved.get(i).pinned || live(saved.get(i).file) != null) continue;
            ClaudedroidChats.moveTo(saved.get(i).file, ClaudedroidProjects.getArchiveDirectory(mProject.id));
            extra--;
        }
        return kept;
    }

    /** Earlier chats of the current project, newest first. */
    List<ClaudedroidChats.Saved> getHistory() {
        return ClaudedroidChats.getHistory(mProject.id);
    }

    /** The chats of a project as the lists show them, its open one in its place. @param archived those, or the others. */
    List<ClaudedroidChats.Saved> getChats(String projectId, boolean archived) {
        List<ClaudedroidChats.Saved> chats = archived ? ClaudedroidChats.readAll(projectId, ClaudedroidProjects.getArchiveDirectory(projectId)) : ClaudedroidChats.getHistory(projectId);
        ClaudedroidChats.Saved open = !projectId.equals(mProject.id) ? ClaudedroidChats.getOpen(projectId) : mItems.isEmpty() ? null
            : new ClaudedroidChats.Saved(projectId, getChatFile(), getTitle(), mDate, mOrder > 0 ? mOrder : mDate, mArchived, mPinned, openChatOriginal(), false);
        if (open != null && projectId.equals(mProject.id)) {
            open.shortcut = mShortcut;
            for (Item item : mItems) open.addStar(item.starred, item.text.toString(), item.type == Type.USER);
        }
        if (open != null && open.archived == archived) {
            chats.add(open);
            Collections.sort(chats, ClaudedroidChats.BY_ORDER);
        }
        return chats;
    }

    /** The messages with a star, of every chat (also the archived ones), the last one marked first. */
    List<ClaudedroidChats.Star> getStarred() {
        List<ClaudedroidChats.Star> stars = new ArrayList<>();
        for (ClaudedroidProjects.Project project : ClaudedroidProjects.list(mContext))
            for (boolean archived : new boolean[]{false, true})
                for (ClaudedroidChats.Saved chat : getChats(project.id, archived)) stars.addAll(chat.stars);
        Collections.sort(stars, (a, b) -> Long.compare(b.at, a.at));
        return stars;
    }

    void setStarred(Item item, boolean starred) {
        long at = 0;
        if (starred) {
            at = System.currentTimeMillis();
            for (Item other : mItems) at = Math.max(at, other.starred + 1); // no two of a chat are the same
        }
        item.starred = at;
        save();
    }

    /** The message of this chat with that star, or null when it does not have it any more. */
    @Nullable Item findStarred(long at) {
        for (Item item : mItems) if (item.starred == at) return item;
        return null;
    }

    /** How many archived chats there are, in all the projects. */
    int countArchived() {
        ClaudedroidChats.flush();
        int count = 0;
        for (ClaudedroidProjects.Project project : ClaudedroidProjects.list(mContext)) {
            String[] names = ClaudedroidProjects.getArchiveDirectory(project.id).list((dir, name) -> name.endsWith(".json"));
            if (names != null) count += names.length;
            ClaudedroidChats.Saved open = project.id.equals(mProject.id) ? null : ClaudedroidChats.getOpen(project.id);
            if (open != null ? open.archived : project.id.equals(mProject.id) && mArchived && !mItems.isEmpty()) count++;
        }
        return count;
    }

    /**
     * Puts a chat with the archived ones, or back in the list, before the others: it is in sight.
     * The one on screen leaves it when it is archived (a new chat starts). False when it cannot be
     * done: Claude is answering in it, or its file cannot be moved.
     */
    boolean setArchived(ClaudedroidChats.Saved chat, boolean archived) {
        File file = chat.file;
        ClaudedroidChat apart = apart(file);
        if (apart != null) {
            if (apart.mBusy) return false;
            apart.close();
        }
        if (archived && chat.pinned && !isOpen(chat)) setPinned(chat, false);
        if (isOpen(chat)) {
            if (mBusy) return false;
            mArchived = archived;
            if (archived) {
                mPinned = false;
                keep(null);
                empty();
            } else {
                save();
            }
        } else if (!archived && file.equals(ClaudedroidProjects.getChatFile(chat.projectId))) { // another project's open one
            if (!ClaudedroidChats.edit(chat, json -> json.remove("archived"))) return false;
        } else {
            ClaudedroidChats.flush();
            file = ClaudedroidChats.moveTo(file, archived ? ClaudedroidProjects.getArchiveDirectory(chat.projectId)
                : ClaudedroidProjects.getHistoryDirectory(chat.projectId));
            if (file == null) return false;
        }
        if (archived) return true;
        List<ClaudedroidChats.Saved> chats = getChats(chat.projectId, false);
        for (int i = chats.size() - 1; i >= 0; i--) if (chats.get(i).pinned) chats.remove(i);
        for (ClaudedroidChats.Saved other : chats)
            if (other.file.equals(file) && other != chats.get(0)) setOrder(other, chats.get(0).order + 1);
        return true;
    }

    /** Puts a chat on top of the side menu, before every project, or back in its place. */
    boolean setPinned(ClaudedroidChats.Saved chat, boolean pinned) {
        if (chat.archived) return false;
        ClaudedroidChat live = live(chat.file);
        if (live == null) return ClaudedroidChats.edit(chat, json -> json.put("pinned", pinned));
        live.mPinned = pinned;
        live.save();
        return true;
    }

    /** The pinned chats of every project, in their order. */
    List<ClaudedroidChats.Saved> getPinned() {
        List<ClaudedroidChats.Saved> pinned = new ArrayList<>();
        for (ClaudedroidProjects.Project project : ClaudedroidProjects.list(mContext))
            for (ClaudedroidChats.Saved chat : getChats(project.id, false)) if (chat.pinned) pinned.add(chat);
        Collections.sort(pinned, ClaudedroidChats.BY_ORDER);
        return pinned;
    }

    /** The chats this one is listed with: the pinned ones, or the others of its project. */
    List<ClaudedroidChats.Saved> getNeighbors(ClaudedroidChats.Saved chat) {
        if (chat.pinned) return getPinned();
        List<ClaudedroidChats.Saved> chats = new ArrayList<>();
        for (ClaudedroidChats.Saved other : getChats(chat.projectId, chat.archived)) if (!other.pinned) chats.add(other);
        return chats;
    }

    /** Moves a chat one place up or down among those it is listed with. False when there is no such place. */
    boolean move(ClaudedroidChats.Saved chat, boolean up) {
        List<ClaudedroidChats.Saved> chats = getNeighbors(chat);
        int at = ClaudedroidChats.placeOf(chat, chats), to = up ? at - 1 : at + 1;
        if (at < 0 || to < 0 || to >= chats.size()) return false;
        // The places keep their values (from the dates) and the chats change places. No two are the same.
        long[] orders = new long[chats.size()];
        for (int i = orders.length - 1; i >= 0; i--)
            orders[i] = i == orders.length - 1 ? chats.get(i).order : Math.max(chats.get(i).order, orders[i + 1] + 1);
        Collections.swap(chats, at, to);
        for (int i = 0; i < orders.length; i++) if (chats.get(i).order != orders[i]) setOrder(chats.get(i), orders[i]);
        return true;
    }

    private void setOrder(ClaudedroidChats.Saved chat, long order) {
        ClaudedroidChat live = live(chat.file);
        if (live != null) {
            live.mOrder = order;
            live.save();
        } else {
            ClaudedroidChats.edit(chat, json -> json.put("order", order));
        }
    }

    /**
     * Opens an earlier chat of this project: the current one goes with the others (and goes on by
     * itself if Claude is working in it) and Claude Code continues the old conversation. False when
     * it cannot be read.
     */
    boolean openSaved(ClaudedroidChats.Saved saved) {
        ClaudedroidChat next = apart(saved.file);
        String json = "";
        if (next == null) {
            ClaudedroidChats.flush();
            json = ClaudedroidTheme.readFile(saved.file);
            try {
                new JSONObject(json);
            } catch (Exception e) {
                return false; // unreadable: keep the file
            }
        }
        leavePlace(saved.file);
        if (next != null) {
            next.mOwnFile = null; // it is the open one from now on
            next.takeScreen();
        } else {
            next = emptyIn(mProject);
            next.loadJson(json);
            next.mArchived = saved.archived;
        }
        next.save();
        ClaudedroidChats.flush();
        ClaudedroidChats.forget(saved.file);
        //noinspection ResultOfMethodCallIgnored
        saved.file.delete(); // it is the open chat now, and it is already written as such
        next.chatReplaced();
        return true;
    }

    /**
     * Another chat with this one's messages up to a point, to try something else from there: up to an
     * answer of Claude's, or up to just before a message of the user's. This one goes to the list as
     * it is. Claude Code copies its session too: in the copy, Claude knows what it knew at that point.
     * False while Claude answers.
     */
    boolean duplicate(Item point) {
        int end = mItems.indexOf(point);
        if (mBusy || end < 0) return false;
        if (point.type != Type.USER) end++;
        List<Item> items = new ArrayList<>(mItems.subList(0, end));
        String fork = forkPoint(end);
        String title = getTitle(), copy = getString(com.termux.R.string.claudedroid_fork_name) + " ";
        String json;
        try {
            json = new JSONObject()
                .put("session_id", fork == null || items.isEmpty() ? "" : mSessionId)
                .put("fork_at", fork == null || items.isEmpty() ? null : fork)
                .put("started_over", fork == null && !items.isEmpty())
                .put("mode", mMode)
                .put("model", mModel)
                .put("effort", mEffort)
                .put("ultracode", mUltracode)
                .put("title", title.startsWith(copy) ? title : copy + title)
                .put("renamed", true)
                .put("date", System.currentTimeMillis())
                .put("items", ClaudedroidChatItems.toJson(items)).toString();
        } catch (JSONException e) {
            return false;
        }
        leavePlace(null);
        ClaudedroidChat next = emptyIn(mProject);
        next.loadJson(json);
        for (Item item : next.mItems) item.starred = 0; // the originals have them: each one is listed once
        next.save();
        next.chatReplaced();
        return true;
    }

    /**
     * Where Claude Code has to cut its session for a copy of the first messages: a uuid, "" for the
     * whole session, or null when it is not known (a chat from before 3.7, or without a session).
     */
    @Nullable
    private String forkPoint(int end) {
        if (mSessionId == null || mStartedOver) return null;
        boolean last = true;
        for (int i = end; i < mItems.size(); i++) {
            Type type = mItems.get(i).type;
            if (type == Type.USER || type == Type.ASSISTANT || type == Type.TOOL) last = false;
        }
        if (last) return mForkAt != null ? mForkAt : "";
        for (int i = end - 1; i >= 0; i--) {
            Item item = mItems.get(i);
            if (item.type == Type.USER || item.type == Type.ASSISTANT) return item.uuid;
        }
        return null;
    }

    /** Settings > Security: every chat of every project, the open one too. Not while Claude answers (false). */
    boolean deleteAllChats() {
        if (isAnyBusy()) return false;
        for (ClaudedroidChat chat : new ArrayList<>(sApart)) {
            ClaudedroidNotifications.cancelChat(mContext, chat);
            chat.close();
        }
        deleteOpen();
        ClaudedroidChats.flush();
        for (ClaudedroidProjects.Project project : ClaudedroidProjects.list(mContext)) {
            ClaudedroidProjects.deleteHistory(project.id);
            if (!project.id.equals(mProject.id)) //noinspection ResultOfMethodCallIgnored
                ClaudedroidProjects.getChatFile(project.id).delete();
        }
        return true;
    }

    /** The file, in the trash, of the chat deleted last: for Undo. Null when there was nothing in it to keep. */
    @Nullable private File mLastTrashed;

    /** Takes the chat deleted last out of the trash, and gives it, or null. */
    @Nullable
    ClaudedroidChats.Saved undoDelete() {
        File file = mLastTrashed;
        mLastTrashed = null;
        if (file == null) return null;
        ClaudedroidChats.flush(); // the open one may be still being written
        for (ClaudedroidChats.Saved chat : getTrashChats()) {
            if (!chat.file.equals(file)) continue;
            File restored = ClaudedroidChats.restoreFromTrash(chat);
            if (restored == null) return null;
            for (ClaudedroidChats.Saved one : getChats(chat.projectId, chat.archived)) if (one.file.equals(restored)) return one;
        }
        return null;
    }

    boolean canUndoDelete() {
        return mLastTrashed != null;
    }

    /** Puts a chat in the trash, where it can be recovered for 30 days. Not the one on screen while Claude answers in it (false). */
    boolean delete(ClaudedroidChats.Saved chat) {
        mLastTrashed = null;
        if (isOpen(chat)) return trashOpen();
        ClaudedroidChat apart = apart(chat.file);
        if (apart != null) {
            if (apart.mBusy) return false;
            ClaudedroidNotifications.cancelChat(mContext, apart);
            apart.close();
        }
        ClaudedroidChats.flush();
        mLastTrashed = ClaudedroidChats.moveToTrash(chat.file, chat.projectId);
        return mLastTrashed != null;
    }

    /** The open chat to the trash: its content is kept there, and a fresh chat takes its place. */
    private boolean trashOpen() {
        if (mBusy) return false;
        if (!mItems.isEmpty()) {
            try {
                JSONObject chat = toJson();
                chat.put("deleted", System.currentTimeMillis());
                chat.remove("archived"); // the folder says it
                File file = ClaudedroidChats.newFile(ClaudedroidProjects.getTrashDirectory(mProject.id));
                ClaudedroidChats.write(file, chat);
                mLastTrashed = file;
            } catch (JSONException e) {
                Logger.logStackTraceWithMessage(LOG_TAG, "Could not trash the open chat", e);
            }
        }
        return deleteOpen();
    }

    /** The trashed chats of every project, the last deleted first. */
    List<ClaudedroidChats.Saved> getTrashChats() {
        List<ClaudedroidChats.Saved> trash = new ArrayList<>();
        for (ClaudedroidProjects.Project project : ClaudedroidProjects.list(mContext))
            trash.addAll(ClaudedroidChats.getTrash(project.id));
        Collections.sort(trash, (a, b) -> Long.compare(b.deleted, a.deleted));
        return trash;
    }

    /** How many chats are in the trash, in all the projects. */
    int countTrash() {
        ClaudedroidChats.flush();
        int count = 0;
        for (ClaudedroidProjects.Project project : ClaudedroidProjects.list(mContext)) {
            String[] names = ClaudedroidProjects.getTrashDirectory(project.id).list((dir, name) -> name.endsWith(".json"));
            if (names != null) count += names.length;
        }
        return count;
    }

    /** Takes a chat out of the trash, back among the others. False when it could not. */
    boolean restoreFromTrash(ClaudedroidChats.Saved chat) {
        ClaudedroidChats.flush();
        return ClaudedroidChats.restoreFromTrash(chat) != null;
    }

    /** Removes a trashed chat for good. */
    boolean deleteForever(ClaudedroidChats.Saved chat) {
        ClaudedroidChats.flush();
        ClaudedroidChats.forget(chat.file);
        return chat.file.delete();
    }

    /** Empties the trash of every project. */
    void emptyTrash() {
        for (ClaudedroidChats.Saved chat : getTrashChats()) deleteForever(chat);
    }

    /** Gives a chat a name of the user's (kept when it is opened and saved again). */
    void rename(ClaudedroidChats.Saved chat, String title) {
        ClaudedroidChat live = live(chat.file);
        if (live != null) live.rename(title);
        else ClaudedroidChats.edit(chat, json -> json.put("title", title.trim()).put("renamed", true));
    }
}
