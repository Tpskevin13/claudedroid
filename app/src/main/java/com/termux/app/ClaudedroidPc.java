package com.termux.app;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Base64;

import androidx.annotation.Nullable;

import com.termux.BuildConfig;
import com.termux.R;
import com.termux.shared.logger.Logger;
import com.termux.shared.termux.TermuxConstants;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.BufferedInputStream;
import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.NetworkInterface;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.Collections;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * "Use from computer": the phone as an MCP server, so a Claude on the computer (Claude Desktop,
 * claude.ai, Claude Code or any MCP client) controls it without a Claude account on the phone.
 * The server listens on the Wi-Fi network and, optionally, through a Cloudflare quick tunnel. Its
 * key goes in the address (/mcp/KEY, for clients that cannot send headers, like claude.ai) or in
 * an "Authorization: Bearer KEY" header; too many wrong keys turn it off.
 * Tools: the phone's screen ({@link ClaudedroidPhone}), the terminal and files.
 */
final class ClaudedroidPc {

    private static final String LOG_TAG = "ClaudedroidPc";
    private static final String PREFS = "claudedroid_pc";
    private static final String KEY_ON = "on";
    private static final String KEY_INTERNET = "internet";
    private static final String KEY_KEY = "key";
    private static final String KEY_NO_ACCOUNT = "no_account";
    /** Same port every time, so the computer's settings keep working. */
    static final int PORT = 8765;
    private static final int MAX_BAD_KEYS = 50;
    private static final int MAX_CONNECTIONS = 16;
    private static final int MAX_BODY = 4 * 1024 * 1024;
    private static final int MAX_OUTPUT = 100_000;
    /** Of a longer output, this much of the beginning is kept: what matters is usually at the end. */
    private static final int MAX_OUTPUT_START = 20_000;
    /** A background command's log stops growing here. */
    private static final int MAX_LOG = 5 * 1024 * 1024;
    private static final int MAX_READ = 400_000;
    /** The tunnel's address ("api.trycloudflare.com" in its errors is not one). */
    private static final Pattern URL = Pattern.compile("https://(?!api\\.)[a-z0-9-]+(?:\\.[a-z0-9-]+)*\\.trycloudflare\\.com");
    /** "--loglevel" keeps this command line apart from the web link's tunnel (killOrphans). */
    private static final String TUNNEL = "cloudflared tunnel --loglevel info --no-autoupdate";
    /** Inside proot the app's folder is seen as Termux's. */
    private static final String VIRTUAL_DATA = "/data/data/com.termux";
    private static final String VIRTUAL_HOME = VIRTUAL_DATA + "/files/home";

    enum Tunnel { OFF, STARTING, ON, FAILED }

    private static final Handler sHandler = new Handler(Looper.getMainLooper());
    private static final AtomicInteger sBadKeys = new AtomicInteger();
    private static final AtomicInteger sConnections = new AtomicInteger();
    @Nullable private static ServerSocket sServer;

    /** The port this app's own server listens on, or 0 (the web view leaves it out of Claude's servers). */
    static int ownPort() {
        ServerSocket server = sServer;
        return server == null || server.isClosed() ? 0 : server.getLocalPort();
    }
    @Nullable private static volatile String sKey;
    @Nullable private static String sError;
    @Nullable private static Process sTunnelProcess;
    private static Tunnel sTunnel = Tunnel.OFF;
    @Nullable private static String sUrl;
    @Nullable private static String sTunnelError;
    @Nullable private static Thread sStopping;
    @Nullable private static Runnable sListener;
    private static int sGeneration;
    /** Commands left running (run_command with background), by the id given to the computer. */
    private static final Map<Integer, Process> sBackground = new ConcurrentHashMap<>();
    private static final AtomicInteger sLastBackground = new AtomicInteger();

    private ClaudedroidPc() {}

    // ---------------------------------------------------------------- options

