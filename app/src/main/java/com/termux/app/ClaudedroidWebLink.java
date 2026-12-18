package com.termux.app;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.util.Base64;

import androidx.annotation.Nullable;

import com.termux.R;
import com.termux.shared.logger.Logger;
import com.termux.shared.termux.TermuxConstants;

import org.json.JSONObject;

import java.io.BufferedInputStream;
import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.ArrayDeque;
import java.util.Collections;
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
    private static final Pattern URL = Pattern.compile("https://(?!api\\.)[a-z0-9-]+\\.trycloudflare\\.com");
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

    private static void serve(Context context, ServerSocket server, String key) {
        while (!server.isClosed()) {
            Socket socket;
            try {
                socket = server.accept();
            } catch (IOException e) {
                break;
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
            s.setSoTimeout(30000);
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
            int length = 0;
            String contentLength = headers.get("content-length");
            try { if (contentLength != null) length = Integer.parseInt(contentLength); } catch (NumberFormatException ignored) {}
            if (length < 0 || length > MAX_BODY) {
                send(out, 413, "text/plain", "Too large");
                return;
            }
            byte[] body = new byte[length];
            int read = 0;
            while (read < length) {
                int count = in.read(body, read, length - read);
                if (count < 0) break;
                read += count;
            }
            int question = target.indexOf('?');
            String path = question < 0 ? target : target.substring(0, question);
            String query = question < 0 ? "" : target.substring(question + 1);

            if ("GET".equals(method) && ("/".equals(path) || "/index.html".equals(path))) {
                send(out, 200, "text/html; charset=utf-8", page(context));
                return;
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
            JSONObject request = new JSONObject(body.length == 0 ? "{}" : new String(body, StandardCharsets.UTF_8));
            String answer = api(context, method, path, query, request, key);
            send(out, answer == null ? 404 : 200, "application/json", answer == null ? "{\"error\":\"not found\"}" : answer);
        } catch (Exception e) {
            Logger.logDebug(LOG_TAG, "Request failed: " + e.getMessage());
        }
    }

    @Nullable
    private static String api(Context context, String method, String path, String query, JSONObject request, String key) throws Exception {
        ClaudedroidChat chat = ClaudedroidChat.get(context);
        if ("GET".equals(method) && "/api/state".equals(path)) {
            long known = -1;
            for (String pair : query.split("&"))
                if (pair.startsWith("v=")) {
                    try { known = Long.parseLong(pair.substring(2)); } catch (NumberFormatException ignored) {}
                }
            // Waits for a change (long polling), then a moment more: streamed text comes in bursts.
            if (known == chat.getVersion()) {
                long deadline = System.currentTimeMillis() + POLL_MS;
                while (known == chat.getVersion() && System.currentTimeMillis() < deadline && key.equals(sKey)) Thread.sleep(150);
                Thread.sleep(120);
            }
            return onMain(() -> chat.webState(MAX_ITEMS).toString());
        }
        if (!"POST".equals(method)) return null;
        switch (path) {
            case "/api/send": {
                String text = request.optString("text");
                if (text.length() > MAX_TEXT) text = text.substring(0, MAX_TEXT);
                final String message = text;
                return onMain(() -> {
                    if (chat.isBusy()) return "{\"ok\":false,\"error\":\"busy\"}";
                    if (message.trim().isEmpty()) return "{\"ok\":false}";
                    chat.send(message, Collections.emptyList(), Collections.emptyList());
                    return "{\"ok\":true}";
                });
            }
            case "/api/stop":
                return onMain(() -> {
                    chat.interrupt();
                    return "{\"ok\":true}";
                });
            case "/api/permission":
            case "/api/choose":
            case "/api/answers": {
                String id = request.optString("id");
                return onMain(() -> {
                    ClaudedroidChat.Item item = chat.findPermission(id);
                    if (item == null) return "{\"ok\":false}";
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
        if (sPage == null) {
            try (InputStream in = context.getAssets().open("claudedroid_web.html")) {
                ByteArrayOutputStream bytes = new ByteArrayOutputStream();
                byte[] buffer = new byte[8192];
                int count;
                while ((count = in.read(buffer)) > 0) bytes.write(buffer, 0, count);
                sPage = bytes.toString("UTF-8");
            }
        }
        return sPage;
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
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        String reason = status == 200 ? "OK" : status == 401 ? "Unauthorized" : status == 404 ? "Not Found" : "Error";
        String head = "HTTP/1.1 " + status + " " + reason + "\r\n"
            + "Content-Type: " + type + "\r\n"
            + "Content-Length: " + bytes.length + "\r\n"
            + "Cache-Control: no-store\r\n"
            + "X-Content-Type-Options: nosniff\r\n"
            + "X-Frame-Options: DENY\r\n"
            + "Referrer-Policy: no-referrer\r\n"
            + "Content-Security-Policy: default-src 'none'; script-src 'unsafe-inline'; style-src 'unsafe-inline'; "
            + "connect-src 'self'; img-src 'self' data:; base-uri 'none'; form-action 'none'; frame-ancestors 'none'\r\n"
            + "Connection: close\r\n\r\n";
        out.write(head.getBytes(StandardCharsets.UTF_8));
        out.write(bytes);
        out.flush();
    }
}
