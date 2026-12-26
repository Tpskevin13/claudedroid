package com.termux.app;

import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;

import androidx.annotation.Nullable;

import com.termux.R;
import com.termux.shared.logger.Logger;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.File;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

/**
 * Claudedroid: runs scheduled tasks, one after another, in the foreground (Android would stop a
 * background app). Each runs "claude -p" in its project with the default permission mode of
 * Settings (nobody is there to allow a tool, so what needs permission is refused), then its
 * question and answer are kept as a chat of the project and notified.
 */
public final class ClaudedroidScheduleService extends Service {

    static final String EXTRA_ID = "id";
    /** Something else to tell Claude, after the task. */
    static final String EXTRA_MORE = "more";
    private static final String LOG_TAG = "ClaudedroidSchedule";
    /** A task that runs longer is stopped. */
    private static final long MAX_MINUTES = 30;

    private final ExecutorService mQueue = Executors.newSingleThreadExecutor();
    private final Handler mHandler = new Handler(Looper.getMainLooper());
    private int mPending;
    @Nullable private PowerManager.WakeLock mWakeLock;

    @Override
    protected void attachBaseContext(Context newBase) {
        super.attachBaseContext(ClaudedroidLocale.wrap(newBase));
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        ClaudedroidSchedule.Entry entry = intent == null ? null : ClaudedroidSchedule.find(intent.getStringExtra(EXTRA_ID));
        startForeground(ClaudedroidNotifications.SCHEDULE_ID,
            ClaudedroidNotifications.scheduleRunning(this, entry == null ? "" : entry.title()));
        if (entry == null) {
            if (mPending == 0) stopSelf();
            return START_NOT_STICKY;
        }
        mPending++;
        // With the screen off the phone would sleep in the middle of the task.
        if (mWakeLock == null) {
            mWakeLock = ((PowerManager) getSystemService(POWER_SERVICE)).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "claudedroid:schedule");
            mWakeLock.setReferenceCounted(false);
        }
        mWakeLock.acquire(TimeUnit.MINUTES.toMillis(MAX_MINUTES + 5) * mPending);
        String more = intent.getStringExtra(EXTRA_MORE);
        mQueue.execute(() -> {
            try {
                run(entry, more == null || more.isEmpty() ? entry.prompt : entry.prompt + "\n\n" + more);
                ClaudedroidDrive.saveSignIns(this); // Claude Code may have renewed its own meanwhile
            } catch (RuntimeException e) {
                Logger.logStackTraceWithMessage("ClaudedroidSchedule", "The task failed", e);
            } finally { // or the service, and its notification, would stay for ever
                ClaudedroidTriggers.finished(this, entry.id);
                mHandler.post(() -> {
                    if (--mPending == 0) stopSelf();
                });
            }
        });
        return START_NOT_STICKY;
    }

    private void run(ClaudedroidSchedule.Entry entry, String prompt) {
        if (!ClaudedroidInstaller.isInstalled()) {
            ClaudedroidNotifications.notifyScheduleDone(this, entry.title(), getString(R.string.claudedroid_not_installed_chat), true);
            return;
        }
        ClaudedroidProjects.Project project = ClaudedroidProjects.general(this);
        for (ClaudedroidProjects.Project candidate : ClaudedroidProjects.list(this))
            if (candidate.id.equals(entry.projectId)) project = candidate;
        String answer;
        String sessionId = "";
        double cost = 0;
        long tokens = 0;
        boolean error;
        try {
            List<String> command = new ArrayList<>();
            command.add("-c");
            command.add(ClaudedroidLimits.wrap(this, "claude \"$@\""));
            command.add("claude");
            command.add("-p");
            command.add("--output-format");
            command.add("json");
            if (!entry.folder.isEmpty()) { // or it could not read the new files
                command.add("--add-dir");
                command.add(entry.folder);
            }
            command.addAll(ClaudedroidRules.claudeArguments(this, project.id));
            command.add("--permission-mode");
            command.add(ClaudedroidChat.get(this).getDefaultMode());
            String model = ClaudedroidModels.getChosen(this);
            if (!"default".equals(model)) {
                command.add("--model");
                command.add(model);
            }
            String effort = ClaudedroidModels.getEffort(this);
            if (!effort.isEmpty() && ClaudedroidModels.getEffortLevels(this).contains(effort)) {
                command.add("--effort");
                command.add(effort);
            }
            command.add(prompt.startsWith("-") ? " " + prompt : prompt);
            File directory = project.getDirectory();
            //noinspection ResultOfMethodCallIgnored
            directory.mkdirs();
            Process process = ClaudedroidProcess.startBashIn(this, directory, true, command.toArray(new String[0]));
            process.getOutputStream().close();
            StringBuilder out = new StringBuilder();
            Thread reader = new Thread(() -> {
                try (BufferedReader lines = new BufferedReader(new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8))) {
                    String line;
                    while ((line = lines.readLine()) != null) out.append(line).append('\n');
                } catch (Exception ignored) {}
            });
            reader.start();
            if (!waitFor(process)) {
                ClaudedroidProcess.terminate(process, 1);
                answer = getString(R.string.claudedroid_schedule_timeout, MAX_MINUTES);
                error = true;
            } else {
                reader.join(5000);
                JSONObject result = lastJson(out.toString());
                if (result == null) {
                    answer = getString(R.string.claudedroid_schedule_no_answer);
                    error = true;
                } else {
                    answer = result.optString("result");
                    sessionId = result.optString("session_id");
                    cost = result.optDouble("total_cost_usd", 0);
                    JSONObject usage = result.optJSONObject("usage");
                    if (usage != null) tokens = usage.optLong("input_tokens") + usage.optLong("cache_creation_input_tokens")
                        + usage.optLong("cache_read_input_tokens") + usage.optLong("output_tokens");
                    error = result.optBoolean("is_error") || !"success".equals(result.optString("subtype"));
                    if (answer.trim().isEmpty()) answer = result.optString("subtype");
                }
            }
        } catch (Exception e) {
            Logger.logStackTraceWithMessage(LOG_TAG, "Scheduled task failed", e);
            answer = String.valueOf(e.getMessage());
            error = true;
        }
        keep(project, entry, prompt, answer, sessionId, cost, tokens, error);
        ClaudedroidUsage.add(this, project, tokens, cost);
        ClaudedroidNotifications.notifyScheduleDone(this, entry.title(), answer.length() > 600 ? answer.substring(0, 600) + "…" : answer, error);
    }

    private static boolean waitFor(Process process) throws InterruptedException {
        long end = System.currentTimeMillis() + TimeUnit.MINUTES.toMillis(MAX_MINUTES);
        while (System.currentTimeMillis() < end) {
            try {
                process.exitValue();
                return true;
            } catch (IllegalThreadStateException running) {
                Thread.sleep(1000);
            }
        }
        return false;
    }

    /** The result line ("type": "result") of claude's JSON output. */
    @Nullable
    private static JSONObject lastJson(String output) {
        String[] lines = output.split("\n");
        for (int i = lines.length - 1; i >= 0; i--) {
            String line = lines[i].trim();
            if (!line.startsWith("{")) continue;
            try {
                JSONObject json = new JSONObject(line);
                if ("result".equals(json.optString("type"))) return json;
            } catch (Exception ignored) {}
        }
        return null;
    }

    /** The question and answer as a chat of the project (side menu), which continues the session. */
    private void keep(ClaudedroidProjects.Project project, ClaudedroidSchedule.Entry entry, String prompt, String answer,
                      String sessionId, double cost, long tokens, boolean error) {
        try {
            JSONArray items = new JSONArray()
                .put(new JSONObject().put("type", "USER").put("text", prompt).put("tool", ""))
                .put(new JSONObject().put("type", error ? "ERROR" : "ASSISTANT").put("text", answer).put("tool", ""));
            JSONObject chat = new JSONObject()
                .put("session_id", sessionId)
                .put("mode", 0)
                .put("title", getString(R.string.claudedroid_schedule_chat_title, entry.title()))
                .put("renamed", true)
                .put("cost", cost)
                .put("tokens", tokens)
                .put("date", System.currentTimeMillis())
                .put("items", items);
            File directory = ClaudedroidProjects.getHistoryDirectory(project.id);
            //noinspection ResultOfMethodCallIgnored
            directory.mkdirs();
            ClaudedroidTheme.writeFile(new File(directory, System.currentTimeMillis() + ".json"), chat.toString());
        } catch (Exception e) {
            Logger.logStackTraceWithMessage(LOG_TAG, "Could not keep the scheduled answer", e);
        }
    }

    @Override
    public void onDestroy() {
        mQueue.shutdown();
        if (mWakeLock != null && mWakeLock.isHeld()) mWakeLock.release();
        super.onDestroy();
    }

    @Nullable
    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
