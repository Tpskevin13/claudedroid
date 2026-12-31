package com.termux.app;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.util.Base64;

import androidx.annotation.Nullable;

import com.termux.R;
import com.termux.shared.logger.Logger;
import com.termux.shared.termux.TermuxConstants;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedInputStream;
import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The web link: this chat from any browser. A small server on 127.0.0.1 serves a page and the
 * chat's API; a Cloudflare quick tunnel (cloudflared, installed from Termux's packages the first
 * time) gives it a public https address. Each start makes a new random key, which goes in the
 * link's #fragment (browsers do not send it to servers): the API answers only requests carrying
 * it, and too many wrong keys stop the link.
 */
final class ClaudedroidWebLink {

    private static final String LOG_TAG = "ClaudedroidWebLink";
    /** The tunnel's address ("api.trycloudflare.com" in its errors is not one). */
    private static final Pattern URL = Pattern.compile("https://(?!api\\.)[a-z0-9-]+(?:\\.[a-z0-9-]+)*\\.trycloudflare\\.com");
    private static final String KEY_HEADER = "x-claudedroid-key";
    private static final int MAX_BAD_KEYS = 20;
    private static final int MAX_CONNECTIONS = 24;
    private static final int MAX_BODY = 64 * 1024;
    private static final int MAX_TEXT = 20000;
    private static final int MAX_ITEMS = 150;
    private static final long POLL_MS = 25000;

    enum State { OFF, STARTING, ON, FAILED }

    private static final Handler sHandler = new Handler(Looper.getMainLooper());
    private static final AtomicInteger sBadKeys = new AtomicInteger();
    private static final AtomicInteger sConnections = new AtomicInteger();
    private static State sState = State.OFF;
    @Nullable private static ServerSocket sServer;

    /** The port this app's own server listens on, or 0 (the web view leaves it out of Claude's servers). */
    static int ownPort() {
        ServerSocket server = sServer;
        return server == null || server.isClosed() ? 0 : server.getLocalPort();
    }
    @Nullable private static Process sTunnel;
    @Nullable private static volatile String sKey;
    @Nullable private static String sUrl;
    @Nullable private static String sError;
    @Nullable private static Runnable sListener;
    @Nullable private static Thread sStopping;
    @Nullable private static String sPage;
    private static int sGeneration;

    private ClaudedroidWebLink() {}

    static State getState() { return sState; }

    @Nullable static String getError() { return sError; }

    static boolean isRunning() {
        return sState == State.STARTING || sState == State.ON;
    }

    /** The link to share, with its key, or null until the tunnel is up. */
    @Nullable static String getLink() {
        String key = sKey;
        return sUrl == null || key == null ? null : sUrl + "/#k=" + key;
    }

    /** Called on the main thread when the state changes (the chat's panel), or null. */
    static void setListener(@Nullable Runnable listener) {
        sListener = listener;
    }

