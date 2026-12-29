package com.termux.app;

import android.accessibilityservice.AccessibilityService;
import android.app.Activity;
import android.app.KeyguardManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.Bitmap;
import android.os.PowerManager;
import android.provider.Settings;
import android.util.Base64;
import android.util.DisplayMetrics;
import android.view.WindowManager;

import androidx.annotation.Nullable;

import com.termux.BuildConfig;
import com.termux.shared.logger.Logger;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/**
 * Claudedroid: Claude uses the phone. A small MCP server on 127.0.0.1, with a secret token, gives
 * Claude Code tools (screenshot, read the screen, tap, swipe, type, keys, open apps) that
 * {@link ClaudedroidPhoneService} performs. Off by default; each action asks first unless the
 * user turns that off. Nothing works while the phone is locked.
 */
final class ClaudedroidPhone {

    private static final String LOG_TAG = "ClaudedroidPhone";
    private static final String PREFS = "claudedroid_phone";
    private static final String KEY_ENABLED = "enabled";
    private static final String KEY_ASK = "ask";
    /** The tools are "mcp__phone__…" in Claude Code. */
    static final String SERVER = "phone";
    /** Screenshots at most this long (pixels), so a picture costs about a thousand tokens. */
    private static final int MAX_SIDE = 1280;
    /** Tools that only look: never asked. */
    private static final String[] READ_ONLY = {"screenshot", "read_screen", "list_apps"};

    private static ServerSocket sServer;

    /** The port this app's own server listens on, or 0 (the web view leaves it out of Claude's servers). */
    static int ownPort() {
        ServerSocket server = sServer;
        return server == null || server.isClosed() ? 0 : server.getLocalPort();
    }
    private static String sToken;

    private ClaudedroidPhone() {}

    // ---------------------------------------------------------------- options

    private static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    static boolean isEnabled(Context context) {
        return prefs(context).getBoolean(KEY_ENABLED, false);
    }

    static void setEnabled(Context context, boolean on) {
        prefs(context).edit().putBoolean(KEY_ENABLED, on).apply();
        updateIndicator(context);
        ClaudedroidChat.restart(); // the tools come and go with Claude Code's next start
    }

    /** Ask before each action (tap, type…). Looking at the screen is never asked. */
    static boolean isAsk(Context context) {
        return prefs(context).getBoolean(KEY_ASK, true);
    }

    static void setAsk(Context context, boolean ask) {
        prefs(context).edit().putBoolean(KEY_ASK, ask).apply();
        ClaudedroidChat.restart();
    }

