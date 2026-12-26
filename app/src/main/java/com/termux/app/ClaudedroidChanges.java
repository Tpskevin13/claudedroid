package com.termux.app;

import android.app.Activity;
import android.app.AlertDialog;

import androidx.annotation.Nullable;

import com.termux.R;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Claudedroid: the files Claude created and changed in a chat, and what it changed in each one. It
 * comes from what its tools say they did, so it needs no Git; what a command changes is not here.
 */
final class ClaudedroidChanges {

    /** What one tool call did to a file. */
    static final class Change {
        final String path;
        final boolean created;
        final int added, removed;
        /** Its lines, with "+", "-" or a space first and "@@" before each piece. Empty: too old, no longer kept. */
        final String diff;

        Change(String path, boolean created, int added, int removed, String diff) {
            this.path = path;
            this.created = created;
            this.added = added;
            this.removed = removed;
            this.diff = diff;
        }

        /** @param whole with the lines, that are most of what a chat takes. */
        JSONObject toJson(boolean whole) throws JSONException {
            JSONObject json = new JSONObject().put("path", path).put("added", added).put("removed", removed);
            if (created) json.put("created", true);
            if (whole) json.put("diff", diff);
            return json;
        }

        static Change of(JSONObject json) {
            return new Change(json.optString("path"), json.optBoolean("created"), json.optInt("added"), json.optInt("removed"), json.optString("diff"));
        }
    }

    /** All that was done to a file. */
    static final class Changed {
        final String path;
        final List<Change> changes = new ArrayList<>();
        boolean created;
        int added, removed;

        Changed(String path) {
            this.path = path;
        }

        String diff() {
            StringBuilder diff = new StringBuilder();
            for (Change change : changes) if (!change.diff.isEmpty()) diff.append(change.diff.startsWith("@@") ? "" : "@@\n").append(change.diff).append("\n\n");
            return diff.toString();
        }
    }

    private ClaudedroidChanges() {}

    /** What Claude Code says that Write and Edit did (tool_use_result), or null when it is something else. */
    @Nullable
    static Change ofResult(@Nullable JSONObject result) {
        JSONArray pieces = result == null ? null : result.optJSONArray("structuredPatch");
        String path = result == null ? "" : result.optString("filePath");
        if (pieces == null || path.isEmpty()) return null;
        boolean created = "create".equals(result.optString("type"));
        if (created && pieces.length() == 0) return of(path, true, "", result.optString("content"));
        StringBuilder diff = new StringBuilder();
        int added = 0, removed = 0;
        for (int i = 0; i < pieces.length(); i++) {
            JSONObject piece = pieces.optJSONObject(i);
            JSONArray lines = piece == null ? null : piece.optJSONArray("lines");
            if (lines == null) continue;
            diff.append("@@ -").append(piece.optInt("oldStart")).append(" +").append(piece.optInt("newStart")).append(" @@\n");
            for (int j = 0; j < lines.length(); j++) {
                String line = lines.optString(j);
                if (line.startsWith("+")) added++;
                else if (line.startsWith("-")) removed++;
                diff.append(line).append('\n');
            }
        }
        return added + removed == 0 ? null : new Change(path, created, added, removed, limit(diff));
    }

    /** From what the tool was asked: chats saved before v3.9 have only that. */
    @Nullable
    private static Change ofInput(ClaudedroidChat.Item item) {
        if (item.toolInput == null) return null;
        try {
            JSONObject input = new JSONObject(item.toolInput);
            String path = input.optString("file_path", input.optString("notebook_path"));
            if (path.isEmpty()) return null;
            switch (item.tool) {
                case "Write": return of(path, false, "", input.optString("content"));
                case "Edit": return of(path, false, input.optString("old_string"), input.optString("new_string"));
                case "NotebookEdit": return of(path, false, "", input.optString("new_source"));
                case "MultiEdit": {
                    JSONArray edits = input.optJSONArray("edits");
                    StringBuilder diff = new StringBuilder();
                    int added = 0, removed = 0;
                    for (int i = 0; edits != null && i < edits.length(); i++) {
                        JSONObject edit = edits.optJSONObject(i);
                        Change change = edit == null ? null : of(path, false, edit.optString("old_string"), edit.optString("new_string"));
                        if (change == null) continue;
                        added += change.added;
                        removed += change.removed;
                        diff.append("@@\n").append(change.diff);
                    }
                    return added + removed == 0 ? null : new Change(path, false, added, removed, limit(diff));
                }
                default: return null;
            }
        } catch (JSONException e) {
            return null; // it was too long, and is cut
        }
    }