    private static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    /** The user turned it on (it starts again when the app opens). */
    static boolean isWanted(Context context) {
        return prefs(context).getBoolean(KEY_ON, false);
    }

    static boolean isInternetWanted(Context context) {
        return prefs(context).getBoolean(KEY_INTERNET, false);
    }

    /** Chosen at the first start instead of logging in: the app opens on this screen. */
    static boolean isNoAccount(Context context) {
        return prefs(context).getBoolean(KEY_NO_ACCOUNT, false);
    }

    static void setNoAccount(Context context, boolean noAccount) {
        prefs(context).edit().putBoolean(KEY_NO_ACCOUNT, noAccount).apply();
    }

    static String getKey(Context context) {
        String key = prefs(context).getString(KEY_KEY, null);
        if (key == null) key = newKey(context);
        return key;
    }

    /** A new key: the old addresses stop working. */
    static String newKey(Context context) {
        byte[] bytes = new byte[24];
        new SecureRandom().nextBytes(bytes);
        String key = Base64.encodeToString(bytes, Base64.URL_SAFE | Base64.NO_PADDING | Base64.NO_WRAP);
        prefs(context).edit().putString(KEY_KEY, key).apply();
        if (sKey != null) sKey = key;
        sBadKeys.set(0);
        return key;
    }

    /** Called on the main thread when something changes, or null. */
    static void setListener(@Nullable Runnable listener) {
        sListener = listener;
    }

    static boolean isRunning() {
        ServerSocket server = sServer;
        return server != null && !server.isClosed();
    }

    @Nullable static String getError() { return sError; }

    static Tunnel getTunnel() { return sTunnel; }

    @Nullable static String getTunnelError() { return sTunnelError; }

    /** http://IP:PORT/mcp/KEY on the Wi-Fi network, or null without one. */
    @Nullable
    static String getLocalAddress(Context context) {
        ServerSocket server = sServer;
        String ip = wifiAddress();
        if (server == null || ip == null) return null;
        return "http://" + ip + ":" + server.getLocalPort() + "/mcp/" + getKey(context);
    }

    /** https://….trycloudflare.com/mcp/KEY, or null until the tunnel is up. */
    @Nullable
    static String getInternetAddress(Context context) {
        String url = sUrl;
        return url == null || sTunnel != Tunnel.ON ? null : url + "/mcp/" + getKey(context);
    }

    // ---------------------------------------------------------------- on and off

    /** Starts it again if the user left it on (the app was closed). */
    static void resume(Context context) {
        if (isWanted(context) && !isRunning()) start(context);
    }

    static void start(Context context) {
        Context app = context.getApplicationContext();
        prefs(app).edit().putBoolean(KEY_ON, true).apply();
        if (!isRunning()) {
            ServerSocket server;
            try {
                server = open();
            } catch (IOException e) {
                Logger.logStackTraceWithMessage(LOG_TAG, "Could not open the server", e);
                sError = e.getMessage();
                changed(app);
                return;
            }
            sServer = server;
            sKey = getKey(app);
            sError = null;
            sBadKeys.set(0);
            Thread thread = new Thread(() -> serve(app, server), "claudedroid-pc");
            thread.setDaemon(true);
            thread.start();
        }
        if (isInternetWanted(app) && (sTunnel == Tunnel.OFF || sTunnel == Tunnel.FAILED)) startTunnel(app);
        changed(app);
    }

    private static ServerSocket open() throws IOException {
        ServerSocket server = new ServerSocket();
        server.setReuseAddress(true);
        try {
            server.bind(new InetSocketAddress(PORT), 16); // every network: Wi-Fi and the tunnel
        } catch (IOException e) {
            server.close();
            server = new ServerSocket(0, 16); // the port is taken: any other
        }
        return server;
    }

    static void stop(Context context) {
        Context app = context.getApplicationContext();
        prefs(app).edit().putBoolean(KEY_ON, false).apply();
        sError = null;
        shutDown();
        changed(app);
    }

