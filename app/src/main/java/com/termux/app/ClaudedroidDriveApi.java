package com.termux.app;

import androidx.annotation.Nullable;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.RandomAccessFile;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * Claudedroid: what the app needs of Google Drive (its REST API, version 3), only in the hidden
 * folder Drive has for each app ("appDataFolder"). Uploads and downloads go on where they were
 * after a cut. Everything here is slow: not on the main thread.
 */
final class ClaudedroidDriveApi {

    /** Why something could not be done; each one has its message for the user in ClaudedroidDrive. */
    enum Reason { OFFLINE, BUSY, SIGN_IN, NOT_REGISTERED, FULL, PHONE_FULL, NO_WIFI, CANCELLED, DAMAGED, WORKING, OTHER }

    static final class DriveException extends IOException {
        final Reason reason;

        DriveException(Reason reason, String detail) {
            super(detail);
            this.reason = reason;
        }
    }

    /** The permission to use the user's Drive. */
    interface Tokens {
        String get() throws IOException;

        /** Drive does not take this one any more. */
        void forget(String token);
    }

    /** A file in the hidden folder, with what the app wrote about it. */
    static final class Entry {
        final String id;
        final long bytes;
        /** Of its content, to know that it arrived well ("": Drive did not say). */
        final String md5;
        final JSONObject about;

        Entry(String id, long bytes, String md5, JSONObject about) {
            this.id = id;
            this.bytes = bytes;
            this.md5 = md5;
            this.about = about;
        }
    }

    private interface Request<T> {
        T send(String token) throws IOException, JSONException;
    }

    /** Uploads go in parts of this size (a multiple of 256 KB): after a cut only the last one is lost. */
    static int sPart = 8 * 1024 * 1024;
    /** Tests use a server of their own, without waiting. */
    static String sServer = "https://www.googleapis.com";
    static long sFirstPause = 1000;
    /** Failures in a row before giving up: about a minute and a half. */
    private static final int RETRIES = 6;

    private final Tokens mTokens;

    ClaudedroidDriveApi(Tokens tokens) {
        mTokens = tokens;
    }

    /** Everything the app has in Drive, newest first. */
    List<Entry> list() throws IOException {
        List<Entry> entries = new ArrayList<>();
        String next = "";
        do { // it comes in parts, and one can be empty with more after it
            String part = next.isEmpty() ? "" : "&pageToken=" + URLEncoder.encode(next, "UTF-8");
            JSONObject answer = retry(token -> answer(open("GET", sServer + "/drive/v3/files?spaces=appDataFolder&pageSize=200"
                + "&orderBy=createdTime%20desc&fields=nextPageToken,files(id,size,md5Checksum,appProperties)" + part, token)));
            JSONArray files = answer.optJSONArray("files");
            for (int i = 0; files != null && i < files.length(); i++) {
                JSONObject file = files.optJSONObject(i);
                JSONObject about = file.optJSONObject("appProperties");
                entries.add(new Entry(file.optString("id"), file.optLong("size"), file.optString("md5Checksum"), about == null ? new JSONObject() : about));
            }
            next = answer.optString("nextPageToken");
        } while (!next.isEmpty());
        return entries;
    }

