package com.termux.app;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;

import androidx.annotation.Nullable;

import com.termux.shared.logger.Logger;

import java.io.File;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Claudedroid: a command of a message that the user ran from the chat, and what it answers. They are
 * kept while the app is open, so that they are still there after turning the phone or changing chats.
 */
final class ClaudedroidRun {

    private static final String LOG_TAG = "ClaudedroidRun";
    private static final int KEEP_RUNS = 30, KEEP_CHARS = 60_000, UPDATE_MS = 150;

    private static final Map<String, ClaudedroidRun> sRuns = new LinkedHashMap<>();

    final String command;
    private final Handler mHandler = new Handler(Looper.getMainLooper());
    private final StringBuilder mOutput = new StringBuilder();
    private boolean mCut, mUpdating;
    @Nullable private Process mProcess;
    /** Only on the main thread. */
    private boolean mRunning = true, mStopped;
    private int mExitCode;
    @Nullable private Runnable mListener;

    private ClaudedroidRun(String command) {
        this.command = command;
    }

    /** @param key the message and its command */
    @Nullable
    static ClaudedroidRun get(String key) {
        return sRuns.get(key);
    }

    static ClaudedroidRun start(Context context, String key, File directory, String command) {
        ClaudedroidRun run = new ClaudedroidRun(command);
        ClaudedroidRun before = sRuns.remove(key);
        if (before != null) before.stop();
        sRuns.put(key, run);
        for (Iterator<ClaudedroidRun> all = sRuns.values().iterator(); sRuns.size() > KEEP_RUNS && all.hasNext(); )
            if (!all.next().mRunning) all.remove();
        Context app = context.getApplicationContext();
        new Thread(() -> run.read(app, directory), "claudedroid-run").start();
        return run;
    }

    private void read(Context context, File directory) {
        int exitCode = -1;
        try {
            Process process = ClaudedroidProcess.startBashIn(context, directory, true, "-c", command);
            process.getOutputStream().close(); // nobody can answer it here
            mHandler.post(() -> {
                mProcess = process;
                if (mStopped) ClaudedroidProcess.terminate(process, 1); // stopped before it started
            });
            try (Reader reader = new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8)) {
                char[] buffer = new char[4096];
                int count;
                while ((count = reader.read(buffer)) > 0) append(new String(buffer, 0, count));
            }
            exitCode = process.waitFor();
        } catch (Exception e) {
            Logger.logStackTraceWithMessage(LOG_TAG, "The command could not run", e);
            append(String.valueOf(e.getMessage()));
        }
        int code = exitCode;
        mHandler.post(() -> {
            mRunning = false;
            mExitCode = code;
            mProcess = null;
            if (mListener != null) mListener.run();
        });
    }

    /** Keeps the end: what a command says last is what matters. */
    void append(String text) {
        synchronized (mOutput) {
            mOutput.append(text);
            if (mOutput.length() > KEEP_CHARS) {
                mOutput.delete(0, mOutput.length() - KEEP_CHARS);
                mCut = true;
            }
            if (mUpdating) return;
            mUpdating = true;
        }
        mHandler.postDelayed(() -> {
            synchronized (mOutput) {
                mUpdating = false;
            }
            if (mListener != null && mRunning) mListener.run();
        }, UPDATE_MS);
    }

    void stop() {
        if (!mRunning || mStopped) return;
        mStopped = true;
        if (mProcess != null) ClaudedroidProcess.terminate(mProcess, 1);
        if (mListener != null) mListener.run();
    }

    /** Who shows it: only the last one. Called on the main thread. */
    void setListener(@Nullable Runnable listener) {
        mListener = listener;
    }

    void removeListener(Runnable listener) {
        if (mListener == listener) mListener = null;
    }

    boolean isRunning() {
        return mRunning;
    }

    boolean wasStopped() {
        return mStopped;
    }

    boolean failed() {
        return !mRunning && !mStopped && mExitCode != 0;
    }

    int getExitCode() {
        return mExitCode;
    }

    /** What it answered, as a terminal would leave it. */
    String getOutput() {
        synchronized (mOutput) {
            return (mCut ? "…" : "") + clean(mOutput.toString());
        }
    }

    /** Without colors, and with only the last state of each line that was written again and again (a progress bar). */
    static String clean(String output) {
        String text = output.replaceAll("\u001B\\][^\u0007\u001B]*(\u0007|\u001B\\\\)", "")
            .replaceAll("\u001B\\[[0-9;?]*[ -/]*[@-~]", "").replaceAll("\u001B[()][A-Z0-9]|\u001B[=>]", "").replace("\r\n", "\n")
            .replaceAll("(?m)^proot info: .*\n?", ""); // it says it when the command is stopped
        StringBuilder clean = new StringBuilder();
        for (String line : text.split("\n", -1)) {
            line = line.replaceAll("\r+$", "");
            clean.append(line.substring(line.lastIndexOf('\r') + 1)).append('\n');
        }
        return clean.toString().replaceAll("\\s+$", "").replaceAll("^\n+", "");
    }

    /** The end of a text: at most so many lines and characters. */
    static String end(String text, int lines, int characters) {
        int from = Math.max(0, text.length() - characters);
        int at = text.length();
        for (int i = 0; i < lines && at >= 0; i++) at = at == 0 ? -1 : text.lastIndexOf('\n', at - 1);
        from = Math.max(from, at + 1);
        return from == 0 ? text : "…\n" + text.substring(from);
    }
}
