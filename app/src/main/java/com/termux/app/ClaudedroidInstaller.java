package com.termux.app;

import android.app.Activity;
import android.content.Context;
import android.os.Handler;
import android.os.Looper;

import androidx.annotation.Nullable;

import com.termux.R;
import com.termux.shared.logger.Logger;
import com.termux.shared.termux.TermuxConstants;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileWriter;
import java.io.InputStreamReader;
import java.io.Writer;
import java.nio.charset.StandardCharsets;

/**
 * Claudedroid: installs the base system and Claude Code in the background and reports progress
 * (0-100) to the install screen and the notification. It is a singleton, so the installation keeps
 * going while the screen is closed or recreated; {@link ClaudedroidInstallService} keeps the app
 * process alive meanwhile.
 *
 * Progress comes from:
 * <ul>
 *   <li>0-12: extracting the base system (real, by zip bytes read).</li>
 *   <li>12-100: the steps the installer prints ({@link #STEPS}). Between two steps the bar creeps
 *   slowly without reaching the next one, so it never looks stuck.</li>
 *   <li>The Claude Code download: real, by the size of the file being downloaded.</li>
 * </ul>
 */
final class ClaudedroidInstaller {

    interface Listener {
        void onProgress(int percent, String label);
        void onFinished(boolean success, @Nullable String errorDetail);
    }

    private enum State { IDLE, RUNNING, SUCCESS, FAILED }

    private static final String LOG_TAG = "ClaudedroidInstaller";

    private static final int BOOTSTRAP_END = 12;
    private static final int DOWNLOAD_START = 55;
    private static final int DOWNLOAD_END = 88;
    /** Approximate size of the Claude Code binary (the installer says ~233 MB). */
    private static final long DOWNLOAD_SIZE = 233L * 1024 * 1024;

    /** Text printed by the installer → percent when that step starts, and its label. */
    private static final Object[][] STEPS = {
        {"[claudedroid] downloading the installer", 12, R.string.claudedroid_step_installer},
        {"apt-get update", 14, R.string.claudedroid_step_update},
        {"apt-get full-upgrade", 18, R.string.claudedroid_step_update},
        {"installing base packages", 28, R.string.claudedroid_step_base},
        {"glibc-repo", 34, R.string.claudedroid_step_components},
        {"glibc-runner patchelf-glibc", 38, R.string.claudedroid_step_components},
        {"latest claude version", 50, R.string.claudedroid_step_version},
        {"downloading", DOWNLOAD_START, R.string.claudedroid_step_download},
        {"verifying checksum", 89, R.string.claudedroid_step_verify},
        {"binary patched", 91, R.string.claudedroid_step_patch},
        {"testing the new Claude Code", 92, R.string.claudedroid_step_test},
        {"startup check passed", 96, R.string.claudedroid_step_finish},
        {"wrapper installed", 98, R.string.claudedroid_step_finish},
    };

    private static ClaudedroidInstaller sInstance;

    private final Handler mHandler = new Handler(Looper.getMainLooper());
    private Context mContext;
    private Listener mListener;

    // Only touched on the main thread.
    private State mState = State.IDLE;
    private float mPercent;
    private int mStepCeiling = BOOTSTRAP_END;
    private int mLabelRes = R.string.claudedroid_step_bootstrap;
    private boolean mDownloading;
    private String mErrorDetail;
    private int mNotifiedPercent = -1;
    private String mNotifiedLabel;

    static synchronized ClaudedroidInstaller get() {
        if (sInstance == null) sInstance = new ClaudedroidInstaller();
        return sInstance;
    }

    /** Claude Code is installed: this app's marker or the installer's launcher (installed by v0.2). */
    static boolean isInstalled() {
        return new File(TermuxConstants.TERMUX_HOME_DIR_PATH, ".claudedroid/installed").exists()
            || new File(TermuxConstants.TERMUX_BIN_PREFIX_DIR_PATH, "claude").exists();
    }

    private static final String PREFS = "claudedroid_install";
    private static final String KEY_ACCEPTED = "accepted";