    /**
     * A new file. If it does not get to the end, nothing is left in Drive.
     *
     * @param about texts, up to 124 bytes each with its name
     * @param progress also called with -1 while it waits to try again
     */
    void upload(File file, String name, JSONObject about, ClaudedroidBackup.Progress progress) throws IOException {
        long total = file.length();
        String session = retry(token -> {
            HttpURLConnection connection = open("POST", sServer + "/upload/drive/v3/files?uploadType=resumable", token);
            connection.setRequestProperty("Content-Type", "application/json; charset=UTF-8");
            connection.setRequestProperty("X-Upload-Content-Type", "application/octet-stream");
            connection.setRequestProperty("X-Upload-Content-Length", String.valueOf(total));
            byte[] body = new JSONObject().put("name", name).put("parents", new JSONArray().put("appDataFolder"))
                .put("appProperties", about).toString().getBytes(StandardCharsets.UTF_8);
            connection.setDoOutput(true);
            connection.setFixedLengthStreamingMode(body.length);
            try (OutputStream out = connection.getOutputStream()) {
                out.write(body);
            }
            check(connection);
            String location = connection.getHeaderField("Location");
            connection.disconnect();
            if (location == null) throw new DriveException(Reason.OTHER, "No address to upload to");
            return location;
        });

        long sent = 0;
        boolean ask = false; // after a cut: how much does Drive have?
        try (RandomAccessFile in = new RandomAccessFile(file, "r")) {
            for (int failures = 0; ; ) {
                progress.at(sent, total);
                HttpURLConnection connection = null;
                try {
                    // The address of the upload is its permission: it needs no token, which could end before the upload does.
                    connection = open("PUT", session, null);
                    long length = ask ? 0 : Math.min(sPart, total - sent);
                    connection.setRequestProperty("Content-Range", length == 0 ? "bytes */" + total
                        : "bytes " + sent + "-" + (sent + length - 1) + "/" + total);
                    connection.setDoOutput(true);
                    connection.setFixedLengthStreamingMode(length);
                    try (OutputStream out = connection.getOutputStream()) {
                        in.seek(sent);
                        byte[] buffer = new byte[32 * 1024];
                        for (long done = 0; done < length; ) {
                            int read = in.read(buffer, 0, (int) Math.min(buffer.length, length - done));
                            if (read < 0) throw new DriveException(Reason.OTHER, "The file changed while it was uploaded");
                            out.write(buffer, 0, read);
                            done += read;
                            progress.at(sent + done, total);
                        }
                    }
                    int code = connection.getResponseCode();
                    if (code == 200 || code == 201) return;
                    if (code != 308) check(connection);
                    String range = connection.getHeaderField("Range"); // what it has: "bytes=0-8388607"
                    long has = range == null ? 0 : Long.parseLong(range.substring(range.indexOf('-') + 1).trim()) + 1;
                    if (has > sent) failures = 0;
                    else if (!ask) throw new IOException("Drive did not keep the part"); // counted: not forever
                    sent = has;
                    ask = false;
                } catch (IOException e) {
                    pause(++failures, e, () -> progress.at(-1, total));
                    ask = true;
                } finally {
                    if (connection != null) connection.disconnect();
                }
            }
        }
    }

    /** The first bytes of a file. */
    byte[] beginning(String id, int length) throws IOException {
        return retry(token -> {
            HttpURLConnection connection = open("GET", sServer + "/drive/v3/files/" + id + "?alt=media", token);
            connection.setRequestProperty("Range", "bytes=0-" + (length - 1));
            check(connection);
            try (InputStream in = connection.getInputStream()) {
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                byte[] buffer = new byte[length];
                int read;
                while (out.size() < length && (read = in.read(buffer, 0, length - out.size())) != -1) out.write(buffer, 0, read);
                return out.toByteArray();
            } finally {
                connection.disconnect();
            }
        });
    }

    void download(Entry entry, File target, ClaudedroidBackup.Progress progress) throws IOException {
        //noinspection ResultOfMethodCallIgnored
        target.delete();
        String token = null;
        boolean renewed = false;
        for (int failures = 0; target.length() < entry.bytes; ) {
            long has = target.length();
            progress.at(has, entry.bytes);
            HttpURLConnection connection = null;
            try {
                if (token == null) token = mTokens.get();
                connection = open("GET", sServer + "/drive/v3/files/" + entry.id + "?alt=media", token);
                if (has > 0) connection.setRequestProperty("Range", "bytes=" + has + "-");
                check(connection);
                boolean rest = connection.getResponseCode() == 206;
                try (InputStream in = connection.getInputStream(); OutputStream out = new FileOutputStream(target, rest)) {
                    byte[] buffer = new byte[64 * 1024];
                    int read;
                    for (long done = rest ? has : 0; (read = in.read(buffer)) != -1; ) {
                        out.write(buffer, 0, read);
                        done += read;
                        progress.at(done, entry.bytes);
                    }
                }
                if (target.length() <= has) throw new IOException("Drive sent nothing");
                failures = 0;
                renewed = false;
            } catch (IOException e) {
                if (target.length() > has) { // it is going on, in pieces
                    failures = 0;
                    renewed = false; // a long one can see the permission end more than once
                }
                if (!renewed && isReason(e, Reason.SIGN_IN) && token != null) { // it ended in the middle
                    renewed = true;
                    mTokens.forget(token);
                    token = null;
                    continue;
                }
                pause(++failures, e, () -> progress.at(-1, entry.bytes));
            } finally {
                if (connection != null) connection.disconnect();
            }
        }
        if (!entry.md5.isEmpty() && !entry.md5.equals(md5(target))) throw new DriveException(Reason.DAMAGED, "The file did not arrive well");
    }