    static void start(Context context) {
        if (isRunning()) return;
        Context app = context.getApplicationContext();
        ServerSocket server;
        try {
            server = new ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"));
        } catch (IOException e) {
            Logger.logStackTraceWithMessage(LOG_TAG, "Could not open the server", e);
            sError = e.getMessage();
            setState(app, State.FAILED);
            return;
        }
        String key = newKey();
        sServer = server;
        sKey = key;
        sUrl = null;
        sError = null;
        sBadKeys.set(0);
        int generation = ++sGeneration;
        Thread previous = sStopping;
        setState(app, State.STARTING);
        new Thread(() -> serve(app, server, key), "claudedroid-web").start();

        String script = "export DEBIAN_FRONTEND=noninteractive; "
            + "command -v cloudflared >/dev/null || { apt-get update && apt-get install -y cloudflared; } || exit 1; "
            + "exec cloudflared tunnel --no-autoupdate --url \"http://127.0.0.1:$1\"";
        new Thread(() -> {
            if (previous != null) {
                try { previous.join(ClaudedroidProcess.STOP_TIMEOUT_MS + 2000); } catch (InterruptedException ignored) {}
            }
            // A tunnel left from before Android closed the app leads nowhere now.
            ClaudedroidProcess.killOrphans("cloudflared tunnel --no-autoupdate");
            final Process process;
            try {
                process = ClaudedroidProcess.startBashIn(app, new File(TermuxConstants.TERMUX_HOME_DIR_PATH), true,
                    "-c", script, "bash", String.valueOf(server.getLocalPort()));
            } catch (Exception e) {
                Logger.logStackTraceWithMessage(LOG_TAG, "Could not start the tunnel", e);
                sHandler.post(() -> {
                    if (generation == sGeneration) fail(app, e.getMessage());
                });
                return;
            }
            sHandler.post(() -> {
                if (generation == sGeneration) sTunnel = process;
                else sStopping = ClaudedroidProcess.terminate(process, 1); // stopped while it was starting
            });
            read(app, process);
        }, "claudedroid-tunnel").start();
    }

    static void stop(Context context) {
        shutDown();
        sError = null;
        setState(context.getApplicationContext(), State.OFF);
    }

    private static void fail(Context context, @Nullable String error) {
        shutDown();
        sError = error;
        setState(context, State.FAILED);
    }

    private static void shutDown() {
        sGeneration++;
        sKey = null;
        sUrl = null;
        ServerSocket server = sServer;
        sServer = null;
        if (server != null) {
            try { server.close(); } catch (IOException ignored) {}
        }
        Process tunnel = sTunnel;
        sTunnel = null;
        if (tunnel != null) sStopping = ClaudedroidProcess.terminate(tunnel, 1);
    }

    private static void setState(Context context, State state) {
        sState = state;
        ClaudedroidChatService.update(context);
        if (sListener != null) sListener.run();
    }

    private static String newKey() {
        byte[] bytes = new byte[24];
        new SecureRandom().nextBytes(bytes);
        return Base64.encodeToString(bytes, Base64.URL_SAFE | Base64.NO_PADDING | Base64.NO_WRAP);
    }

    // ---------------------------------------------------------------- tunnel