    private static void shutDown() {
        sKey = null;
        ServerSocket server = sServer;
        sServer = null;
        if (server != null) {
            try { server.close(); } catch (IOException ignored) {}
        }
        stopTunnel();
        for (Process process : sBackground.values()) ClaudedroidProcess.terminate(process, 1);
        sBackground.clear();
    }

    static void setInternet(Context context, boolean on) {
        Context app = context.getApplicationContext();
        prefs(app).edit().putBoolean(KEY_INTERNET, on).apply();
        if (on && isRunning()) startTunnel(app);
        else if (!on) stopTunnel();
        changed(app);
    }

    private static void changed(Context context) {
        sHandler.post(() -> {
            ClaudedroidChatService.update(context);
            if (sListener != null) sListener.run();
        });
    }

    // ---------------------------------------------------------------- tunnel

    private static void startTunnel(Context context) {
        if (sTunnel == Tunnel.STARTING || sTunnel == Tunnel.ON) return;
        ServerSocket server = sServer;
        if (server == null) return;
        int generation = ++sGeneration;
        sTunnel = Tunnel.STARTING;
        sTunnelError = null;
        sUrl = null;
        Thread previous = sStopping;
        String script = "export DEBIAN_FRONTEND=noninteractive; "
            + "command -v cloudflared >/dev/null || { apt-get update && apt-get install -y cloudflared; } || exit 1; "
            + "exec " + TUNNEL + " --url \"http://127.0.0.1:$1\"";
        new Thread(() -> {
            if (previous != null) {
                try { previous.join(ClaudedroidProcess.STOP_TIMEOUT_MS + 2000); } catch (InterruptedException ignored) {}
            }
            ClaudedroidProcess.killOrphans(TUNNEL); // left from before Android closed the app
            final Process process;
            try {
                process = ClaudedroidProcess.startBashIn(context, new File(TermuxConstants.TERMUX_HOME_DIR_PATH), true,
                    "-c", script, "bash", String.valueOf(server.getLocalPort()));
            } catch (Exception e) {
                Logger.logStackTraceWithMessage(LOG_TAG, "Could not start the tunnel", e);
                sHandler.post(() -> tunnelFailed(context, generation, e.getMessage()));
                return;
            }
            sHandler.post(() -> {
                if (generation == sGeneration) sTunnelProcess = process;
                else sStopping = ClaudedroidProcess.terminate(process, 1); // stopped while it was starting
            });
            readTunnel(context, process, generation);
        }, "claudedroid-pc-tunnel").start();
    }

    private static void stopTunnel() {
        sGeneration++;
        sTunnel = Tunnel.OFF;
        sUrl = null;
        Process process = sTunnelProcess;
        sTunnelProcess = null;
        if (process != null) sStopping = ClaudedroidProcess.terminate(process, 1);
    }

    private static void tunnelFailed(Context context, int generation, @Nullable String error) {
        if (generation != sGeneration) return;
        sTunnelProcess = null;
        sTunnel = Tunnel.FAILED;
        sTunnelError = error;
        sUrl = null;
        changed(context);
    }