    private static String md5(File file) throws IOException {
        try (InputStream in = new java.io.FileInputStream(file)) {
            java.security.MessageDigest digest = java.security.MessageDigest.getInstance("MD5");
            byte[] buffer = new byte[64 * 1024];
            int read;
            while ((read = in.read(buffer)) != -1) digest.update(buffer, 0, read);
            return String.format(java.util.Locale.ROOT, "%032x", new java.math.BigInteger(1, digest.digest()));
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IOException(e);
        }
    }

    /** Deletes a file for good (what is in the hidden folder does not go to the bin). */
    void delete(String id) throws IOException {
        retry(token -> {
            HttpURLConnection connection = open("DELETE", sServer + "/drive/v3/files/" + id, token);
            if (connection.getResponseCode() != 404) check(connection); // it was deleted already
            connection.disconnect();
            return null;
        });
    }

    // ---------------------------------------------------------------- requests

    private static HttpURLConnection open(String method, String address, @Nullable String token) throws IOException {
        HttpURLConnection connection = (HttpURLConnection) new URL(address).openConnection();
        connection.setRequestMethod(method);
        connection.setConnectTimeout(20_000);
        connection.setReadTimeout(60_000);
        connection.setUseCaches(false);
        connection.setInstanceFollowRedirects(false); // 308 is "go on" here
        connection.setRequestProperty("Accept-Encoding", "identity"); // the sizes are the file's
        if (token != null) connection.setRequestProperty("Authorization", "Bearer " + token);
        return connection;
    }

    private static JSONObject answer(HttpURLConnection connection) throws IOException, JSONException {
        check(connection);
        try (InputStream in = connection.getInputStream()) {
            return new JSONObject(text(in));
        } finally {
            connection.disconnect();
        }
    }

    /** Throws what the answer means, unless it is a good one. */
    private static void check(HttpURLConnection connection) throws IOException {
        int code = connection.getResponseCode();
        if (code >= 200 && code < 300) return;
        String detail = "", why = "";
        try (InputStream in = connection.getErrorStream()) {
            JSONObject error = new JSONObject(in == null ? "" : text(in)).getJSONObject("error");
            detail = error.optString("message");
            JSONArray errors = error.optJSONArray("errors");
            if (errors != null && errors.length() > 0) why = errors.getJSONObject(0).optString("reason");
        } catch (JSONException ignored) {}
        connection.disconnect();
        Reason reason = code == 401 || why.equals("insufficientPermissions") ? Reason.SIGN_IN
            : why.equals("storageQuotaExceeded") ? Reason.FULL
            : why.equals("accessNotConfigured") ? Reason.NOT_REGISTERED // Drive is not turned on for the app
            : code == 429 || code == 408 || code >= 500 || why.toLowerCase(java.util.Locale.ROOT).contains("ratelimit") ? Reason.BUSY
            : Reason.OTHER;
        throw new DriveException(reason, detail.isEmpty() ? "HTTP " + code : detail);
    }

    private static String text(InputStream in) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buffer = new byte[8 * 1024];
        int read;
        while ((read = in.read(buffer)) != -1) out.write(buffer, 0, read);
        return out.toString("UTF-8");
    }

    /** A small request: once more with a new permission if the old one ended, and again after a cut. */
    private <T> T retry(Request<T> request) throws IOException {
        boolean renewed = false;
        for (int failures = 0; ; ) {
            String token = null;
            try {
                token = mTokens.get();
                return request.send(token);
            } catch (JSONException e) {
                throw new DriveException(Reason.OTHER, e.getMessage());
            } catch (IOException e) {
                if (!renewed && token != null && isReason(e, Reason.SIGN_IN)) {
                    renewed = true;
                    mTokens.forget(token);
                } else {
                    pause(++failures, e, () -> {});
                }
            }
        }
    }

    private interface Check {
        void now() throws IOException;
    }

    /** Waits before trying again, a bit more each time; or gives up, if waiting does not help. @param check may stop the wait. */
    private static void pause(int failures, IOException problem, Check check) throws IOException {
        if (problem instanceof DriveException && !isReason(problem, Reason.BUSY)) throw problem;
        if (failures > RETRIES)
            throw problem instanceof DriveException ? problem : new DriveException(Reason.OFFLINE, String.valueOf(problem.getMessage()));
        for (long left = sFirstPause << (failures - 1); left > 0; left -= 500) {
            check.now();
            try {
                Thread.sleep(Math.min(left, 500));
            } catch (InterruptedException e) {
                throw new DriveException(Reason.CANCELLED, "Interrupted");
            }
        }
    }

    static boolean isReason(Throwable problem, Reason reason) {
        return problem instanceof DriveException && ((DriveException) problem).reason == reason;
    }
}