    private static void read(Context context, Process process) {
        ArrayDeque<String> tail = new ArrayDeque<>();
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                String text = line.replaceAll("\u001B\\[[0-9;?]*[A-Za-z]", "").trim();
                if (text.isEmpty()) continue;
                Logger.logDebug(LOG_TAG, text);
                tail.addLast(text);
                while (tail.size() > 4) tail.removeFirst();
                Matcher url = URL.matcher(text);
                if (url.find()) {
                    String found = url.group();
                    sHandler.post(() -> {
                        if (sTunnel != process || found.equals(sUrl)) return;
                        sUrl = found;
                        setState(context, State.ON);
                    });
                }
            }
            process.waitFor();
        } catch (Exception e) {
            Logger.logDebug(LOG_TAG, "Tunnel output closed: " + e.getMessage());
        }
        String last = String.join("\n", tail);
        sHandler.post(() -> {
            if (sTunnel != process) return; // stopped on purpose
            sTunnel = null;
            fail(context, last.isEmpty() ? null : last);
        });
    }

    // ---------------------------------------------------------------- server

    private static final int MAX_UPLOAD = 30 * 1024 * 1024;

    private static final String MANIFEST = "{\"name\":\"Claudedroid\",\"short_name\":\"Claudedroid\",\"start_url\":\"/\",\"scope\":\"/\","
        + "\"display\":\"standalone\",\"background_color\":\"#1F1E1D\",\"theme_color\":\"#1F1E1D\",\"icons\":["
        + "{\"src\":\"/icon-192.png\",\"sizes\":\"192x192\",\"type\":\"image/png\"},"
        + "{\"src\":\"/icon-512.png\",\"sizes\":\"512x512\",\"type\":\"image/png\"}]}";

    /** The page's service worker: it lets the page be installed and show notifications on phones. */
    private static final String WORKER = "self.addEventListener('install',function(){self.skipWaiting();});\n"
        + "self.addEventListener('activate',function(e){e.waitUntil(self.clients.claim());});\n"
        + "self.addEventListener('notificationclick',function(e){e.notification.close();e.waitUntil(self.clients.matchAll({type:'window'})"
        + ".then(function(list){if(list.length)return list[0].focus();return self.clients.openWindow('/');}));});\n";

    private static void serve(Context context, ServerSocket server, String key) {
        while (!server.isClosed()) {
            Socket socket;
            try {
                socket = server.accept();
            } catch (IOException e) {
                if (server.isClosed()) break;
                android.os.SystemClock.sleep(200); // too many open files, for example: it passes
                continue;
            }
            if (sConnections.incrementAndGet() > MAX_CONNECTIONS) {
                sConnections.decrementAndGet();
                try { socket.close(); } catch (IOException ignored) {}
                continue;
            }
            new Thread(() -> {
                try {
                    handle(context, socket, key);
                } finally {
                    sConnections.decrementAndGet();
                }
            }, "claudedroid-web-request").start();
        }
    }

    private static void handle(Context context, Socket socket, String key) {
        try (Socket s = socket) {
            s.setSoTimeout(60000);
            InputStream in = new BufferedInputStream(s.getInputStream());
            OutputStream out = s.getOutputStream();
            String requestLine = readLine(in);
            if (requestLine == null) return;
            String[] parts = requestLine.split(" ");
            if (parts.length < 2) return;
            String method = parts[0];
            String target = parts[1];
            Map<String, String> headers = new HashMap<>();
            for (int i = 0; i < 100; i++) {
                String line = readLine(in);
                if (line == null || line.isEmpty()) break;
                int colon = line.indexOf(':');
                if (colon > 0) headers.put(line.substring(0, colon).trim().toLowerCase(Locale.ROOT), line.substring(colon + 1).trim());
            }
            long length = 0;
            String contentLength = headers.get("content-length");
            try { if (contentLength != null) length = Long.parseLong(contentLength); } catch (NumberFormatException ignored) {}
            int question = target.indexOf('?');
            String path = question < 0 ? target : target.substring(0, question);
            String query = question < 0 ? "" : target.substring(question + 1);

            if ("GET".equals(method)) {
                switch (path) {
                    case "/":
                    case "/index.html":
                        send(out, 200, "text/html; charset=utf-8", page(context).getBytes(StandardCharsets.UTF_8));
                        return;
                    case "/manifest.webmanifest":
                        send(out, 200, "application/manifest+json", MANIFEST.getBytes(StandardCharsets.UTF_8));
                        return;
                    case "/sw.js":
                        send(out, 200, "text/javascript", WORKER.getBytes(StandardCharsets.UTF_8));
                        return;
                    case "/icon-192.png":
                    case "/icon-512.png":
                        send(out, 200, "image/png", asset(context, "claudedroid_web_icon_" + path.substring(6, 9) + ".png"));
                        return;
                    default:
                        break;
                }
            }
            if (!path.startsWith("/api/")) {
                send(out, 404, "text/plain", "Not found");
                return;
            }
            String given = headers.get(KEY_HEADER);
            if (given == null || !key.equals(sKey) || !MessageDigest.isEqual(given.getBytes(StandardCharsets.UTF_8), key.getBytes(StandardCharsets.UTF_8))) {
                if (key.equals(sKey) && sBadKeys.incrementAndGet() >= MAX_BAD_KEYS)
                    sHandler.post(() -> {
                        if (key.equals(sKey)) fail(context, ClaudedroidLocale.getString(context, R.string.claudedroid_web_bad_keys));
                    });
                send(out, 401, "application/json", "{\"error\":\"key\"}");
                return;
            }
            if ("POST".equals(method) && "/api/upload".equals(path)) {
                if (length <= 0 || length > MAX_UPLOAD) {
                    send(out, 413, "application/json", "{\"error\":\"size\"}");
                    return;
                }
                send(out, 200, "application/json", upload(context, in, length, headers));
                return;
            }
            if (length < 0 || length > MAX_BODY) {
                send(out, 413, "application/json", "{\"error\":\"size\"}");
                return;
            }
            byte[] body = new byte[(int) length];
            int read = 0;
            while (read < length) {
                int count = in.read(body, read, (int) length - read);
                if (count < 0) break;
                read += count;
            }
            JSONObject request = new JSONObject(body.length == 0 ? "{}" : new String(body, StandardCharsets.UTF_8));
            String answer = api(context, method, path, parameters(query), request, key);
            send(out, answer == null ? 404 : 200, "application/json", answer == null ? "{\"error\":\"not found\"}" : answer);
        } catch (Exception e) {
            Logger.logDebug(LOG_TAG, "Request failed: " + e.getMessage());
        }
    }

    private static Map<String, String> parameters(String query) {
        Map<String, String> result = new HashMap<>();
        for (String pair : query.split("&")) {
            int equals = pair.indexOf('=');
            if (equals <= 0) continue;
            try {
                result.put(pair.substring(0, equals), URLDecoder.decode(pair.substring(equals + 1), "UTF-8"));
            } catch (Exception ignored) {}
        }
        return result;
    }

    private static long number(@Nullable String value, long otherwise) {
        try { return value == null ? otherwise : Long.parseLong(value); } catch (NumberFormatException e) { return otherwise; }
    }

    @Nullable
    private static String api(Context context, String method, String path, Map<String, String> query, JSONObject request, String key) throws Exception {
        if ("GET".equals(method)) {
            switch (path) {
                case "/api/state": {
                    long known = number(query.get("v"), -1);
                    // A version from before the app restarted: everything again.
                    if (known > ClaudedroidChat.getVersion()) known = -1;
                    // Waits for a change (long polling), then a moment more: streamed text comes in bursts.
                    if (known == ClaudedroidChat.getVersion()) {
                        long deadline = System.currentTimeMillis() + POLL_MS;
                        while (known == ClaudedroidChat.getVersion() && System.currentTimeMillis() < deadline && key.equals(sKey)) Thread.sleep(150);
                        Thread.sleep(120);
                    }
                    final long since = known;
                    return onMain(() -> ClaudedroidWebState.state(context, ClaudedroidChat.get(context), since).toString());
                }
                case "/api/options":
                    return onMain(() -> ClaudedroidWebState.options(ClaudedroidChat.get(context)).toString());
                case "/api/tool": {
                    long id = number(query.get("id"), -1);
                    return onMain(() -> {
                        JSONObject detail = ClaudedroidWebState.toolDetail(ClaudedroidChat.get(context), id);
                        return detail == null ? "{\"ok\":false}" : detail.toString();
                    });
                }
                case "/api/chats": {
                    String find = query.containsKey("q") ? query.get("q") : "";
                    return onMain(() -> ClaudedroidWebState.chats(context, ClaudedroidChat.get(context), find).toString());
                }
                default:
                    return null;
            }
        }
        if (!"POST".equals(method)) return null;
        switch (path) {
            case "/api/send": {
                String text = request.optString("text");
                if (text.length() > MAX_TEXT) text = text.substring(0, MAX_TEXT);
                final String message = text;
                final List<String> images = attachments(request.optJSONArray("images"));
                final List<String> files = attachments(request.optJSONArray("files"));
                return onMain(() -> {
                    if (message.trim().isEmpty() && images.isEmpty() && files.isEmpty()) return "{\"ok\":false}";
                    ClaudedroidChat.get(context).sendOrQueue(message, images, files); // while Claude answers, it waits its turn
                    return "{\"ok\":true}";
                });
            }
            case "/api/unqueue":
                return onMain(() -> {
                    ClaudedroidChat chat = ClaudedroidChat.get(context);
                    List<ClaudedroidChat.Queued> queue = chat.getQueue();
                    int index = request.optInt("index", -1);
                    // The label too: another one may have been sent meanwhile.
                    boolean there = index >= 0 && index < queue.size() && queue.get(index).label().equals(request.optString("label"));
                    if (there && request.optBoolean("send")) chat.sendQueued(queue.get(index)); // not while Claude answers
                    else if (there) chat.removeQueued(queue.get(index));
                    return "{\"ok\":" + there + "}";
                });
            case "/api/stop":
                return onMain(() -> {
                    ClaudedroidChat.get(context).interrupt();
                    return "{\"ok\":true}";
                });
            case "/api/settings":
                return onMain(() -> {
                    ClaudedroidChat chat = ClaudedroidChat.get(context);
                    if (request.has("mode")) chat.setMode(request.optString("mode"));
                    // Only what the app itself offers.
                    if (request.has("model")) {
                        String model = request.optString("model");
                        for (ClaudedroidModels.Model offered : ClaudedroidModels.list())
                            if (offered.value.equals(model)) { chat.setModel(model); break; }
                    }
                    if (request.has("effort")) {
                        String effort = request.optString("effort");
                        if (effort.isEmpty() || chat.getEffortLevels().contains(effort)) chat.setEffort(effort);
                    }
                    if (request.has("ultracode") && chat.hasUltracode()) chat.setUltracode(request.optBoolean("ultracode"));
                    return "{\"ok\":true}";
                });
            case "/api/open":
                return onMain(() -> result(ClaudedroidChat.get(context).openChat(request.optString("project"), request.optString("chat"))));
            case "/api/new":
                return onMain(() -> result(ClaudedroidChat.get(context).newChat(request.optString("project"))));
            case "/api/permission":
            case "/api/choose":
            case "/api/answers": {
                String id = request.optString("id");
                return onMain(() -> {
                    ClaudedroidChat chat = ClaudedroidChat.get(context);
                    ClaudedroidChat.Item item = chat.findPermission(id);
                    if (item == null) return "{\"ok\":false}";
                    // Root and Shizuku commands are only allowed on the phone.
                    if (item.isPower() && request.optBoolean("allow")) return "{\"ok\":false}";
                    if ("/api/permission".equals(path)) chat.answerPermission(item, request.optBoolean("allow"));
                    else if ("/api/choose".equals(path)) chat.chooseOption(item, request.optInt("question"), request.optString("label"));
                    else chat.sendAnswers(item);
                    return "{\"ok\":true}";
                });
            }
            default:
                return null;
        }
    }

    private static String result(@Nullable String error) throws Exception {
        return error == null ? "{\"ok\":true}" : new JSONObject().put("ok", false).put("error", error).toString();
    }

    /** Attachment paths from the page: only files in the attachments folder (as uploaded). */
    private static List<String> attachments(@Nullable JSONArray paths) {
        List<String> result = new ArrayList<>();
        for (int i = 0; paths != null && i < paths.length() && result.size() < 10; i++) {
            String path = paths.optString(i);
            if (ClaudedroidImages.isAttachment(path)) result.add(path);
        }
        return result;
    }

    /** A picture or file from the page: saved like those attached in the app. */
    private static String upload(Context context, InputStream in, long length, Map<String, String> headers) throws Exception {
        String name = "file";
        String given = headers.get("x-file-name");
        if (given != null) {
            try { name = URLDecoder.decode(given, "UTF-8"); } catch (Exception ignored) {}
        }
        String type = headers.containsKey("content-type") ? headers.get("content-type") : "";
        File temp = File.createTempFile("upload", null, context.getCacheDir());
        try {
            try (OutputStream out = new FileOutputStream(temp)) {
                byte[] buffer = new byte[64 * 1024];
                long left = length;
                while (left > 0) {
                    int count = in.read(buffer, 0, (int) Math.min(buffer.length, left));
                    if (count < 0) throw new IOException("Upload cut");
                    out.write(buffer, 0, count);
                    left -= count;
                }
            }
            String path = null;
            String kind = "file";
            if (type.startsWith("image/")) {
                path = ClaudedroidImages.importImage(context, android.net.Uri.fromFile(temp));
                if (path != null) kind = "image";
            }
            if (path == null) path = ClaudedroidImages.storeFile(temp, name);
            if (path == null) return "{\"ok\":false}";
            return new JSONObject().put("ok", true).put("path", path).put("kind", kind).put("name", name).toString();
        } finally {
            //noinspection ResultOfMethodCallIgnored
            temp.delete();
        }
    }

    private interface MainCall {
        String run() throws Exception;
    }

    /** Runs on the main thread, where the chat lives, and waits for its answer. */
    private static String onMain(MainCall call) throws Exception {
        CountDownLatch done = new CountDownLatch(1);
        AtomicReference<String> result = new AtomicReference<>();
        AtomicReference<Exception> error = new AtomicReference<>();
        sHandler.post(() -> {
            try {
                result.set(call.run());
            } catch (Exception e) {
                error.set(e);
            }
            done.countDown();
        });
        if (!done.await(10, TimeUnit.SECONDS)) throw new IOException("The app did not answer");
        if (error.get() != null) throw error.get();
        return result.get();
    }

    private static synchronized String page(Context context) throws IOException {
        if (sPage == null) sPage = new String(asset(context, "claudedroid_web.html"), StandardCharsets.UTF_8);
        return sPage;
    }

    private static byte[] asset(Context context, String name) throws IOException {
        try (InputStream in = context.getAssets().open(name)) {
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            byte[] buffer = new byte[8192];
            int count;
            while ((count = in.read(buffer)) > 0) bytes.write(buffer, 0, count);
            return bytes.toByteArray();
        }
    }

    /** A line of the request, without its CR LF; null at the end. Long lines are cut. */
    @Nullable
    private static String readLine(InputStream in) throws IOException {
        StringBuilder line = new StringBuilder();
        int c;
        while ((c = in.read()) >= 0) {
            if (c == '\n') break;
            if (c != '\r' && line.length() < 8192) line.append((char) c);
        }
        return c < 0 && line.length() == 0 ? null : line.toString();
    }

    private static void send(OutputStream out, int status, String type, String body) throws IOException {
        send(out, status, type, body.getBytes(StandardCharsets.UTF_8));
    }

    private static void send(OutputStream out, int status, String type, byte[] bytes) throws IOException {
        String reason = status == 200 ? "OK" : status == 401 ? "Unauthorized" : status == 404 ? "Not Found"
            : status == 413 ? "Payload Too Large" : "Error";
        String head = "HTTP/1.1 " + status + " " + reason + "\r\n"
            + "Content-Type: " + type + "\r\n"
            + "Content-Length: " + bytes.length + "\r\n"
            + "Cache-Control: no-store\r\n"
            + "X-Content-Type-Options: nosniff\r\n"
            + "X-Frame-Options: DENY\r\n"
            + "Referrer-Policy: no-referrer\r\n"
            + "Content-Security-Policy: default-src 'none'; script-src 'unsafe-inline' 'self'; style-src 'unsafe-inline'; "
            + "connect-src 'self'; img-src 'self' data: blob:; manifest-src 'self'; worker-src 'self'; "
            + "base-uri 'none'; form-action 'none'; frame-ancestors 'none'\r\n"
            + "Connection: close\r\n\r\n";
        out.write(head.getBytes(StandardCharsets.UTF_8));
        out.write(bytes);
        out.flush();
    }
}
