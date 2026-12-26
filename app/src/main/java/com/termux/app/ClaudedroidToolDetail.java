package com.termux.app;

import android.app.Activity;
import android.app.AlertDialog;
import android.graphics.Typeface;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.style.ForegroundColorSpan;
import android.text.style.StyleSpan;
import android.util.TypedValue;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.annotation.Nullable;

import com.termux.R;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.util.Iterator;

/**
 * Claudedroid: what a tool call did, shown when its line in the chat is tapped. File edits as a
 * diff (removed lines in red, added in green), commands with their output, anything else as its
 * input and result.
 */
final class ClaudedroidToolDetail {

    /** Lines shown per block: a whole file would make the dialog slow. */
    private static final int MAX_LINES = 400;
    /** The same for what is asked to be allowed: that has to be readable, even if it takes a moment. */
    private static final int MAX_REQUEST_LINES = 3000;

    private ClaudedroidToolDetail() {}

    static void show(Activity activity, ClaudedroidChat.Item item) {
        ClaudedroidChat chat = ClaudedroidChat.get(activity);
        if (chat.isRunning(item.taskId)) {
            ClaudedroidTaskOutput.show(activity, item.taskId, "$ " + item.text);
            return;
        }
        int secondary = ClaudedroidTheme.color(activity, R.attr.cdTextSecondary);

        SpannableStringBuilder text = new SpannableStringBuilder();
        JSONObject input = null;
        try {
            if (item.toolInput != null) input = new JSONObject(item.toolInput);
        } catch (Exception ignored) {}

        String tool = item.tool == null ? "" : item.tool;
        if (input == null) text.append(item.text);
        else input(activity, text, tool, input, MAX_LINES);

        if (item.output != null && !item.output.isEmpty()) {
            text.append("\n");
            header(text, activity.getString(item.toolError ? R.string.claudedroid_tool_detail_error : R.string.claudedroid_tool_detail_result), secondary);
            int start = text.length();
            text.append(lines(ClaudedroidToolText.shortenPath(item.output), MAX_LINES));
            if (item.toolError) text.setSpan(new ForegroundColorSpan(removed(activity)), start, text.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        } else if (item.output == null || item.toolError) {
            if (item.agentLog != null && item.agentLog.length() > 0) text.append("\n").append(item.agentLog);
            text.append("\n");
            colored(text, activity.getString(item.output == null ? R.string.claudedroid_tool_detail_no_result
                : R.string.claudedroid_tool_detail_cut), secondary);
        }

        AlertDialog.Builder dialog = dialog(activity, tool, text);
        File file = changedFile(item, chat.getProject().getDirectory());
        if (file != null) dialog.setNeutralButton(R.string.claudedroid_files_open, (d, w) -> ClaudedroidFiles.openAny(activity, file));
        dialog.show();
    }

    /** Everything Claude asks to do, before allowing it: the whole command, what goes into the file... */
    static void showRequest(Activity activity, ClaudedroidChat.Item item) {
        if (item.input == null) return;
        SpannableStringBuilder text = new SpannableStringBuilder();
        input(activity, text, item.toolName == null ? "" : item.toolName, item.input, MAX_REQUEST_LINES);
        dialog(activity, item.tool, text).show();
    }

    private static AlertDialog.Builder dialog(Activity activity, String title, CharSequence text) {
        TextView view = new TextView(activity);
        view.setText(text);
        view.setTypeface(Typeface.MONOSPACE);
        view.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        view.setTextColor(ClaudedroidTheme.color(activity, R.attr.cdText));
        view.setTextIsSelectable(true);
        int padding = Math.round(20 * activity.getResources().getDisplayMetrics().density);
        view.setPadding(padding, padding / 2, padding, padding / 2);
        ScrollView scroll = new ScrollView(activity);
        scroll.addView(view);
        return new AlertDialog.Builder(activity)
            .setTitle(title)
            .setView(scroll)
            .setPositiveButton(R.string.claudedroid_close, null);
    }

    /** What git says that changed, with the colors of the changes. More than {@link #MAX_DIFF_LINES} lines are left out. */
    static AlertDialog.Builder diff(Activity activity, String title, String diff) {
        int added = added(activity), removed = removed(activity), secondary = ClaudedroidTheme.color(activity, R.attr.cdTextSecondary);
        SpannableStringBuilder text = new SpannableStringBuilder();
        String[] lines = diff.trim().split("\n", -1);
        boolean header = false; // before the first change of each file
        for (int i = 0; i < Math.min(lines.length, MAX_DIFF_LINES); i++) {
            String line = lines[i];
            if (line.startsWith("diff ")) header = true;
            else if (line.startsWith("@@")) header = false;
            if (header || line.startsWith("@@")) colored(text, line + "\n", secondary);
            else if (line.startsWith("+")) colored(text, line + "\n", added);
            else if (line.startsWith("-")) colored(text, line + "\n", removed);
            else text.append(line).append("\n");
        }
        if (lines.length > MAX_DIFF_LINES) colored(text, "… (+" + (lines.length - MAX_DIFF_LINES) + ")", secondary);
        return dialog(activity, title, text);
    }

    private static final int MAX_DIFF_LINES = 1500;

    private static boolean light(Activity activity) {
        return ClaudedroidTheme.LIGHT.equals(ClaudedroidTheme.get(activity));
    }

    static int removed(Activity activity) {
        return light(activity) ? 0xFFCF222E : 0xFFF85149;
    }

    static int added(Activity activity) {
        return light(activity) ? 0xFF1A7F37 : 0xFF3FB950;
    }

    /** What a tool was asked to do: a diff for the files, the command, or each field. */
    private static void input(Activity activity, SpannableStringBuilder text, String tool, JSONObject input, int max) {
        int added = added(activity);
        int removed = removed(activity);
        int secondary = ClaudedroidTheme.color(activity, R.attr.cdTextSecondary);
        if ("Edit".equals(tool)) {
            header(text, ClaudedroidToolText.shortenPath(input.optString("file_path")), secondary);
            diff(text, input.optString("old_string"), input.optString("new_string"), added, removed, max);
        } else if ("MultiEdit".equals(tool)) {
            header(text, ClaudedroidToolText.shortenPath(input.optString("file_path")), secondary);
            JSONArray edits = input.optJSONArray("edits");
            for (int i = 0; edits != null && i < edits.length(); i++) {
                JSONObject edit = edits.optJSONObject(i);
                if (edit == null) continue;
                if (i > 0) text.append("\n");
                diff(text, edit.optString("old_string"), edit.optString("new_string"), added, removed, max);
            }
        } else if ("Write".equals(tool)) {
            header(text, ClaudedroidToolText.shortenPath(input.optString("file_path")), secondary);
            diff(text, "", input.optString("content"), added, removed, max);
        } else if ("Bash".equals(tool)) {
            colored(text, "$ " + input.optString("command") + "\n", secondary);
        } else {
            for (Iterator<String> keys = input.keys(); keys.hasNext(); ) {
                String key = keys.next();
                colored(text, key + ": ", secondary);
                text.append(lines(ClaudedroidToolText.shortenPath(String.valueOf(input.opt(key))), max)).append("\n");
            }
        }
    }

    /** The file a tool call created or changed, if it is still there. */
    @Nullable
    static File changedFile(ClaudedroidChat.Item item, File project) {
        if (item.output == null || item.toolError || item.tool == null) return null;
        switch (item.tool) {
            case "Write":
            case "Edit":
            case "MultiEdit":
            case "NotebookEdit":
                File file = ClaudedroidFileLinks.resolve(item.text.toString(), project);
                return file != null && file.isFile() ? file : null;
            default:
                return null;
        }
    }

    private static void diff(SpannableStringBuilder text, String before, String after, int added, int removed, int max) {
        if (!before.isEmpty()) prefixed(text, before, "- ", removed, max);
        if (!after.isEmpty()) prefixed(text, after, "+ ", added, max);
    }

    private static void prefixed(SpannableStringBuilder text, String value, String prefix, int color, int max) {
        int start = text.length();
        String[] lines = value.split("\n", -1);
        int count = Math.min(lines.length, max);
        for (int i = 0; i < count; i++) text.append(prefix).append(lines[i]).append("\n");
        if (lines.length > count) text.append(prefix).append("… (+").append(String.valueOf(lines.length - count)).append(")\n");
        text.setSpan(new ForegroundColorSpan(color), start, text.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
    }

    private static void header(SpannableStringBuilder text, String value, int color) {
        int start = text.length();
        text.append(value).append("\n");
        text.setSpan(new ForegroundColorSpan(color), start, text.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        text.setSpan(new StyleSpan(Typeface.BOLD), start, text.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
    }

    private static void colored(SpannableStringBuilder text, String value, int color) {
        int start = text.length();
        text.append(value);
        text.setSpan(new ForegroundColorSpan(color), start, text.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
    }

    private static String lines(String value, int max) {
        String[] lines = value.split("\n", -1);
        if (lines.length <= max) return value;
        StringBuilder text = new StringBuilder();
        for (int i = 0; i < max; i++) text.append(lines[i]).append('\n');
        return text.append("… (+").append(lines.length - max).append(")").toString();
    }
}