    private static void readTunnel(Context context, Process process, int generation) {
        ArrayDeque<String> tail = new ArrayDeque<>();
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                String text = line.replaceAll("\u001B\\[[0-9;?]*[A-Za-z]", "").trim();
                if (text.isEmpty()) continue;
                tail.addLast(text);
                while (tail.size() > 4) tail.removeFirst();
                Matcher url = URL.matcher(text);
                if (url.find()) {
                    String found = url.group();
                    sHandler.post(() -> {
                        if (generation != sGeneration || found.equals(sUrl)) return;
                        sUrl = found;
                        sTunnel = Tunnel.ON;
                        changed(context);
                    });
                }
            }
            process.waitFor();
        } catch (Exception e) {
            Logger.logDebug(LOG_TAG, "Tunnel output closed: " + e.getMessage());
        }
        String last = String.join("\n", tail);
        sHandler.post(() -> tunnelFailed(context, generation, last.isEmpty() ? null : last));
    }

    // ---------------------------------------------------------------- network

    /** The phone's address on the Wi-Fi (or hotspot / Ethernet) network. */
    @Nullable
    static String wifiAddress() {
        String fallback = null;
        try {
            for (NetworkInterface face : Collections.list(NetworkInterface.getNetworkInterfaces())) {
                if (!face.isUp() || face.isLoopback()) continue;
                String name = face.getName().toLowerCase(Locale.ROOT);
                for (InetAddress address : Collections.list(face.getInetAddresses())) {
                    if (!(address instanceof Inet4Address) || !address.isSiteLocalAddress()) continue;
                    if (name.startsWith("wlan") || name.startsWith("ap") || name.startsWith("eth") || name.startsWith("swlan"))
                        return address.getHostAddress();
                    if (fallback == null && !name.startsWith("rmnet") && !name.startsWith("ccmni")) fallback = address.getHostAddress();
                }
            }
        } catch (Exception e) {
            Logger.logDebug(LOG_TAG, "No network address: " + e.getMessage());
        }
        return fallback;
    }

    // ---------------------------------------------------------------- server

    private static void serve(Context context, ServerSocket server) {
        while (!server.isClosed()) {
            try {
                Socket socket = server.accept();
                if (sConnections.incrementAndGet() > MAX_CONNECTIONS) {
                    sConnections.decrementAndGet();
                    socket.close();
                    continue;
                }
                new Thread(() -> {
                    try { handle(context, socket); }
                    finally { sConnections.decrementAndGet(); }
                }, "claudedroid-pc-call").start();
            } catch (Exception e) {
                if (server.isClosed()) return;
                Logger.logDebug(LOG_TAG, "accept: " + e.getMessage());
                SystemClock.sleep(200); // too many open files, for example: it passes
            }
        }
    }

    private static void handle(Context context, Socket socket) {
        try (Socket s = socket) {
            s.setSoTimeout(60_000);
            InputStream in = new BufferedInputStream(s.getInputStream());
            String requestLine = readLine(in);
            if (requestLine == null) return;
            String[] parts = requestLine.split(" ");
            String method = parts[0];
            String path = parts.length > 1 ? parts[1] : "/";
            int query = path.indexOf('?');
            if (query >= 0) path = path.substring(0, query);
            String authorization = "";
            int length = 0;
            String line;
            while ((line = readLine(in)) != null && !line.isEmpty()) {
                int colon = line.indexOf(':');
                if (colon < 0) continue;
                String name = line.substring(0, colon).trim().toLowerCase(Locale.ROOT);
                String value = line.substring(colon + 1).trim();
                if (name.equals("authorization")) authorization = value;
                else if (name.equals("content-length")) length = Integer.parseInt(value);
            }
            OutputStream out = s.getOutputStream();

            String key = sKey;
            String given = null;
            if (path.startsWith("/mcp/")) given = path.substring(5);
            else if (path.equals("/mcp") && authorization.startsWith("Bearer ")) given = authorization.substring(7).trim();
            if (!path.equals("/mcp") && !path.startsWith("/mcp/")) {
                respond(out, 404, null); // also /.well-known/…: no OAuth, the key is in the address
                return;
            }
            if (key == null || given == null || !MessageDigest.isEqual(key.getBytes(StandardCharsets.UTF_8), given.getBytes(StandardCharsets.UTF_8))) {
                if (sBadKeys.incrementAndGet() >= MAX_BAD_KEYS) {
                    sHandler.post(() -> {
                        Logger.logInfo(LOG_TAG, "Too many wrong keys: turned off");
                        stop(context);
                        sError = ClaudedroidLocale.getString(context, R.string.claudedroid_pc_bad_keys);
                        if (sListener != null) sListener.run();
                    });
                }
                respond(out, 401, null);
                return;
            }
            if (method.equals("DELETE")) { respond(out, 200, null); return; }
            if (!method.equals("POST")) { respond(out, 405, null); return; } // no event stream
            if (length <= 0 || length > MAX_BODY) { respond(out, 400, null); return; }
            byte[] body = new byte[length];
            int read = 0;
            while (read < length) {
                int count = in.read(body, read, length - read);
                if (count < 0) break;
                read += count;
            }
            String text = new String(body, 0, read, StandardCharsets.UTF_8).trim();
            if (!text.startsWith("{")) { respond(out, 400, null); return; }
            JSONObject answer = answer(context, new JSONObject(text));
            respond(out, answer == null ? 202 : 200, answer); // a notification gets no answer
        } catch (Exception e) {
            Logger.logDebug(LOG_TAG, "call: " + e.getMessage());
        }
    }

    @Nullable
    private static String readLine(InputStream in) throws IOException {
        ByteArrayOutputStream line = new ByteArrayOutputStream();
        int c;
        while ((c = in.read()) != -1) {
            if (c == '\n') break;
            if (c != '\r') line.write(c);
            if (line.size() > 8192) break;
        }
        if (c == -1 && line.size() == 0) return null;
        return line.toString("ISO-8859-1");
    }

    private static void respond(OutputStream out, int code, @Nullable JSONObject body) throws IOException {
        byte[] bytes = body == null ? new byte[0] : body.toString().getBytes(StandardCharsets.UTF_8);
        String status;
        switch (code) {
            case 200: status = "OK"; break;
            case 202: status = "Accepted"; break;
            case 401: status = "Unauthorized"; break;
            case 404: status = "Not Found"; break;
            case 405: status = "Method Not Allowed"; break;
            default: status = "Bad Request";
        }
        String head = "HTTP/1.1 " + code + " " + status + "\r\n"
            + (body != null ? "Content-Type: application/json\r\n" : "")
            + (code == 405 ? "Allow: POST, DELETE\r\n" : "")
            + "Content-Length: " + bytes.length + "\r\nConnection: close\r\n\r\n";
        out.write(head.getBytes(StandardCharsets.ISO_8859_1));
        out.write(bytes);
        out.flush();
    }

    // ---------------------------------------------------------------- MCP

    private static final String INSTRUCTIONS = "These tools control an Android phone running Claudedroid, from this computer. "
        + "run_command runs bash in the phone's Termux environment (packages with pkg/apt, home is ~ = " + VIRTUAL_HOME + "); "
        + "the phone's shared storage is /storage/emulated/0 and Claudedroid's folder is /storage/emulated/0/Claudedroid. "
        + "For the screen: call screenshot (or read_screen, cheaper and exact) before acting and again after, to check. "
        + "Coordinates are the screenshot's pixels. Prefer open_app to open an app; to write, tap the text field, then use type. "
        + "Before sending a message, posting, buying, paying, deleting or changing settings, ask the user and wait. "
        + "Never type passwords, card numbers or codes; ask the user to do it. Stop if the phone is locked.";

    @Nullable
    private static JSONObject answer(Context context, JSONObject request) throws JSONException {
        if (!request.has("id")) return null; // notifications/initialized and the like
        Object id = request.get("id");
        String method = request.optString("method");
        JSONObject params = request.optJSONObject("params");
        if (params == null) params = new JSONObject();
        JSONObject result;
        switch (method) {
            case "initialize":
                result = new JSONObject()
                    .put("protocolVersion", params.optString("protocolVersion", "2025-06-18"))
                    .put("capabilities", new JSONObject().put("tools", new JSONObject()))
                    .put("serverInfo", new JSONObject().put("name", "claudedroid").put("version", BuildConfig.VERSION_NAME))
                    .put("instructions", INSTRUCTIONS);
                break;
            case "ping":
                result = new JSONObject();
                break;
            case "tools/list":
                result = new JSONObject().put("tools", tools());
                break;
            case "tools/call":
                result = call(context, params.optString("name"), params.optJSONObject("arguments"));
                break;
            default:
                return new JSONObject().put("jsonrpc", "2.0").put("id", id)
                    .put("error", new JSONObject().put("code", -32601).put("message", "Unknown method " + method));
        }
        return new JSONObject().put("jsonrpc", "2.0").put("id", id).put("result", result);
    }

    private static JSONArray tools() throws JSONException {
        JSONArray tools = new JSONArray();
        tools.put(tool("run_command", "Runs a bash command on the phone (Termux environment, login shell) and returns its output and exit code. "
                + "Install packages with pkg install. Everything the command started ends with it, also with nohup or &: "
                + "for a server or anything that must go on, set background.",
            new JSONObject()
                .put("command", string("the bash command"))
                .put("cwd", string("folder to run in (default ~)"))
                .put("timeout_seconds", new JSONObject().put("type", "number").put("description", "default 120, at most 600"))
                .put("background", new JSONObject().put("type", "boolean")
                    .put("description", "leave it running and return at once, with an id for stop_command and the file its output goes to")),
            false, "command"));
        tools.put(tool("stop_command", "Stops a command started with run_command and background.",
            new JSONObject().put("id", new JSONObject().put("type", "number").put("description", "the id run_command returned")), false, "id"));
        tools.put(tool("list_files", "Lists a folder of the phone: names, sizes, and / after folders.",
            new JSONObject().put("path", string("folder (default ~); /storage/emulated/0 is the shared storage")), true));
        tools.put(tool("read_file", "Reads a text file of the phone.",
            new JSONObject().put("path", string("file path")), true, "path"));
        tools.put(tool("write_file", "Writes a text file on the phone (creates its folders). Replaces it unless append is true.",
            new JSONObject().put("path", string("file path")).put("content", string("the text"))
                .put("append", new JSONObject().put("type", "boolean")), false, "path", "content"));
        JSONArray phone = ClaudedroidPhone.tools();
        for (int i = 0; i < phone.length(); i++) tools.put(phone.get(i));
        return tools;
    }

    private static JSONObject string(String description) throws JSONException {
        return new JSONObject().put("type", "string").put("description", description);
    }

    private static JSONObject tool(String name, String description, JSONObject properties, boolean readOnly, String... required)
        throws JSONException {
        JSONObject schema = new JSONObject().put("type", "object").put("properties", properties);
        if (required.length > 0) schema.put("required", new JSONArray(Arrays.asList(required)));
        return new JSONObject().put("name", name).put("description", description).put("inputSchema", schema)
            .put("annotations", new JSONObject().put("readOnlyHint", readOnly));
    }

    private static JSONObject call(Context context, String name, @Nullable JSONObject arguments) throws JSONException {
        if (arguments == null) arguments = new JSONObject();
        try {
            switch (name) {
                case "run_command": return runCommand(context, arguments);
                case "stop_command": return stopCommand(arguments.optInt("id"));
                case "list_files": return listFiles(arguments.optString("path", "~"));
                case "read_file": return readFile(arguments.optString("path"));
                case "write_file": return writeFile(arguments.optString("path"), arguments.optString("content"), arguments.optBoolean("append"));
                default: return ClaudedroidPhone.callFromPc(context, name, arguments);
            }
        } catch (Exception e) {
            return error(name + " failed: " + e.getMessage());
        }
    }

    private static JSONObject runCommand(Context context, JSONObject arguments) throws Exception {
        String command = arguments.optString("command");
        if (command.trim().isEmpty()) return error("command is empty");
        File folder = toPhone(arguments.optString("cwd", "~"));
        if (!folder.isDirectory()) return error("No such folder: " + arguments.optString("cwd"));
        if (arguments.optBoolean("background")) return runInBackground(context, folder, command);
        long timeout = Math.max(1, Math.min(600, arguments.optLong("timeout_seconds", 120)));
        Process process = ClaudedroidProcess.startBashIn(context, folder, true, "-c", command);
        process.getOutputStream().close(); // no input: commands that ask end instead of waiting
        StringBuilder output = new StringBuilder();
        long[] cut = {0};
        Thread reader = new Thread(() -> {
            try (InputStreamReader stream = new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8)) {
                char[] buffer = new char[8192];
                int count;
                while ((count = stream.read(buffer)) != -1) {
                    synchronized (output) {
                        output.append(buffer, 0, count);
                        int extra = output.length() - MAX_OUTPUT;
                        if (extra > 0) {
                            output.delete(MAX_OUTPUT_START, MAX_OUTPUT_START + extra);
                            cut[0] += extra;
                        }
                    }
                }
            } catch (IOException ignored) {}
        }, "claudedroid-pc-output");
        reader.start();
        boolean ended = waitFor(process, TimeUnit.SECONDS.toMillis(timeout));
        if (!ended) ClaudedroidProcess.terminate(process, 1).join(ClaudedroidProcess.STOP_TIMEOUT_MS + 2000);
        reader.join(2000);
        String text;
        synchronized (output) {
            if (cut[0] > 0) output.insert(MAX_OUTPUT_START, "\n[… " + cut[0] + " characters left out …]\n");
            text = output.toString();
        }
        text += ended ? "\n[exit code " + process.exitValue() + "]" : "\n[stopped after " + timeout + " s]";
        JSONObject result = text(text.trim());
        if (!ended || process.exitValue() != 0) result.put("isError", true);
        return result;
    }

    /**
     * A server, or anything that has to go on after the answer. Every command runs in its own
     * proot, which ends everything it started when it ends: "nohup … &" does not survive it.
     */
    private static JSONObject runInBackground(Context context, File folder, String command) throws Exception {
        File logs = new File(TermuxConstants.TERMUX_HOME_DIR_PATH, ".claudedroid/commands");
        //noinspection ResultOfMethodCallIgnored
        logs.mkdirs();
        int id = sLastBackground.incrementAndGet();
        File log = new File(logs, id + ".log");
        Process process = ClaudedroidProcess.startBashIn(context, folder, true, "-c", command);
        process.getOutputStream().close();
        sBackground.put(id, process);
        Thread reader = new Thread(() -> {
            try (InputStream in = process.getInputStream(); OutputStream out = new FileOutputStream(log)) {
                byte[] buffer = new byte[8192];
                int count;
                long written = 0;
                while ((count = in.read(buffer)) != -1) {
                    if (written >= MAX_LOG) continue; // still read, or the command would wait for ever
                    out.write(buffer, 0, count);
                    written += count;
                }
            } catch (IOException ignored) {}
            sBackground.remove(id);
        }, "claudedroid-pc-background");
        reader.start();
        // A moment, to tell at once when it fails (a port in use, a wrong name…).
        boolean ended = waitFor(process, 2500);
        if (ended) reader.join(2000);
        String output = ClaudedroidTheme.readFile(log);
        output = output == null ? "" : output.trim();
        if (output.length() > 4000) output = output.substring(0, 4000) + "…";
        if (ended) {
            JSONObject result = text((output + "\n[it ended at once, exit code " + process.exitValue() + "]").trim());
            if (process.exitValue() != 0) result.put("isError", true);
            return result;
        }
        return text((output + "\n[running in the background, id " + id + "; its output goes to " + toVirtual(log)
            + "; it ends with stop_command, or when \"Use from computer\" is turned off on the phone]").trim());
    }

    private static JSONObject stopCommand(int id) throws Exception {
        Process process = sBackground.remove(id);
        if (process == null) return error("No command " + id + " is running in the background");
        ClaudedroidProcess.terminate(process, 1).join(ClaudedroidProcess.STOP_TIMEOUT_MS + 2000);
        return text("Command " + id + " stopped");
    }

    /** Process.waitFor with a time limit (that one is Android 8+ only). */
    private static boolean waitFor(Process process, long ms) throws InterruptedException {
        long deadline = System.currentTimeMillis() + ms;
        while (true) {
            try {
                process.exitValue();
                return true;
            } catch (IllegalThreadStateException running) {
                if (System.currentTimeMillis() >= deadline) return false;
                Thread.sleep(100);
            }
        }
    }

    private static JSONObject listFiles(String path) throws JSONException {
        File folder = toPhone(path);
        File[] files = folder.listFiles();
        if (files == null) return error(folder.isDirectory() ? "Cannot read " + path + " (no permission)" : "No such folder: " + path);
        Arrays.sort(files, (a, b) -> a.getName().compareToIgnoreCase(b.getName()));
        StringBuilder list = new StringBuilder(toVirtual(folder) + "\n");
        int shown = 0;
        for (File file : files) {
            if (++shown > 500) { list.append("… and ").append(files.length - 500).append(" more\n"); break; }
            list.append(file.getName()).append(file.isDirectory() ? "/" : "  " + file.length() + " B").append('\n');
        }
        if (files.length == 0) list.append("(empty)");
        return text(list.toString().trim());
    }

    private static JSONObject readFile(String path) throws Exception {
        File file = toPhone(path);
        if (!file.isFile()) return error("No such file: " + path);
        long size = file.length();
        byte[] bytes = new byte[(int) Math.min(size, MAX_READ)];
        try (FileInputStream in = new FileInputStream(file)) {
            int read = 0;
            while (read < bytes.length) {
                int count = in.read(bytes, read, bytes.length - read);
                if (count < 0) break;
                read += count;
            }
        }
        for (int i = 0; i < Math.min(bytes.length, 8000); i++)
            if (bytes[i] == 0) return error(path + " is not a text file (" + size + " bytes).");
        String text = new String(bytes, StandardCharsets.UTF_8);
        if (size > MAX_READ) text += "\n[file cut: first " + MAX_READ + " of " + size + " bytes; use run_command with head/tail/sed for the rest]";
        return text(text);
    }

    private static JSONObject writeFile(String path, String content, boolean append) throws Exception {
        if (path.trim().isEmpty()) return error("path is empty");
        File file = toPhone(path);
        File parent = file.getParentFile();
        if (parent != null && !parent.isDirectory() && !parent.mkdirs()) return error("Cannot create the folder " + toVirtual(parent));
        try (FileOutputStream out = new FileOutputStream(file, append)) {
            out.write(content.getBytes(StandardCharsets.UTF_8));
        }
        return text((append ? "Added to " : "Wrote ") + toVirtual(file) + " (" + file.length() + " bytes)");
    }

    /** A path as the terminal sees it (~, /data/data/com.termux/…, relative to ~) to the real file. */
    static File toPhone(@Nullable String path) {
        if (path == null || path.trim().isEmpty()) path = "~";
        path = path.trim();
        if (path.equals("~")) path = VIRTUAL_HOME;
        else if (path.startsWith("~/")) path = VIRTUAL_HOME + path.substring(1);
        else if (!path.startsWith("/")) path = VIRTUAL_HOME + "/" + path;
        if (path.equals(VIRTUAL_DATA) || path.startsWith(VIRTUAL_DATA + "/"))
            path = TermuxConstants.TERMUX_INTERNAL_PRIVATE_APP_DATA_DIR_PATH + path.substring(VIRTUAL_DATA.length());
        return new File(path);
    }

    private static String toVirtual(File file) {
        String path = file.getAbsolutePath();
        String data = TermuxConstants.TERMUX_INTERNAL_PRIVATE_APP_DATA_DIR_PATH;
        if (path.equals(data) || path.startsWith(data + "/")) path = VIRTUAL_DATA + path.substring(data.length());
        return path;
    }

    private static JSONObject text(String value) throws JSONException {
        return new JSONObject().put("content", new JSONArray().put(new JSONObject().put("type", "text").put("text", value)));
    }

    private static JSONObject error(String value) throws JSONException {
        return text(value).put("isError", true);
    }
}
