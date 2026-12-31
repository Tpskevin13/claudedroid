package com.termux.app;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;

import androidx.annotation.Nullable;

import com.termux.R;
import com.termux.shared.logger.Logger;
import com.termux.shared.termux.TermuxConstants;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileWriter;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.Writer;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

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
        /** The user cancelled it (here or from the notification): the app goes on without Claude Code. */
        void onCancelled();
    }

    private enum State { IDLE, RUNNING, SUCCESS, FAILED }

    private static final String LOG_TAG = "ClaudedroidInstaller";

    private static final int BOOTSTRAP_END = 12;
    private static final int DOWNLOAD_START = 55;
    private static final int DOWNLOAD_END = 88;
    /** Approximate size of the Claude Code binary, while the real one is not known: it grows with the versions. */
    private static final long DOWNLOAD_SIZE = 335L * 1024 * 1024;
    /** What the installer prints when it starts to download it. */
    private static final Pattern DOWNLOADING = Pattern.compile("downloading (\\d[\\w.-]*) linux-arm64 binary");

    /** Text printed by the installer → percent when that step starts, and its label. */
    private static final Object[][] STEPS = {
        {"[claudedroid] downloading the installer", 12, R.string.claudedroid_step_installer},
        {"refreshing the launcher", 60, R.string.claudedroid_step_test}, // Claude Code was already installed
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

    /** The installer in assets/install-claude.sh. An older one is renewed: see {@link #isOutdated}. */
    static final String INSTALLER_VERSION = "3.1.0";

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
    /** Claude Code was already there: only what is around it is renewed. */
    private boolean mRenewing;
    /** Of the version that is being downloaded. */
    private volatile long mDownloadSize = DOWNLOAD_SIZE;
    private String mErrorDetail;
    private int mNotifiedPercent = -1;
    private String mNotifiedLabel;

    /** The base system is being extracted: that part is not cancelled, the terminal needs it. */
    private volatile boolean mBootstrapping;
    /** Ends a cancelled installer; the next one (and apt) wait for it. */
    @Nullable private volatile Thread mStopping;
    /** Goes up with every run and every cancel: what an older run reports is ignored. Guarded by this. */
    private int mGeneration;
    /** The running installer. Guarded by this. */
    @Nullable private Process mProcess;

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
    private static final String KEY_SKIPPED = "skipped";
    /** The {@link #INSTALLER_VERSION} that was already offered. */
    private static final String KEY_OFFERED = "offered";

    /**
     * Claude Code was installed by an older installer. Updating Claude Code does not renew what the
     * installer puts around it, and with the one before 3.1.0 Claude cannot search in the files.
     */
    static boolean isOutdated() {
        if (!isInstalled()) return false;
        String version = ClaudedroidTheme.readFile(new File(TermuxConstants.TERMUX_HOME_DIR_PATH, ".local/share/claude/.cca-version"));
        return version == null || version.trim().isEmpty() || ClaudedroidUpdater.isNewer(INSTALLER_VERSION, version.trim());
    }

    /** Offers, once, to renew an older installation. Returns whether there was something to offer. */
    static boolean offerRenewal(Activity activity) {
        SharedPreferences prefs = activity.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        if (!isOutdated() || get().isRunning() || INSTALLER_VERSION.equals(prefs.getString(KEY_OFFERED, null))) return false;
        prefs.edit().putString(KEY_OFFERED, INSTALLER_VERSION).apply();
        new AlertDialog.Builder(activity)
            .setTitle(R.string.claudedroid_renew_title)
            .setMessage(R.string.claudedroid_renew_text)
            .setPositiveButton(R.string.claudedroid_renew_button, (dialog, which) -> {
                get().start(activity); // before: the screen goes straight to the chat when nothing is being installed
                activity.startActivity(new Intent(activity, ClaudedroidInstallActivity.class)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK));
            })
            .setNegativeButton(R.string.claudedroid_setup_install_no, null)
            .show();
        return true;
    }

    /**
     * The user chose to install Claude Code in the setup (it is downloaded from the internet and is
     * not free software, so nothing is downloaded before that choice). True once it is installed.
     */
    static boolean isAccepted(Context context) {
        return isInstalled() || context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_ACCEPTED, false);
    }

    static void setAccepted(Context context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putBoolean(KEY_ACCEPTED, true).putBoolean(KEY_SKIPPED, false).apply();
    }

    /**
     * The user cancelled the installation or chose "Not now": the app is used without Claude Code,
     * and it is not downloaded again until they ask for it ({@link #setAccepted}).
     */
    static boolean isSkipped(Context context) {
        return !isInstalled() && context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_SKIPPED, false);
    }

    /** Goes on without Claude Code. The base system is still prepared: the terminal and the tools need it. */
    static void skip(Activity activity) {
        setSkipped(activity);
        get().prepareBase(activity);
    }

    private static void setSkipped(Context context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY_SKIPPED, true).apply();
    }

    /** Something needs Claude Code and it is not installed: says so and offers to install it. */
    static void askInstall(Activity activity) {
        StringBuilder message = new StringBuilder(activity.getString(R.string.claudedroid_not_installed_text));
        for (ClaudedroidReady.Line line : ClaudedroidReady.check(activity))
            if (line.state != ClaudedroidReady.State.OK) message.append("\n\n• ").append(line.text);
        new AlertDialog.Builder(activity)
            .setTitle(R.string.claudedroid_not_installed)
            .setMessage(message)
            .setPositiveButton(R.string.claudedroid_setup_install_yes, (dialog, which) -> {
                setAccepted(activity);
                activity.startActivity(new Intent(activity, ClaudedroidInstallActivity.class)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK));
            })
            .setNegativeButton(R.string.claudedroid_chat_cancel, null)
            .show();
    }

    /** Waits for the base system and for a cancelled installation to end, before using apt. Not on the main thread. */
    static void awaitIdle() {
        ClaudedroidInstaller installer = get();
        long deadline = System.currentTimeMillis() + 180_000;
        try {
            while (installer.mBootstrapping && System.currentTimeMillis() < deadline) Thread.sleep(200);
            Thread stopping = installer.mStopping;
            if (stopping != null) stopping.join(120_000);
        } catch (InterruptedException ignored) {}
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
        if (!isAccepted(activity) || isSkipped(activity)) return; // only after the user chose it in the setup
        mContext = activity.getApplicationContext();
        mState = State.RUNNING;
        mPercent = 0;
        mDownloading = false;
        mRenewing = isInstalled();
        mErrorDetail = null;
        //noinspection ResultOfMethodCallIgnored
        getLogFile().delete(); // what an earlier try wrote does not explain this one
        mNotifiedPercent = -1;
        setStep(0, BOOTSTRAP_END, R.string.claudedroid_step_bootstrap);
        ClaudedroidNotifications.cancelStatus(mContext);
        ClaudedroidInstallService.start(mContext);
        mHandler.removeCallbacks(mTicker); // a run cancelled a moment ago
        mHandler.post(mTicker);
        bootstrap(activity);
    }

    /** Extracts the base system if it is not there, without installing Claude Code. Call on the main thread. */
    void prepareBase(Activity activity) {
        if (mState != State.RUNNING && !new File(TermuxConstants.TERMUX_BIN_PREFIX_DIR_PATH, "bash").exists()) bootstrap(activity);
    }

    /** The base system, then the installer (unless it was cancelled meanwhile, or never asked for). */
    private void bootstrap(Activity activity) {
        if (mBootstrapping) return; // goes on with the installer when it ends
        mBootstrapping = true;
        TermuxInstaller.sProgressListener = percent -> mHandler.post(() -> {
            if (mState == State.RUNNING) mPercent = Math.max(mPercent, percent * BOOTSTRAP_END / 100f);
        });
        // A failed base system ends the installation with the Retry button (it never calls back).
        TermuxInstaller.sFailureListener = message -> mHandler.post(() -> {
            TermuxInstaller.sProgressListener = null;
            TermuxInstaller.sFailureListener = null;
            mBootstrapping = false;
            if (mState != State.RUNNING) return;
            String firstLine = message.trim().split("\n", 2)[0];
            finish(false, firstLine.length() > 300 ? firstLine.substring(0, 300) + "…" : firstLine);
        });
        TermuxInstaller.setupBootstrapIfNeeded(activity, () -> {
            TermuxInstaller.sProgressListener = null;
            TermuxInstaller.sFailureListener = null;
            mBootstrapping = false;
            if (mState != State.RUNNING) return; // cancelled, or only the base system was wanted
            mPercent = Math.max(mPercent, BOOTSTRAP_END);
            final int generation;
            synchronized (this) { generation = ++mGeneration; }
            new Thread(() -> runInstallScript(generation), "claudedroid-install").start();
        });
    }

    /** Stops the installation and goes on without Claude Code. Call on the main thread. */
    void cancel() {
        if (mState != State.RUNNING) return;
        Process process;
        synchronized (this) {
            mGeneration++;
            process = mProcess;
            mProcess = null;
        }
        mState = State.IDLE;
        mDownloading = false;
        mHandler.removeCallbacks(mTicker);
        setSkipped(mContext);
        if (process != null) stopAndClean(process);
        ClaudedroidInstallService.stop(mContext);
        if (mListener != null) mListener.onCancelled();
    }

    /** Ends the installer, deletes the half downloaded file and leaves the packages in order. */
    private void stopAndClean(Process process) {
        Thread thread = new Thread(() -> {
            try {
                ClaudedroidProcess.terminate(process, 1).join();
                File[] files = getVersionsDirectory().listFiles();
                if (files != null)
                    for (File file : files)
                        if (file.getName().endsWith(".tmp") && !file.delete()) Logger.logError(LOG_TAG, "Could not delete " + file);
                // apt may have been cut in the middle: without this it refuses to install anything else.
                Process repair = ClaudedroidProcess.startBash(mContext, true, "-c",
                    "exec dpkg --force-confnew --configure -a >/dev/null 2>&1");
                repair.getOutputStream().close();
                repair.waitFor();
            } catch (Exception e) {
                Logger.logStackTraceWithMessage(LOG_TAG, "Could not clean up the cancelled installation", e);
            }
        }, "claudedroid-install-stop");
        mStopping = thread;
        thread.start();
    }

    private static File getVersionsDirectory() {
        return new File(TermuxConstants.TERMUX_HOME_DIR_PATH, ".local/share/claude/versions");
    }

    private void setStep(int floor, int ceiling, int labelRes) {
        mStepCeiling = ceiling;
        mLabelRes = labelRes;
        mPercent = Math.max(mPercent, floor);
    }

    private String currentLabel() {
        if (!mDownloading) return ClaudedroidLocale.getString(mContext, mLabelRes);
        long downloaded = downloadedBytes(); // if the real size is not known: never "250 of 233 MB"
        return ClaudedroidLocale.getString(mContext, R.string.claudedroid_step_download_mb,
            (int) (downloaded / (1024 * 1024)), (int) (Math.max(downloaded, mDownloadSize) / (1024 * 1024)));
    }

    /** Every half second: slow creep inside the step, or real progress while downloading. */
    private final Runnable mTicker = new Runnable() {
        @Override
        public void run() {
            if (mState != State.RUNNING) return;
            if (mDownloading) {
                float fraction = Math.min(1f, downloadedBytes() / (float) mDownloadSize);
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
        File[] files = getVersionsDirectory().listFiles();
        long size = 0;
        if (files != null)
            for (File file : files)
                if (file.getName().endsWith(".tmp")) size = Math.max(size, file.length());
        return size;
    }

    /** The version in a line of the installer, or null when it is not the one that starts the download. */
    @Nullable
    static String downloadedVersion(String line) {
        Matcher matcher = DOWNLOADING.matcher(line);
        return matcher.find() ? matcher.group(1) : null;
    }

    /** The size of the binary in the list that Anthropic publishes with each version. */
    static long binarySize(String manifest) throws JSONException {
        return new JSONObject(manifest).getJSONObject("platforms").getJSONObject("linux-arm64").getLong("size");
    }

    /** Asks for the real size, on its own thread. Without it the progress goes on with the approximate one. */
    private void askSize(String version) {
        new Thread(() -> {
            HttpURLConnection connection = null;
            try {
                connection = (HttpURLConnection) new URL("https://downloads.claude.ai/claude-code-releases/" + version + "/manifest.json").openConnection();
                connection.setConnectTimeout(15_000);
                connection.setReadTimeout(15_000);
                StringBuilder manifest = new StringBuilder();
                try (BufferedReader reader = new BufferedReader(new InputStreamReader(connection.getInputStream(), StandardCharsets.UTF_8))) {
                    for (String line; (line = reader.readLine()) != null; ) manifest.append(line);
                }
                long size = binarySize(manifest.toString());
                if (size > 0) mDownloadSize = size;
            } catch (IOException | JSONException e) {
                Logger.logStackTraceWithMessage(LOG_TAG, "The size of Claude Code is not known", e);
            } finally {
                if (connection != null) connection.disconnect();
            }
        }, "claudedroid-install-size").start();
    }

    private void onOutputLine(String line, int generation) {
        String version = downloadedVersion(line);
        if (version != null) askSize(version);
        for (int i = 0; i < STEPS.length; i++) {
            if (!line.contains((String) STEPS[i][0])) continue;
            int floor = (int) STEPS[i][1];
            int ceiling = i + 1 < STEPS.length ? (int) STEPS[i + 1][1] : 100;
            int labelRes = (int) STEPS[i][2];
            mHandler.post(() -> {
                if (!isCurrent(generation)) return;
                mDownloading = floor == DOWNLOAD_START;
                setStep(floor, ceiling, labelRes);
            });
            return;
        }
    }

    private synchronized boolean isCurrent(int generation) {
        return generation == mGeneration;
    }

    private void runInstallScript(int generation) {
        awaitIdle(); // the one cancelled before
        // One left from before Android closed the app would download the same file.
        ClaudedroidProcess.killOrphans(getInstallScript());
        if (!isCurrent(generation)) return;
        File logFile = getLogFile();
        //noinspection ResultOfMethodCallIgnored
        logFile.getParentFile().mkdirs();
        String lastLine = null;
        int exitCode;

        try (Writer log = new FileWriter(logFile, false)) {
            Process process = ClaudedroidProcess.startBash(mContext, true,
                getInstallScript());
            synchronized (this) {
                if (generation != mGeneration) { // cancelled while it was starting
                    stopAndClean(process);
                    return;
                }
                mProcess = process;
            }
            process.getOutputStream().close();
            try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    line = line.replaceAll("\u001B\\[[0-9;]*[A-Za-z]", ""); // strip colors
                    log.write(line + "\n");
                    log.flush();
                    if (!line.trim().isEmpty()) lastLine = line.trim();
                    onOutputLine(line, generation);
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
        mHandler.post(() -> {
            synchronized (this) {
                if (generation != mGeneration) return; // cancelled
                mProcess = null;
            }
            finish(success, detail);
        });
    }

    private static String getInstallScript() {
        return ClaudedroidSetup.getInstallScript().getAbsolutePath();
    }

    private void finish(boolean success, @Nullable String detail) {
        mState = success ? State.SUCCESS : State.FAILED;
        mDownloading = false;
        mErrorDetail = detail;
        if (success) {
            mPercent = 100;
            mLabelRes = R.string.claudedroid_step_done;
            if (mRenewing) ClaudedroidChat.restart(); // the one that is open started with the old one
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