    @Nullable
    private static Change of(String path, boolean created, String before, String after) {
        StringBuilder diff = new StringBuilder();
        int removed = lines(diff, '-', before), added = lines(diff, '+', after);
        return added + removed == 0 && !created ? null : new Change(path, created, added, removed, limit(diff));
    }

    private static int lines(StringBuilder diff, char mark, String text) {
        if (text.isEmpty()) return 0;
        String[] lines = (text.endsWith("\n") ? text.substring(0, text.length() - 1) : text).split("\n", -1);
        for (String line : lines) diff.append(mark).append(line).append('\n');
        return lines.length;
    }

    /** Cut at the end of a line. */
    private static String limit(StringBuilder diff) {
        if (diff.length() <= ClaudedroidToolText.MAX_SAVED_DETAIL) return diff.toString();
        return diff.substring(0, diff.lastIndexOf("\n", ClaudedroidToolText.MAX_SAVED_DETAIL) + 1) + "@@ … @@\n";
    }

    /** The files of a chat, the last one changed first. */
    static List<Changed> list(List<ClaudedroidChat.Item> items) {
        Map<String, Changed> files = new LinkedHashMap<>();
        for (ClaudedroidChat.Item item : items) {
            if (item.type != ClaudedroidChat.Type.TOOL || item.tool == null || item.undone) continue;
            List<Change> changes = item.changes;
            if (changes.isEmpty()) {
                Change change = item.output == null || item.output.isEmpty() || item.toolError ? null : ofInput(item);
                if (change == null) continue;
                changes = Collections.singletonList(change);
            }
            for (Change change : changes) {
                String path = ClaudedroidToolText.shortenPath(change.path);
                Changed file = files.remove(path); // to the end
                if (file == null) file = new Changed(path);
                file.changes.add(change);
                file.created |= change.created;
                file.added += change.added;
                file.removed += change.removed;
                files.put(path, file);
            }
        }
        List<Changed> list = new ArrayList<>(files.values());
        Collections.reverse(list);
        return list;
    }

    /** "3 files · +40 −12", or null when Claude changed none. */
    @Nullable
    static String summary(Activity activity, List<Changed> files) {
        if (files.isEmpty()) return null;
        int added = 0, removed = 0;
        for (Changed file : files) {
            added += file.added;
            removed += file.removed;
        }
        return activity.getResources().getQuantityString(R.plurals.claudedroid_changes_count, files.size(), files.size(), added, removed);
    }

    static void show(Activity activity, ClaudedroidChat chat) {
        List<Changed> files = list(chat.getItems());
        File project = chat.getProject().getDirectory();
        ClaudedroidSheet sheet = new ClaudedroidSheet(activity, activity.getString(R.string.claudedroid_changes_title));
        for (Changed file : files) {
            int slash = file.path.lastIndexOf('/');
            String detail = "+" + file.added + " −" + file.removed + (slash > 0 ? " · " + file.path.substring(0, slash) : "");
            if (file.created) detail = activity.getString(R.string.claudedroid_changes_new) + " · " + detail;
            sheet.option(file.path.substring(slash + 1), detail, false, () -> show(activity, file, project))
                .icon(file.created ? R.drawable.claudedroid_ic_plus : R.drawable.claudedroid_ic_file);
        }
        sheet.note(activity.getString(R.string.claudedroid_changes_note)).show();
    }

    private static void show(Activity activity, Changed changed, File project) {
        String diff = changed.diff();
        AlertDialog.Builder dialog = ClaudedroidToolDetail.diff(activity, changed.path.substring(changed.path.lastIndexOf('/') + 1),
            diff.isEmpty() ? activity.getString(R.string.claudedroid_changes_old) : diff);
        File file = ClaudedroidFileLinks.resolve(changed.path, project);
        if (file != null && file.isFile())
            dialog.setNeutralButton(R.string.claudedroid_files_open, (d, w) -> ClaudedroidFiles.openAny(activity, file));
        dialog.show();
    }
}