    /**
     * The user chose to install Claude Code in the setup (it is downloaded from the internet and is
     * not free software, so nothing is downloaded before that choice). True once it is installed.
     */
    static boolean isAccepted(Context context) {
        return isInstalled() || context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_ACCEPTED, false);
    }

    static void setAccepted(Context context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY_ACCEPTED, true).apply();
    }

    static File getLogFile() {
        return new File(TermuxConstants.TERMUX_HOME_DIR_PATH, ".claudedroid/install.log");
    }

    boolean isRunning() {
        return mState == State.RUNNING;
    }

    /**
     * The visible install screen, or null when it is not visible. While there is no listener,
     * the end of the installation is reported with a notification.
     */
    void setListener(@Nullable Listener listener) {
        mListener = listener;
        if (listener == null || mContext == null) return;
        listener.onProgress((int) mPercent, currentLabel());
        if (mState == State.SUCCESS) listener.onFinished(true, null);
        else if (mState == State.FAILED) listener.onFinished(false, mErrorDetail);
    }

    /** Starts the installation unless it is already running. Call on the main thread. */
    void start(Activity activity) {
        if (mState == State.RUNNING) return;
        if (!isAccepted(activity)) return; // only after the user chose it in the setup
        mContext = activity.getApplicationContext();
        mState = State.RUNNING;
        mPercent = 0;
        mDownloading = false;
        mErrorDetail = null;
        mNotifiedPercent = -1;
        setStep(0, BOOTSTRAP_END, R.string.claudedroid_step_bootstrap);
        ClaudedroidNotifications.cancelStatus(mContext);
        ClaudedroidInstallService.start(mContext);
        mHandler.post(mTicker);

        TermuxInstaller.sProgressListener = percent -> mHandler.post(() ->
            mPercent = Math.max(mPercent, percent * BOOTSTRAP_END / 100f));
        // A failed base system ends the installation with the Retry button (it never calls back).
        TermuxInstaller.sFailureListener = message -> mHandler.post(() -> {
            TermuxInstaller.sProgressListener = null;
            TermuxInstaller.sFailureListener = null;
            if (mState != State.RUNNING) return;
            String firstLine = message.trim().split("\n", 2)[0];
            finish(false, firstLine.length() > 300 ? firstLine.substring(0, 300) + "…" : firstLine);
        });
        TermuxInstaller.setupBootstrapIfNeeded(activity, () -> {
            TermuxInstaller.sProgressListener = null;
            TermuxInstaller.sFailureListener = null;
            mPercent = Math.max(mPercent, BOOTSTRAP_END);
            new Thread(this::runInstallScript, "claudedroid-install").start();
        });
    }

    private void setStep(int floor, int ceiling, int labelRes) {
        mStepCeiling = ceiling;
        mLabelRes = labelRes;
        mPercent = Math.max(mPercent, floor);
    }

    private String currentLabel() {
        if (!mDownloading) return ClaudedroidLocale.getString(mContext, mLabelRes);
        return ClaudedroidLocale.getString(mContext, R.string.claudedroid_step_download_mb,
            (int) (downloadedBytes() / (1024 * 1024)), (int) (DOWNLOAD_SIZE / (1024 * 1024)));
    }

    /** Every half second: slow creep inside the step, or real progress while downloading. */
    private final Runnable mTicker = new Runnable() {
        @Override
        public void run() {
            if (mState != State.RUNNING) return;
            if (mDownloading) {
                float fraction = Math.min(1f, downloadedBytes() / (float) DOWNLOAD_SIZE);
                mPercent = Math.max(mPercent, DOWNLOAD_START + fraction * (DOWNLOAD_END - DOWNLOAD_START));
            } else {
                float limit = mStepCeiling - 0.5f;
                if (mPercent < limit) mPercent += (limit - mPercent) * 0.015f;
            }
            publishProgress();
            mHandler.postDelayed(this, 500);
        }
    };

    private void publishProgress() {
        int percent = (int) mPercent;
        String label = currentLabel();
        if (mListener != null) mListener.onProgress(percent, label);
        // The notification only changes when something visible changes, to avoid spamming the system.
        if (percent != mNotifiedPercent || !label.equals(mNotifiedLabel)) {
            mNotifiedPercent = percent;
            mNotifiedLabel = label;
            ClaudedroidNotifications.updateProgress(mContext, percent, label);
        }
    }

    /** Size of the binary the installer is downloading (versions/*.tmp). */
    private static long downloadedBytes() {
        File[] files = new File(TermuxConstants.TERMUX_HOME_DIR_PATH, ".local/share/claude/versions").listFiles();
        long size = 0;
        if (files != null)
            for (File file : files)
                if (file.getName().endsWith(".tmp")) size = Math.max(size, file.length());
        return size;
    }

    private void onOutputLine(String line) {
        for (int i = 0; i < STEPS.length; i++) {
            if (!line.contains((String) STEPS[i][0])) continue;
            int floor = (int) STEPS[i][1];
            int ceiling = i + 1 < STEPS.length ? (int) STEPS[i + 1][1] : 100;
            int labelRes = (int) STEPS[i][2];
            mHandler.post(() -> {
                mDownloading = floor == DOWNLOAD_START;
                setStep(floor, ceiling, labelRes);
            });
            return;
        }
    }

    private void runInstallScript() {
        File logFile = getLogFile();
        //noinspection ResultOfMethodCallIgnored
        logFile.getParentFile().mkdirs();
        String lastLine = null;
        int exitCode;

        try (Writer log = new FileWriter(logFile, false)) {
            Process process = ClaudedroidProcess.startBash(mContext, true,
                ClaudedroidSetup.getInstallScript().getAbsolutePath());
            process.getOutputStream().close();
            try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    line = line.replaceAll("\u001B\\[[0-9;]*[A-Za-z]", ""); // strip colors
                    log.write(line + "\n");
                    log.flush();
                    if (!line.trim().isEmpty()) lastLine = line.trim();
                    onOutputLine(line);
                }
            }
            exitCode = process.waitFor();
        } catch (Exception e) {
            Logger.logStackTraceWithMessage(LOG_TAG, "Claude Code installation failed", e);
            exitCode = -1;
            lastLine = e.getMessage();
        }

        final boolean success = exitCode == 0 && isInstalled();
        final String detail = success ? null : lastLine;
        mHandler.post(() -> finish(success, detail));
    }

    private void finish(boolean success, @Nullable String detail) {
        mState = success ? State.SUCCESS : State.FAILED;
        mDownloading = false;
        mErrorDetail = detail;
        if (success) {
            mPercent = 100;
            mLabelRes = R.string.claudedroid_step_done;
        }
        ClaudedroidInstallService.stop(mContext);
        if (mListener != null) {
            mListener.onProgress((int) mPercent, currentLabel());
            mListener.onFinished(success, detail);
        } else {
            ClaudedroidNotifications.notifyFinished(mContext, success);
        }
    }
}
