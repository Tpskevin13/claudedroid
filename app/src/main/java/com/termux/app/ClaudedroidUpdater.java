package com.termux.app;

import android.app.Activity;
import android.app.job.JobInfo;
import android.app.job.JobScheduler;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;

import androidx.annotation.Nullable;
import androidx.core.content.FileProvider;

import com.termux.BuildConfig;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Updates Claudedroid from Settings without opening GitHub: reads the latest release, downloads
 * its APK, checks it against the SHA-256 GitHub publishes and opens Android's installer (the new
 * APK has the same signature, so Android installs it over this one and keeps the data).
 */
final class ClaudedroidUpdater {

    private static final String LATEST_URL = "https://api.github.com/repos/Tpskevin13/claudedroid/releases/latest";

    /** The latest release on GitHub. */
    static final class Release {
        final String tag;
        @Nullable final String apkUrl;
        final long size;
        /** Lowercase hex, or "" when GitHub gave none. */
        final String sha256;
        /** Release notes (Markdown). */
        final String notes;

        Release(String tag, @Nullable String apkUrl, long size, String sha256, String notes) {
            this.tag = tag;
            this.apkUrl = apkUrl;
            this.size = size;
            this.sha256 = sha256;
            this.notes = notes;
        }
    }

    interface Progress {
        /** 0-100, or -1 when the size is not known. On the main thread. */
        void onProgress(int percent);
    }

    interface Done {
        /** The checked APK, or null with the reason. On the main thread. */
        void onDone(@Nullable File apk, @Nullable String error);
    }

    private ClaudedroidUpdater() {}

