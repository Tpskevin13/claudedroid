package com.termux.app;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;

import androidx.annotation.Nullable;
import androidx.core.content.FileProvider;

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
                    if (digest.startsWith("sha256:")) sha = digest.substring(7).toLowerCase();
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

    /** Downloads the APK to the cache and checks its SHA-256. */
    static void download(Context context, Release release, Progress progress, Done done) {
        Handler main = new Handler(Looper.getMainLooper());
        Context app = context.getApplicationContext();
        new Thread(() -> {
            File directory = new File(app.getCacheDir(), "updates");
            File apk = new File(directory, "claudedroid-" + release.tag + ".apk");
            String error = null;
            try {
                if (release.apkUrl == null) throw new Exception("no APK in " + release.tag);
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
                try (InputStream in = connection.getInputStream(); OutputStream out = new FileOutputStream(apk)) {
                    long total = connection.getContentLength() > 0 ? connection.getContentLength() : release.size;
                    byte[] buffer = new byte[64 * 1024];
                    long read = 0;
                    int lastPercent = -2, count;
                    while ((count = in.read(buffer)) != -1) {
                        out.write(buffer, 0, count);
                        digest.update(buffer, 0, count);
                        read += count;
                        int percent = total > 0 ? (int) (read * 100 / total) : -1;
                        if (percent != lastPercent) {
                            lastPercent = percent;
                            main.post(() -> progress.onProgress(percent));
                        }
                    }
                } finally {
                    connection.disconnect();
                }

                // The file must be exactly the one GitHub published.
                StringBuilder hex = new StringBuilder();
                for (byte b : digest.digest()) hex.append(String.format("%02x", b));
                // Without GitHub's hash there is nothing to check it against: not installed.
                if (release.sha256.isEmpty()) throw new Exception("GitHub gave no SHA-256 for " + release.tag);
                if (!release.sha256.equals(hex.toString())) throw new Exception("SHA-256 does not match");
            } catch (Exception e) {
                error = e.getMessage() == null ? e.toString() : e.getMessage();
                //noinspection ResultOfMethodCallIgnored
                apk.delete();
            }
            final String reason = error;
            main.post(() -> done.onDone(reason == null ? apk : null, reason));
        }, "claudedroid-update").start();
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
