package com.termux.app;

import android.content.Context;

import androidx.annotation.Nullable;

import com.termux.R;
import com.termux.shared.termux.TermuxConstants;
import com.termux.shared.termux.shell.ClaudedroidProot;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * Claudedroid: what Claude Code's tools do and return, as text for the chat, its notifications and
 * the web page.
 */
final class ClaudedroidToolText {

    private ClaudedroidToolText() {}

    /** Tool input and output kept in the saved chat (the detail view), per tool call. */
    static final int MAX_SAVED_DETAIL = 8000;

    /** Whether a tool's result only says (to Claude) that the user stopped it. */
    static boolean isStopped(String output) {
        return output.startsWith("The user doesn't want to proceed with this tool use");
    }

    /** A tool result is a text or a list of blocks (text, image...). */
    static String resultText(@Nullable Object content) {
        if (content instanceof String) return (String) content;
        if (!(content instanceof JSONArray)) return "";
        StringBuilder text = new StringBuilder();
        JSONArray blocks = (JSONArray) content;
        for (int i = 0; i < blocks.length(); i++) {
            JSONObject block = blocks.optJSONObject(i);
            if (block == null) continue;
            if ("text".equals(block.optString("type"))) text.append(block.optString("text")).append('\n');
            else text.append('[').append(block.optString("type")).append("]\n");
        }
        return text.toString().trim();
    }

    /** A tool's input to keep: its long texts are cut one by one, so it can still be read as JSON. */
    static String limitInput(JSONObject input) {
        if (input.toString().length() <= MAX_SAVED_DETAIL) return input.toString();
        try {
            JSONObject copy = new JSONObject(input.toString());
            for (java.util.Iterator<String> keys = input.keys(); keys.hasNext(); ) {
                String key = keys.next();
                if (input.opt(key) instanceof String) copy.put(key, limit(input.optString(key)));
            }
            return copy.toString().length() > 4 * MAX_SAVED_DETAIL ? limit(input.toString()) : copy.toString();
        } catch (JSONException e) {
            return limit(input.toString());
        }
    }

    static String limit(String text) {
        return text.length() > MAX_SAVED_DETAIL ? text.substring(0, MAX_SAVED_DETAIL) + "\n…" : text;
    }

    /** The first question of an AskUserQuestion input, for the notification. */
    static String firstQuestion(@Nullable JSONObject input) {
        JSONArray questions = input == null ? null : input.optJSONArray("questions");
        JSONObject first = questions == null ? null : questions.optJSONObject(0);
        return first == null ? "" : first.optString("question");
    }

    static final String PHONE_TOOL = "mcp__" + ClaudedroidPhone.SERVER + "__";

    /** "mcp__phone__tap" → "Phone · tap", in the app's language; other tools keep their name. */
    static String toolLabel(Context context, String name) {
        if (ClaudedroidPower.isTool(name)) return ClaudedroidPower.label(name);
        if (!name.startsWith(PHONE_TOOL)) {
            // A server of the panel: "mcp__github__create_issue" → "github · create_issue".
            if (name.startsWith("mcp__")) {
                int split = name.indexOf("__", 5);
                if (split > 5) return name.substring(5, split) + " · " + name.substring(split + 2);
            }
            return name;
        }
        int action;
        switch (name.substring(PHONE_TOOL.length())) {
            case "screenshot": action = R.string.claudedroid_phone_tool_screenshot; break;
            case "read_screen": action = R.string.claudedroid_phone_tool_read; break;
            case "tap": action = R.string.claudedroid_phone_tool_tap; break;
            case "long_press": action = R.string.claudedroid_phone_tool_long_press; break;
            case "swipe": action = R.string.claudedroid_phone_tool_swipe; break;
            case "type": action = R.string.claudedroid_phone_tool_type; break;
            case "press": action = R.string.claudedroid_phone_tool_press; break;
            case "open_app": action = R.string.claudedroid_phone_tool_open; break;
            case "list_apps": action = R.string.claudedroid_phone_tool_apps; break;
            case "battery": action = R.string.claudedroid_phone_tool_battery; break;
            case "copy": action = R.string.claudedroid_phone_tool_copy; break;
            case "share_file": action = R.string.claudedroid_phone_tool_share; break;
            case "set_alarm": action = R.string.claudedroid_phone_tool_alarm; break;
            default: return name;
        }
        return ClaudedroidLocale.getString(context, R.string.claudedroid_phone_tool,
            ClaudedroidLocale.getString(context, action));
    }

    /** Short description of a tool call: the file, command, pattern or address it works on. */
    static String describeTool(@Nullable JSONObject input) {
        String value = describeWhole(input);
        return value.length() > 400 ? value.substring(0, 400) + "…" : value;
    }

    /** The same without cutting it: what is approved has to be readable in full. */
    static String describeWhole(@Nullable JSONObject input) {
        if (input == null) return "";
        String numbers = describeNumbers(input);
        if (numbers != null) return numbers;
        for (String key : new String[]{"command", "file_path", "notebook_path", "pattern", "url", "query", "description", "prompt", "text", "name", "key", "path"}) {
            String value = input.optString(key, "");
            if (!value.isEmpty()) return shortenPath(value);
        }
        return "";
    }

    /** The phone's tools: where it taps, or an alarm. Null with anything else in it: another tool's x and y could hide the rest. */
    @Nullable
    static String describeNumbers(JSONObject input) {
        if (hasOnly(input, "x", "y")) return "(" + input.optInt("x") + ", " + input.optInt("y") + ")";
        if (hasOnly(input, "x1", "y1", "x2", "y2", "duration_ms"))
            return "(" + input.optInt("x1") + ", " + input.optInt("y1") + ") → (" + input.optInt("x2") + ", " + input.optInt("y2") + ")";
        if (!hasOnly(input, "hour", "minute", "label")) return null;
        String label = input.optString("label").trim();
        return String.format(java.util.Locale.US, "%02d:%02d", input.optInt("hour"), input.optInt("minute")) + (label.isEmpty() ? "" : " · " + label);
    }

    /** The first two of the keys, and none that is not one of them. */
    private static boolean hasOnly(JSONObject input, String... keys) {
        if (!input.has(keys[0]) || !input.has(keys[1])) return false;
        int known = 0;
        for (String key : keys) if (input.has(key)) known++;
        return known == input.length();
    }

    /** Lines a permission request shows, in the chat and in its notification. */
    static final int SHOWN_LINES = 8;

    /** Whether all of a text is seen in those lines: a command can be short and have many. */
    static boolean isShownWhole(CharSequence text) {
        int lines = 0;
        for (String line : text.toString().split("\n", -1)) lines += Math.max(1, (line.length() + 29) / 30); // letters in one, at least
        return lines <= SHOWN_LINES;
    }

    /** The home folder as "~", as the terminal shows it. */
    static String shortenPath(String value) {
        // Claude Code runs in proot and sees /data/data/com.termux/files/home; the app the real path.
        String home = TermuxConstants.TERMUX_HOME_DIR_PATH;
        return value.replace(home, "~").replace(ClaudedroidProot.toVirtualPath(home), "~");
    }

    /** A tool's input as text: "command: …", one after the other. */
    static String readable(JSONObject input) {
        StringBuilder text = new StringBuilder();
        for (java.util.Iterator<String> keys = input.keys(); keys.hasNext(); ) {
            String key = keys.next();
            text.append(key).append(": ").append(shortenPath(String.valueOf(input.opt(key)))).append('\n');
        }
        return text.toString().trim();
    }
}