    /** Not on the main thread. Null without network. */
    @Nullable
    static Release fetchLatest() {
        if (!BuildConfig.SELF_UPDATE) return null; // F-Droid build: F-Droid updates the app
        try {
            HttpURLConnection connection = (HttpURLConnection) new URL(LATEST_URL).openConnection();
            connection.setConnectTimeout(10_000);
            connection.setReadTimeout(10_000);
            connection.setRequestProperty("Accept", "application/vnd.github+json");
            try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(connection.getInputStream(), StandardCharsets.UTF_8))) {
                StringBuilder body = new StringBuilder();
                String line;
                while ((line = reader.readLine()) != null) body.append(line).append('\n');
                JSONObject release = new JSONObject(body.toString());
                String url = null, sha = "";
                long size = 0;
                JSONArray assets = release.optJSONArray("assets");
                for (int i = 0; assets != null && i < assets.length(); i++) {
                    JSONObject asset = assets.optJSONObject(i);
                    if (asset == null || !asset.optString("name").endsWith(".apk")) continue;
                    url = asset.optString("browser_download_url", null);
                    size = asset.optLong("size");
                    String digest = asset.optString("digest");
                    if (digest.startsWith("sha256:")) sha = digest.substring(7).toLowerCase(java.util.Locale.ROOT);
                    break;
                }
                return new Release(release.optString("tag_name"), url, size, sha, release.optString("body"));
            } finally {
                connection.disconnect();
            }
        } catch (Exception e) {
            return null;
        }
    }

    /** Downloads the APK to the cache and checks its SHA-256, in the background, until cancelled is set. */
    static void download(Context context, Release release, AtomicBoolean cancelled, Progress progress, Done done) {
        Handler main = new Handler(Looper.getMainLooper());
        Context app = context.getApplicationContext();
        new Thread(() -> {
            File apk = null;
            String error = null;
            try {
                apk = downloadNow(app, release, percent -> main.post(() -> progress.onProgress(percent)), cancelled);
            } catch (Exception e) {
                error = e.getMessage() == null ? e.toString() : e.getMessage();
            }
            final File result = apk;
            final String reason = error;
            main.post(() -> done.onDone(result, reason));
        }, "claudedroid-update").start();
    }

    /** Only one download at a time (Settings and the automatic update share the file). */
    private static final Object DOWNLOAD_LOCK = new Object();

    /**
     * Downloads the APK and checks it, on this thread. It is written to a ".part" file first and
     * renamed only once its SHA-256 matches, so an interrupted download is never taken for a
     * finished one. The progress (0-100, -1 if unknown) is reported on this thread.
     */
    static File downloadNow(Context context, Release release, @Nullable Progress progress,
                            @Nullable AtomicBoolean cancelled) throws Exception {
        synchronized (DOWNLOAD_LOCK) {
            File directory = directory(context);
            File apk = new File(directory, "claudedroid-" + release.tag + ".apk");
            if (apk.isFile()) return apk; // already downloaded and checked
            File part = new File(directory, apk.getName() + ".part");
            try {
                if (release.apkUrl == null) throw new Exception("no APK in " + release.tag);
                // Without GitHub's hash there is nothing to check it against: not installed.
                if (release.sha256.isEmpty()) throw new Exception("GitHub gave no SHA-256 for " + release.tag);
                // Older downloads are no longer needed.
                File[] old = directory.listFiles();
                if (old != null) for (File file : old) //noinspection ResultOfMethodCallIgnored
                    file.delete();
                //noinspection ResultOfMethodCallIgnored
                directory.mkdirs();

                HttpURLConnection connection = (HttpURLConnection) new URL(release.apkUrl).openConnection();
                connection.setConnectTimeout(15_000);
                connection.setReadTimeout(30_000);
                MessageDigest digest = MessageDigest.getInstance("SHA-256");
                try (InputStream in = connection.getInputStream(); OutputStream out = new FileOutputStream(part)) {
                    long total = connection.getContentLength() > 0 ? connection.getContentLength() : release.size;
                    byte[] buffer = new byte[64 * 1024];
                    long read = 0;
                    int lastPercent = -2, count;
                    while ((count = in.read(buffer)) != -1) {
                        if (cancelled != null && cancelled.get()) throw new Exception("cancelled");
                        out.write(buffer, 0, count);
                        digest.update(buffer, 0, count);
                        read += count;
                        int percent = total > 0 ? (int) (read * 100 / total) : -1;
                        if (percent != lastPercent && progress != null) progress.onProgress(percent);
                        lastPercent = percent;
                    }
                } finally {
                    connection.disconnect();
                }

                // The file must be exactly the one GitHub published.
                StringBuilder hex = new StringBuilder();
                for (byte b : digest.digest()) hex.append(String.format("%02x", b));
                if (!release.sha256.equals(hex.toString())) throw new Exception("SHA-256 does not match");
                if (!part.renameTo(apk)) throw new Exception("could not save " + apk.getName());
                return apk;
            } catch (Exception e) {
                //noinspection ResultOfMethodCallIgnored
                part.delete();
                throw e;
            }
        }
    }

    private static File directory(Context context) {
        return new File(context.getCacheDir(), "updates");
    }

    /**
     * A finished download of a version newer than this one, or null. Downloads of this version
     * or older ones (already installed) are deleted.
     */
    @Nullable
    static File downloaded(Context context) {
        File[] files = directory(context).listFiles();
        if (files == null) return null;
        File newest = null;
        for (File file : files) {
            String name = file.getName();
            String tag = name.startsWith("claudedroid-") && name.endsWith(".apk")
                ? name.substring("claudedroid-".length(), name.length() - ".apk".length()) : null;
            if (tag != null && isNewer(tag, BuildConfig.VERSION_NAME)) newest = file;
            else if (tag != null) //noinspection ResultOfMethodCallIgnored
                file.delete();
        }
        return newest;
    }

    /** True when the release tag (v2.7, 2.7.1...) is a newer version than current. */
    static boolean isNewer(String tag, String current) {
        String[] a = tag.replaceAll("[^0-9.]", "").split("\\.");
        String[] b = current.replaceAll("[^0-9.]", "").split("\\.");
        for (int i = 0; i < Math.max(a.length, b.length); i++) {
            int x = number(i < a.length ? a[i] : "");
            int y = number(i < b.length ? b[i] : "");
            if (x != y) return x > y;
        }
        return false;
    }

    private static int number(String part) {
        try {
            return part.isEmpty() ? 0 : Integer.parseInt(part);
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    // ---------------------------------------------------------------- automatic updates

    private static final String PREFS = "claudedroid_options";
    private static final String KEY_AUTO = "auto_update";
    private static final int JOB_PERIODIC = 1801, JOB_NOW = 1802;
    /** The same version is notified again after this time. */
    private static final long SAY_AGAIN_MS = 5L * 24 * 60 * 60 * 1000;

    /** Off when the app is installed: the user turns it on in Settings. */
    static boolean isAuto(Context context) {
        if (!BuildConfig.SELF_UPDATE) return false;
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_AUTO, false);
    }

    static void setAuto(Context context, boolean on) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY_AUTO, on).apply();
        JobScheduler jobs = (JobScheduler) context.getSystemService(Context.JOB_SCHEDULER_SERVICE);
        if (jobs == null) return;
        if (!on) {
            jobs.cancel(JOB_PERIODIC);
            jobs.cancel(JOB_NOW);
            return;
        }
        schedule(context);
        context.getSharedPreferences("claudedroid_updates", Context.MODE_PRIVATE).edit().clear().apply();
        // A first look now (as soon as there is Wi-Fi), not in 12 hours.
        jobs.schedule(new JobInfo.Builder(JOB_NOW, new ComponentName(context, ClaudedroidUpdateJob.class))
            .setRequiredNetworkType(JobInfo.NETWORK_TYPE_UNMETERED)
            .build());
    }

    /**
     * Makes sure the periodic look for updates is scheduled when they are on (call when the app
     * opens: an app update or a restore can leave the setting on without the job).
     */
    static void schedule(Context context) {
        if (!isAuto(context)) return;
        JobScheduler jobs = (JobScheduler) context.getSystemService(Context.JOB_SCHEDULER_SERVICE);
        if (jobs == null) return;
        for (JobInfo job : jobs.getAllPendingJobs()) if (job.getId() == JOB_PERIODIC) return;
        // Every 12 hours, only on Wi-Fi (the APK is about 37 MB), also after a restart.
        jobs.schedule(new JobInfo.Builder(JOB_PERIODIC, new ComponentName(context, ClaudedroidUpdateJob.class))
            .setRequiredNetworkType(JobInfo.NETWORK_TYPE_UNMETERED)
            .setPeriodic(12 * 60 * 60 * 1000L)
            .setPersisted(true)
            .build());
    }

    /**
     * The automatic update, on a background thread: if GitHub has a newer version, downloads and
     * checks it, then a notification offers to install it (Android always asks the user to
     * confirm an install). True when it should be tried again later.
     */
    static boolean runAuto(Context context) {
        if (!isAuto(context)) return false;
        Release release = fetchLatest();
        if (release == null) return true; // no answer: try again later
        if (release.tag.isEmpty() || !isNewer(release.tag, BuildConfig.VERSION_NAME)) return false;
        // Said already, and maybe dismissed: not twice a day.
        android.content.SharedPreferences said = context.getSharedPreferences("claudedroid_updates", Context.MODE_PRIVATE);
        long now = System.currentTimeMillis();
        if (release.tag.equals(said.getString("tag", "")) && Math.abs(now - said.getLong("time", 0)) < SAY_AGAIN_MS) return false;
        try {
            File apk = downloadNow(context, release, null, null);
            ClaudedroidNotifications.notifyUpdateReady(context, release.tag, apk);
            said.edit().putString("tag", release.tag).putLong("time", now).apply();
            return false;
        } catch (Exception e) {
            return true;
        }
    }

    /** Android asks once to let Claudedroid install apps (Android 8+). */
    static boolean canInstall(Context context) {
        return Build.VERSION.SDK_INT < Build.VERSION_CODES.O || context.getPackageManager().canRequestPackageInstalls();
    }

    static void askInstallPermission(Activity activity) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O)
            activity.startActivity(new Intent(android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:" + activity.getPackageName())));
    }

    /** Opens Android's installer with the downloaded APK. */
    static void install(Activity activity, File apk) {
        Uri uri = FileProvider.getUriForFile(activity, activity.getPackageName() + ".claudedroid.camera", apk);
        activity.startActivity(new Intent(Intent.ACTION_VIEW)
            .setDataAndType(uri, "application/vnd.android.package-archive")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION));
    }
}