    /** On in Settings > Accessibility (the service may take a moment to start). */
    static boolean isServiceOn(Context context) {
        if (ClaudedroidPhoneService.get() != null) return true;
        String enabled = Settings.Secure.getString(context.getContentResolver(), Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
        String ours = new ComponentName(context, ClaudedroidPhoneService.class).flattenToString();
        return enabled != null && enabled.contains(ours);
    }

    static void openAccessibilitySettings(Activity activity) {
        activity.startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS));
    }

    /** The ongoing notification ("Claude can use the phone · Stop") while it can. */
    static void updateIndicator(Context context) {
        if (isEnabled(context) && ClaudedroidPhoneService.get() != null) ClaudedroidNotifications.notifyPhoneControl(context);
        else ClaudedroidNotifications.cancelPhoneControl(context);
    }

    // ---------------------------------------------------------------- Claude Code

    /** The phone's MCP server for Claude Code's config, or null when off. See {@link ClaudedroidMcp#claudeArguments}. */
    @Nullable
    static JSONObject serverConfig(Context context, int chat) throws JSONException {
        if (!isEnabled(context)) return null;
        return configFor("/mcp?" + CHAT + chat);
    }

    private static final String CHAT = "chat=";

    /** The chat that uses the screen, and when it last did. */
    private static int sUser;
    private static long sUsedAt;
    private static final long USE_MS = 60_000;

    /** Two chats on the same screen would undo each other's steps: the second one waits for the first to end, or to leave it for a while. */
    private static synchronized boolean takeScreen(int chat) {
        long now = android.os.SystemClock.elapsedRealtime();
        if (sUser != 0 && chat != sUser && now - sUsedAt < USE_MS && ClaudedroidChat.isWorking(sUser)) return false;
        sUser = chat;
        sUsedAt = now;
        return true;
    }

    /** From "POST /mcp?chat=3 HTTP/1.1". */
    private static int chatOf(String requestLine) {
        java.util.regex.Matcher chat = java.util.regex.Pattern.compile("[?&]" + CHAT + "([0-9]{1,9})\\b").matcher(requestLine);
        return chat.find() ? Integer.parseInt(chat.group(1)) : 0;
    }

    /** The phone tools that need no question: looking only, or all of them when the panel says so. */
    static String allowedTools(Context context) {
        if (!isAsk(context)) return "mcp__" + SERVER; // every tool of the server
        StringBuilder allowed = new StringBuilder();
        for (String tool : READ_ONLY) allowed.append(allowed.length() > 0 ? "," : "").append("mcp__").append(SERVER).append("__").append(tool);
        return allowed.toString();
    }

    // ---------------------------------------------------------------- server

    /** The config of a server at a path of this one ({@link ClaudedroidPower} has its own), or null. */
    @Nullable
    static JSONObject configFor(String path) throws JSONException {
        int port = ensureServer();
        if (port <= 0) return null;
        return new JSONObject()
            .put("type", "http")
            .put("url", "http://127.0.0.1:" + port + path)
            .put("headers", new JSONObject().put("Authorization", "Bearer " + sToken));
    }

    /** Starts the server once per run of the app. Returns its port, or -1. */
    private static synchronized int ensureServer() {
        if (sServer != null && !sServer.isClosed()) return sServer.getLocalPort();
        try {
            byte[] secret = new byte[24];
            new SecureRandom().nextBytes(secret);
            StringBuilder token = new StringBuilder();
            for (byte b : secret) token.append(String.format("%02x", b));
            sToken = token.toString();
            // Only this phone can connect, and only with the token.
            sServer = new ServerSocket(0, 8, InetAddress.getByName("127.0.0.1"));
            final ServerSocket server = sServer;
            Thread thread = new Thread(() -> {
                while (!server.isClosed()) {
                    try {
                        Socket socket = server.accept();
                        new Thread(() -> serve(socket), "claudedroid-phone-call").start();
                    } catch (Exception e) {
                        if (!server.isClosed()) Logger.logDebug(LOG_TAG, "accept: " + e.getMessage());
                    }
                }
            }, "claudedroid-phone-server");
            thread.setDaemon(true);
            thread.start();
            return server.getLocalPort();
        } catch (Exception e) {
            Logger.logStackTraceWithMessage(LOG_TAG, "Could not start the phone server", e);
            return -1;
        }
    }

    private static void serve(Socket socket) {
        try (Socket s = socket) {
            s.setSoTimeout(30_000);
            InputStream in = new BufferedInputStream(s.getInputStream());
            String requestLine = readLine(in);
            if (requestLine == null) return;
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
            if (!("Bearer " + sToken).equals(authorization)) {
                respond(out, 401, null);
                return;
            }
            if (!requestLine.startsWith("POST ")) {
                // No event stream (GET) and no sessions to end (DELETE).
                respond(out, requestLine.startsWith("DELETE ") ? 200 : 405, null);
                return;
            }
            if (length <= 0 || length > 1_000_000) {
                respond(out, 400, null);
                return;
            }
            byte[] body = new byte[length];
            int read = 0;
            while (read < length) {
                int count = in.read(body, read, length - read);
                if (count < 0) break;
                read += count;
            }
            JSONObject request = new JSONObject(new String(body, 0, read, StandardCharsets.UTF_8));
            JSONObject answer = handle(request, requestLine, chatOf(requestLine));
            respond(out, answer == null ? 202 : 200, answer); // a notification gets no answer
        } catch (Exception e) {
            Logger.logDebug(LOG_TAG, "call: " + e.getMessage());
        }
    }

    @Nullable
    private static String readLine(InputStream in) throws java.io.IOException {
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

    private static void respond(OutputStream out, int code, @Nullable JSONObject body) throws java.io.IOException {
        byte[] bytes = body == null ? new byte[0] : body.toString().getBytes(StandardCharsets.UTF_8);
        String status = code == 200 ? "OK" : code == 202 ? "Accepted" : code == 401 ? "Unauthorized" : code == 405 ? "Method Not Allowed" : "Bad Request";
        String head = "HTTP/1.1 " + code + " " + status + "\r\n"
            + (body != null ? "Content-Type: application/json\r\n" : "")
            + "Content-Length: " + bytes.length + "\r\nConnection: close\r\n\r\n";
        out.write(head.getBytes(StandardCharsets.ISO_8859_1));
        out.write(bytes);
        out.flush();
    }

    // ---------------------------------------------------------------- MCP

    @Nullable
    private static JSONObject handle(JSONObject request, String requestLine, int chat) throws JSONException {
        boolean power = requestLine.startsWith("POST " + ClaudedroidPower.PATH + " "), media = requestLine.startsWith("POST " + ClaudedroidMediaTools.PATH + " ");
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
                    .put("serverInfo", new JSONObject().put("name", power ? "claudedroid-power" : media ? "claudedroid-media" : "claudedroid-phone").put("version", BuildConfig.VERSION_NAME))
                    .put("instructions", power ? ClaudedroidPower.INSTRUCTIONS : media ? ClaudedroidMediaTools.INSTRUCTIONS : INSTRUCTIONS);
                break;
            case "ping":
                result = new JSONObject();
                break;
            case "tools/list":
                result = new JSONObject().put("tools", power ? ClaudedroidPower.tools() : media ? ClaudedroidMediaTools.tools() : tools());
                break;
            case "tools/call":
                result = power ? ClaudedroidPower.call(params.optString("name"), params.optJSONObject("arguments"))
                    : media ? ClaudedroidMediaTools.call(ClaudedroidChat.appContext(), params.optString("name"), params.optJSONObject("arguments"))
                    : call(params.optString("name"), params.optJSONObject("arguments"), chat);
                break;
            default:
                return new JSONObject().put("jsonrpc", "2.0").put("id", id)
                    .put("error", new JSONObject().put("code", -32601).put("message", "Unknown method " + method));
        }
        return new JSONObject().put("jsonrpc", "2.0").put("id", id).put("result", result);
    }

    private static final String INSTRUCTIONS = "These tools control the Android phone this chat runs on (Claudedroid). "
        + "Look first: call screenshot (or read_screen, cheaper and exact) before acting, and again after acting to check the result. "
        + "Coordinates are the screenshot's pixels; read_screen gives the same coordinates. "
        + "Prefer open_app to open an app. To write, tap the text field, then use type. "
        + "battery, copy, share_file and set_alarm do not need the screen: use them instead of opening apps for that. "
        + "Before sending a message, posting, buying, paying, deleting or changing settings, ask the user in the chat and wait. "
        + "Never type passwords, card numbers or codes; ask the user to do it. Stop if the phone is locked.";

    static JSONArray tools() throws JSONException {
        JSONArray tools = new JSONArray();
        tools.put(tool("screenshot", "Takes a picture of the phone's screen. Coordinates for tap and swipe are this picture's pixels.",
            new JSONObject(), true));
        tools.put(tool("read_screen", "Lists the texts, buttons and fields on screen with their center coordinates (in screenshot pixels). Exact and cheaper than a screenshot.",
            new JSONObject(), true));
        tools.put(tool("tap", "Taps the screen at x, y (screenshot pixels).",
            new JSONObject().put("x", number("x")).put("y", number("y")), false, "x", "y"));
        tools.put(tool("long_press", "Presses and holds at x, y (screenshot pixels).",
            new JSONObject().put("x", number("x")).put("y", number("y")), false, "x", "y"));
        tools.put(tool("swipe", "Swipes from x1, y1 to x2, y2 (screenshot pixels), for example to scroll. duration_ms is optional (default 350).",
            new JSONObject().put("x1", number("start x")).put("y1", number("start y")).put("x2", number("end x")).put("y2", number("end y"))
                .put("duration_ms", number("duration in milliseconds")), false, "x1", "y1", "x2", "y2"));
        tools.put(tool("type", "Writes text in the focused text field (tap it first). Replaces its text unless append is true; submit presses the keyboard's Enter/Send.",
            new JSONObject().put("text", new JSONObject().put("type", "string"))
                .put("append", new JSONObject().put("type", "boolean")).put("submit", new JSONObject().put("type", "boolean")), false, "text"));
        tools.put(tool("press", "Presses a system key: back, home, recents, notifications or quick_settings.",
            new JSONObject().put("key", new JSONObject().put("type", "string")
                .put("enum", new JSONArray().put("back").put("home").put("recents").put("notifications").put("quick_settings"))), false, "key"));
        tools.put(tool("open_app", "Opens an app by its name (as on the home screen) or its package.",
            new JSONObject().put("name", new JSONObject().put("type", "string")), false, "name"));
        tools.put(tool("list_apps", "Lists the apps that can be opened: name and package.", new JSONObject(), true));
        ClaudedroidDevice.addTools(tools);
        return tools;
    }

    private static JSONObject number(String description) throws JSONException {
        return new JSONObject().put("type", "number").put("description", description);
    }

    static JSONObject tool(String name, String description, JSONObject properties, boolean readOnly, String... required)
        throws JSONException {
        JSONObject schema = new JSONObject().put("type", "object").put("properties", properties);
        if (required.length > 0) schema.put("required", new JSONArray(java.util.Arrays.asList(required)));
        return new JSONObject().put("name", name).put("description", description).put("inputSchema", schema)
            .put("annotations", new JSONObject().put("readOnlyHint", readOnly));
    }

    // ---------------------------------------------------------------- tools

    private static JSONObject call(String name, @Nullable JSONObject arguments, int chat) throws JSONException {
        Context context = ClaudedroidChat.appContext();
        if (context == null || !isEnabled(context))
            return error("Phone control is off in Claudedroid (chat panel > Phone control).");
        boolean screen = ClaudedroidDevice.has(name) ? ClaudedroidDevice.usesScreen(name) : !java.util.Arrays.asList(READ_ONLY).contains(name);
        if (screen && !takeScreen(chat))
            return error("Another chat of Claudedroid is using the phone's screen now. Do something else meanwhile, or tell the user and stop.");
        keepScreenOn(context);
        return run(context, name, arguments, "Ask the user to turn it on from the chat panel.");
    }

    /** While Claude uses the phone nobody touches it: it would lock itself, and Claude could not go on. */
    @Nullable private static PowerManager.WakeLock sScreenLock;
    /** Claude can think or do something else for a while between two uses of the screen. */
    private static final long SCREEN_ON_MS = 5 * 60_000;

    @SuppressWarnings("deprecation") // the other way needs a window of this app in front
    private static synchronized void keepScreenOn(Context context) {
        if (isLocked(context)) return;
        if (sScreenLock == null) {
            sScreenLock = ((PowerManager) context.getSystemService(Context.POWER_SERVICE)).newWakeLock(PowerManager.SCREEN_DIM_WAKE_LOCK, "claudedroid:screen");
            sScreenLock.setReferenceCounted(false);
        }
        sScreenLock.acquire(SCREEN_ON_MS);
    }

    /** Claude ended: the screen turns off when the phone says, as always. */
    static synchronized void letScreenSleep() {
        if (sScreenLock != null && sScreenLock.isHeld()) sScreenLock.release();
    }

    /** The accessibility service, waiting for it a little: Android takes a moment to connect it when the app starts again. */
    @Nullable
    private static ClaudedroidPhoneService awaitService(Context context) {
        for (int i = 0; i < 20 && ClaudedroidPhoneService.get() == null && isServiceOn(context); i++) ClaudedroidPhoneService.sleep(250);
        return ClaudedroidPhoneService.get();
    }

    /**
     * A phone tool called from the computer ({@link ClaudedroidPc}): the computer's Claude asks
     * its user before acting, so only the accessibility service is needed.
     */
    static JSONObject callFromPc(Context context, String name, @Nullable JSONObject arguments) throws JSONException {
        return run(context, name, arguments, "Ask the user to turn it on in Claudedroid > Use from computer.");
    }

    private static JSONObject run(Context context, String name, @Nullable JSONObject arguments, String howToTurnOn) throws JSONException {
        if (arguments == null) arguments = new JSONObject();
        if (ClaudedroidDevice.has(name))
            return "battery".equals(name) || !isLocked(context) ? ClaudedroidDevice.run(context, name, arguments) : error(LOCKED);
        ClaudedroidPhoneService service = awaitService(context);
        if (service == null)
            return error("Claudedroid is not on in the phone's Settings > Accessibility. " + howToTurnOn);
        if (isLocked(context)) return error(LOCKED);

        float scale = scale(context);
        switch (name) {
            case "screenshot": {
                StringBuilder reason = new StringBuilder();
                Bitmap screen = service.screenshot(reason);
                if (screen == null) return error("No screenshot: " + reason);
                int width = Math.round(screen.getWidth() * scale), height = Math.round(screen.getHeight() * scale);
                Bitmap small = scale < 1 ? Bitmap.createScaledBitmap(screen, width, height, true) : screen;
                ByteArrayOutputStream jpeg = new ByteArrayOutputStream();
                small.compress(Bitmap.CompressFormat.JPEG, 70, jpeg);
                return new JSONObject().put("content", new JSONArray()
                    .put(new JSONObject().put("type", "image").put("mimeType", "image/jpeg")
                        .put("data", Base64.encodeToString(jpeg.toByteArray(), Base64.NO_WRAP)))
                    .put(text("Screen " + width + "×" + height + " (coordinates for tap/swipe are these pixels).")));
            }
            case "read_screen":
                return ok(service.readScreen(scale));
            case "tap":
            case "long_press": {
                float x = (float) arguments.optDouble("x", -1) / scale, y = (float) arguments.optDouble("y", -1) / scale;
                if (x < 0 || y < 0) return error("x and y are needed.");
                boolean done = service.gesture(x, y, x, y, name.equals("tap") ? 60 : 800);
                ClaudedroidPhoneService.sleep(700); // the screen reacts
                return done ? ok((name.equals("tap") ? "Tapped" : "Long-pressed") + " at (" + arguments.optInt("x") + ", " + arguments.optInt("y") + ").")
                    : error("Android did not perform the gesture.");
            }
            case "swipe": {
                float x1 = (float) arguments.optDouble("x1", -1) / scale, y1 = (float) arguments.optDouble("y1", -1) / scale;
                float x2 = (float) arguments.optDouble("x2", -1) / scale, y2 = (float) arguments.optDouble("y2", -1) / scale;
                if (x1 < 0 || y1 < 0 || x2 < 0 || y2 < 0) return error("x1, y1, x2 and y2 are needed.");
                long duration = Math.max(50, Math.min(5000, arguments.optLong("duration_ms", 350)));
                boolean done = service.gesture(x1, y1, x2, y2, duration);
                ClaudedroidPhoneService.sleep(700);
                return done ? ok("Swiped.") : error("Android did not perform the gesture.");
            }
            case "type": {
                String failure = service.type(arguments.optString("text"), arguments.optBoolean("append"), arguments.optBoolean("submit"));
                ClaudedroidPhoneService.sleep(400);
                return failure == null ? ok("Typed.") : error("Could not type: " + failure + ".");
            }
            case "press": {
                int action;
                switch (arguments.optString("key")) {
                    case "back": action = AccessibilityService.GLOBAL_ACTION_BACK; break;
                    case "home": action = AccessibilityService.GLOBAL_ACTION_HOME; break;
                    case "recents": action = AccessibilityService.GLOBAL_ACTION_RECENTS; break;
                    case "notifications": action = AccessibilityService.GLOBAL_ACTION_NOTIFICATIONS; break;
                    case "quick_settings": action = AccessibilityService.GLOBAL_ACTION_QUICK_SETTINGS; break;
                    default: return error("key must be back, home, recents, notifications or quick_settings.");
                }
                boolean done = service.globalAction(action);
                ClaudedroidPhoneService.sleep(700);
                return done ? ok("Pressed " + arguments.optString("key") + ".") : error("Android did not press it.");
            }
            case "open_app":
                return openApp(service, arguments.optString("name").trim());
            case "list_apps": {
                StringBuilder list = new StringBuilder();
                for (String[] app : apps(context)) list.append(app[0]).append(" — ").append(app[1]).append('\n');
                return ok(list.toString().trim());
            }
            default:
                return error("Unknown tool " + name + ".");
        }
    }

    private static final String LOCKED = "The phone is locked. Ask the user to unlock it; do not try to unlock it.";

    private static boolean isLocked(Context context) {
        KeyguardManager keyguard = (KeyguardManager) context.getSystemService(Context.KEYGUARD_SERVICE);
        return keyguard != null && keyguard.isKeyguardLocked();
    }

    /** Screenshot pixels per screen pixel: the long side at most {@link #MAX_SIDE}. */
    private static float scale(Context context) {
        DisplayMetrics metrics = new DisplayMetrics();
        WindowManager window = (WindowManager) context.getSystemService(Context.WINDOW_SERVICE);
        //noinspection deprecation
        window.getDefaultDisplay().getRealMetrics(metrics);
        int longSide = Math.max(metrics.widthPixels, metrics.heightPixels);
        return longSide > MAX_SIDE ? MAX_SIDE / (float) longSide : 1f;
    }

    /** Apps with an icon on the home screen: {name, package}, by name. */
    private static List<String[]> apps(Context context) {
        PackageManager manager = context.getPackageManager();
        Intent launcher = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
        List<String[]> apps = new ArrayList<>();
        for (ResolveInfo info : manager.queryIntentActivities(launcher, 0)) {
            String label = String.valueOf(info.loadLabel(manager));
            String pkg = info.activityInfo.packageName;
            boolean seen = false;
            for (String[] app : apps) if (app[1].equals(pkg)) seen = true;
            if (!seen) apps.add(new String[]{label, pkg});
        }
        Collections.sort(apps, (a, b) -> a[0].compareToIgnoreCase(b[0]));
        return apps;
    }

    private static JSONObject openApp(ClaudedroidPhoneService service, String name) throws JSONException {
        if (name.isEmpty()) return error("name is needed.");
        String wanted = name.toLowerCase(Locale.ROOT);
        String[] found = null;
        for (String[] app : apps(service)) {
            if (app[1].equalsIgnoreCase(name) || app[0].equalsIgnoreCase(name)) {
                found = app;
                break;
            }
            if (found == null && app[0].toLowerCase(Locale.ROOT).contains(wanted)) found = app;
        }
        if (found == null) return error("No app called \"" + name + "\". Use list_apps.");
        Intent intent = service.getPackageManager().getLaunchIntentForPackage(found[1]);
        if (intent == null) return error("\"" + found[0] + "\" cannot be opened.");
        service.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        ClaudedroidPhoneService.sleep(1500); // the app opens
        return ok("Opened " + found[0] + " (" + found[1] + ").");
    }

    private static JSONObject text(String value) throws JSONException {
        return new JSONObject().put("type", "text").put("text", value);
    }

    static JSONObject ok(String value) throws JSONException {
        return new JSONObject().put("content", new JSONArray().put(text(value)));
    }

    static JSONObject error(String value) throws JSONException {
        return ok(value).put("isError", true);
    }
}
