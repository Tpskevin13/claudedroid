package com.termux.app;

import android.app.Activity;
import android.app.AlertDialog;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.Nullable;

import com.termux.R;
import com.termux.shared.termux.TermuxConstants;

import org.json.JSONObject;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Claudedroid: Claude Code's skills (instructions for a task, that Claude reads when it needs them
 * or with "/name") and agents (helpers with their own instructions). Each one is a file with a
 * header between "---" lines: name, description... In ~/.claude they are for every project, in
 * .claude of a project only for that one.
 */
final class ClaudedroidSkills {

    /** A skill's file; an agent's is its name. */
    private static final String SKILL_FILE = "SKILL.md";
    /** A bigger file is not one of these. */
    private static final int MAX_BYTES = 256 * 1024;
    private static final int MAX_NAME = 64;
    /** What an agent that only reads can use. */
    private static final String READ_TOOLS = "Read, Glob, Grep";

    static final class Skill {
        final boolean agent;
        final File file;
        final String name;
        final String description;

        Skill(boolean agent, File file, String name, String description) {
            this.agent = agent;
            this.file = file;
            this.name = name;
            this.description = description;
        }

        /** What goes away with it: a skill is a folder, that can have scripts and other files. */
        File place() {
            return agent ? file : file.getParentFile();
        }
    }

    private ClaudedroidSkills() {}

    // ---------------------------------------------------------------- files

    /** @param project null for the ones of every project */
    static File folder(@Nullable ClaudedroidProjects.Project project, boolean agent) {
        File base = project == null || project.isGeneral() ? new File(TermuxConstants.TERMUX_HOME_DIR_PATH) : project.getDirectory();
        return new File(base, agent ? ".claude/agents" : ".claude/skills");
    }

    static List<Skill> list(@Nullable ClaudedroidProjects.Project project, boolean agent) {
        List<Skill> list = new ArrayList<>();
        File[] files = folder(project, agent).listFiles();
        if (files == null) return list;
        Arrays.sort(files);
        for (File place : files) {
            File file = agent ? place : new File(place, SKILL_FILE);
            if (agent && !place.getName().endsWith(".md") || !file.isFile() || file.length() > MAX_BYTES) continue;
            String text = ClaudedroidTheme.readFile(file);
            String name = field(text, "name"), fileName = agent ? place.getName().substring(0, place.getName().length() - 3) : place.getName();
            list.add(new Skill(agent, file, name.isEmpty() ? fileName : name, field(text, "description")));
        }
        return list;
    }

    /** Where the header ends, or 0 when there is none. */
    private static int headerEnd(String text) {
        Matcher header = Pattern.compile("\\A\\uFEFF?---[ \\t]*\\r?\\n(?s:.*?)^---[ \\t]*(\\r?\\n|\\z)", Pattern.MULTILINE).matcher(text);
        return header.find() ? header.end() : 0;
    }

    /** A field of the header with the lines that belong to it: a long text can take several, more to the right. */
    private static Matcher fieldLines(String header, String key) {
        return Pattern.compile("^" + key + ":[ \\t]*(.*(?:\\r?\\n(?:[ \\t]+.*|[ \\t]*(?=\\r?\\n[ \\t])))*)", Pattern.MULTILINE).matcher(header);
    }

    static String field(String text, String key) {
        Matcher lines = fieldLines(text.substring(0, headerEnd(text)), key);
        if (!lines.find()) return "";
        String value = lines.group(1).trim();
        value = value.replaceFirst("\\A[>|][-+0-9]*[ \\t]*\\r?\\n", "").replaceAll("\\s*\\r?\\n\\s*", " ").trim();
        if (value.length() > 1 && value.startsWith("\"") && value.endsWith("\"")) {
            try {
                return new JSONObject("{\"v\":" + value + "}").getString("v");
            } catch (Exception ignored) {
                return value.substring(1, value.length() - 1);
            }
        }
        if (value.length() > 1 && value.startsWith("'") && value.endsWith("'")) return value.substring(1, value.length() - 1).replace("''", "'");
        return value.replaceFirst("\\s+#.*$", "");
    }

    /** What Claude reads, after the header. */
    static String body(String text) {
        return text.substring(headerEnd(text)).trim();
    }

    /** The file with another name, description and instructions. What else its header has stays. */
    static String write(String text, String name, String description, String body, @Nullable String tools) {
        int end = headerEnd(text);
        String header = end == 0 ? "" : text.substring(text.indexOf('\n') + 1, text.lastIndexOf("---", end - 3)); // not a line of the text right after it
        header = with(header, "description", JSONObject.quote(description).replace("\\/", "/"));
        header = with(header, "name", name);
        if (tools != null) header += "tools: " + tools + "\n";
        return "---\n" + header + "---\n\n" + body.trim() + "\n";
    }

    private static String with(String header, String key, String value) {
        Matcher lines = fieldLines(header, key);
        if (!lines.find()) return key + ": " + value + "\n" + header;
        return header.substring(0, lines.start()) + key + ": " + value + header.substring(lines.end());
    }

    /** As Claude Code wants it: "Revisar código" → "revisar-codigo". Empty when nothing is left. */
    static String nameOf(String typed) {
        String name = ClaudedroidText.fold(typed).replaceAll("[^a-z0-9]+", "-").replaceAll("^-+|-+$", "");
        return name.length() > MAX_NAME ? name.substring(0, MAX_NAME).replaceAll("-+$", "") : name;
    }

    /**
     * Only a text for Claude: it runs nothing by itself, and gives no permissions. A copy that comes
     * back brings only these (it can be from anyone).
     */
    static boolean isOnlyText(String text) {
        if (Pattern.compile("!`|^\\s*```!", Pattern.MULTILINE).matcher(text).find()) return false; // commands in the text
        int end = headerEnd(text);
        if (end == 0) return !text.replace("\uFEFF", "").trim().startsWith("---"); // a header that is not like the others
        // Only the fields that are known to be harmless: "hooks", "allowed-tools" and what is still to come are not.
        String[] lines = text.substring(0, end).split("\\r?\\n");
        boolean first = true;
        for (int i = 1; i < lines.length - 1; i++) {
            if (lines[i].trim().isEmpty()) continue;
            if (!first && Character.isWhitespace(lines[i].charAt(0))) continue; // it belongs to the field before
            int colon = lines[i].indexOf(':');
            if (colon < 0 || !HARMLESS.contains(lines[i].substring(0, colon))) return false;
            first = false;
        }
        return true;
    }

    private static final List<String> HARMLESS = java.util.Arrays.asList("name", "description", "when_to_use", "argument-hint", "model", "effort",
        "tools", "disallowedTools", "disable-model-invocation", "user-invocable", "color", "version", "license");

    /** False when something is left. A link goes away, not what it points to. */
    static boolean delete(File file) {
        try {
            File real = new File(file.getParentFile().getCanonicalFile(), file.getName());
            if (real.getCanonicalFile().equals(real)) {
                File[] files = file.listFiles();
                if (files != null) for (File inside : files) delete(inside);
            }
        } catch (IOException e) {
            return false;
        }
        return file.delete();
    }

    private static int count(File file) {
        File[] files = file.listFiles();
        if (files == null) return 1;
        int count = 0;
        for (File inside : files) count += count(inside);
        return count;
    }

    // ---------------------------------------------------------------- screens

    /** "2 skills · 1 agent", for the panel. */
    static String summary(Activity activity, ClaudedroidProjects.Project project) {
        int skills = list(null, false).size(), agents = list(null, true).size();
        if (!project.isGeneral()) {
            skills += list(project, false).size();
            agents += list(project, true).size();
        }
        if (skills + agents == 0) return activity.getString(R.string.claudedroid_skills_none);
        return activity.getResources().getQuantityString(R.plurals.claudedroid_skills_count, skills, skills)
            + " · " + activity.getResources().getQuantityString(R.plurals.claudedroid_agents_count, agents, agents);
    }

    static void show(ClaudedroidChatActivity activity, ClaudedroidProjects.Project project) {
        ClaudedroidSheet sheet = new ClaudedroidSheet(activity, activity.getString(R.string.claudedroid_skills_title));
        for (boolean agent : new boolean[]{false, true}) {
            sheet.note(activity.getString(agent ? R.string.claudedroid_agents_explain : R.string.claudedroid_skills_explain));
            List<Skill> own = project.isGeneral() ? new ArrayList<>() : list(project, agent);
            for (Skill skill : own) option(activity, sheet, project, skill, project.name);
            for (Skill skill : list(null, agent)) option(activity, sheet, project, skill, null);
            sheet.option(activity.getString(agent ? R.string.claudedroid_agents_add : R.string.claudedroid_skills_add), null, false,
                () -> edit(activity, project, null, agent)).icon(R.drawable.claudedroid_ic_plus);
        }
        sheet.option(activity.getString(R.string.claudedroid_skills_ask), activity.getString(R.string.claudedroid_skills_ask_text), false,
            () -> activity.mCommands.insert(activity.getString(R.string.claudedroid_skills_ask_message))).icon(R.drawable.claudedroid_ic_edit);
        sheet.show();
    }

    private static void option(ClaudedroidChatActivity activity, ClaudedroidSheet sheet, ClaudedroidProjects.Project project, Skill skill, @Nullable String where) {
        int known = where == null && !skill.agent ? ClaudedroidChatCommands.explain(skill.name) : 0;
        String description = known != 0 ? activity.getString(known) : ClaudedroidText.oneLine(skill.description);
        if (description.length() > 120) description = description.substring(0, 120).trim() + "…";
        if (where != null) description = where + (description.isEmpty() ? "" : " · " + description);
        sheet.option(skill.name, description.isEmpty() ? null : description, false, () -> options(activity, project, skill))
            .icon(skill.agent ? R.drawable.claudedroid_ic_assistant : R.drawable.claudedroid_ic_book);
    }

    private static void options(ClaudedroidChatActivity activity, ClaudedroidProjects.Project project, Skill skill) {
        ClaudedroidSheet sheet = new ClaudedroidSheet(activity, skill.name);
        sheet.option(activity.getString(R.string.claudedroid_skills_use), null, false, () -> activity.mCommands.insert(skill.agent
                ? activity.getString(R.string.claudedroid_agents_use_message, skill.name) + " " : "/" + skill.name + " "))
            .icon(R.drawable.claudedroid_ic_send);
        sheet.option(activity.getString(R.string.claudedroid_editor_edit), null, false, () -> edit(activity, project, skill, skill.agent))
            .icon(R.drawable.claudedroid_ic_edit);
        sheet.option(activity.getString(R.string.claudedroid_skills_file), ClaudedroidToolText.shortenPath(skill.file.getPath()), false,
            () -> ClaudedroidEditorActivity.open(activity, skill.file)).icon(R.drawable.claudedroid_ic_code);
        sheet.option(activity.getString(R.string.claudedroid_mcp_delete), null, false, () -> confirmDelete(activity, skill))
            .icon(R.drawable.claudedroid_ic_delete, R.attr.cdError);
        if (!skill.description.isEmpty()) sheet.note(skill.description);
        sheet.show();
    }

    private static void confirmDelete(Activity activity, Skill skill) {
        int files = count(skill.place());
        new AlertDialog.Builder(activity)
            .setTitle(activity.getString(R.string.claudedroid_mcp_delete_confirm, skill.name))
            .setMessage(files > 1 ? activity.getResources().getQuantityString(R.plurals.claudedroid_skills_delete_files, files, files) : null)
            .setPositiveButton(R.string.claudedroid_mcp_delete, (d, w) -> {
                boolean deleted = delete(skill.place());
                ClaudedroidChat.restart(); // the next message no longer has it
                Toast.makeText(activity, deleted ? R.string.claudedroid_skills_deleted : R.string.claudedroid_skills_failed, Toast.LENGTH_SHORT).show();
            })
            .setNegativeButton(android.R.string.cancel, null)
            .show();
    }

    /** Makes one (skill null) or changes it. */
    private static void edit(Activity activity, ClaudedroidProjects.Project project, @Nullable Skill skill, boolean agent) {
        String text = skill == null ? "" : ClaudedroidTheme.readFile(skill.file);
        LinearLayout form = new LinearLayout(activity);
        form.setOrientation(LinearLayout.VERTICAL);
        int pad = ClaudedroidViews.dp(activity, 20);
        form.setPadding(pad, pad / 2, pad, 0);
        EditText name = field(activity, form, R.string.claudedroid_skills_name, agent ? R.string.claudedroid_agents_name_hint : R.string.claudedroid_skills_name_hint, 1);
        EditText description = field(activity, form, R.string.claudedroid_skills_when, agent ? R.string.claudedroid_agents_when_hint : R.string.claudedroid_skills_when_hint, 2);
        EditText body = field(activity, form, R.string.claudedroid_skills_body, agent ? R.string.claudedroid_agents_body_hint : R.string.claudedroid_skills_body_hint, 5);
        CheckBox reads = check(activity, form, R.string.claudedroid_agents_read, agent && skill == null);
        CheckBox here = check(activity, form, R.string.claudedroid_skills_here, skill == null && !project.isGeneral());
        if (skill != null) {
            name.setText(skill.name);
            description.setText(skill.description);
            body.setText(body(text));
        }
        ScrollView scroll = new ScrollView(activity);
        scroll.addView(form);
        AlertDialog dialog = new AlertDialog.Builder(activity)
            .setTitle(skill != null ? R.string.claudedroid_editor_edit : agent ? R.string.claudedroid_agents_add : R.string.claudedroid_skills_add)
            .setView(scroll)
            .setPositiveButton(R.string.claudedroid_mcp_save, null)
            .setNegativeButton(android.R.string.cancel, null)
            .create();
        dialog.setCanceledOnTouchOutside(false); // a tap outside would lose what is written
        dialog.setOnShowListener(d -> dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            String newName = nameOf(name.getText().toString());
            for (EditText empty : new EditText[]{name, description, body})
                if (empty == name ? newName.isEmpty() : empty.getText().toString().trim().isEmpty()) {
                    empty.setError(activity.getString(empty == name ? R.string.claudedroid_skills_bad_name : R.string.claudedroid_skills_empty));
                    empty.requestFocus();
                    return;
                }
            File folder = skill != null ? skill.place().getParentFile() : folder(here.isChecked() ? project : null, agent);
            File place = skill != null && skill.name.equals(newName) ? skill.place() : new File(folder, agent ? newName + ".md" : newName);
            if (place.exists() && (skill == null || !place.equals(skill.place()))) {
                name.setError(activity.getString(R.string.claudedroid_skills_taken));
                name.requestFocus();
                return;
            }
            boolean saved = skill == null || place.equals(skill.place()) || skill.place().renameTo(place);
            File file = agent ? place : new File(place, SKILL_FILE);
            if (saved) {
                //noinspection ResultOfMethodCallIgnored
                file.getParentFile().mkdirs();
                String written = write(text, newName, description.getText().toString().trim(), body.getText().toString(), reads.isChecked() ? READ_TOOLS : null);
                ClaudedroidTheme.writeFile(file, written);
                saved = ClaudedroidTheme.readFile(file).equals(written);
            }
            Toast.makeText(activity, saved ? activity.getString(R.string.claudedroid_skills_saved, newName)
                : activity.getString(R.string.claudedroid_skills_failed), Toast.LENGTH_LONG).show();
            if (!saved) return;
            ClaudedroidChat.restart(); // the next message has it
            dialog.dismiss();
        }));
        dialog.show();
    }

    private static CheckBox check(Activity activity, LinearLayout form, int text, boolean shown) {
        CheckBox check = new CheckBox(activity);
        check.setText(text);
        check.setVisibility(shown ? View.VISIBLE : View.GONE);
        form.addView(check, ClaudedroidViews.matchWidth());
        return check;
    }

    private static EditText field(Activity activity, LinearLayout form, int label, int hint, int lines) {
        TextView title = ClaudedroidViews.newText(activity, 13, R.color.claudedroid_orange);
        title.setText(label);
        title.setPadding(0, form.getChildCount() == 0 ? 0 : ClaudedroidViews.dp(activity, 12), 0, 0);
        form.addView(title);
        EditText input = new EditText(activity);
        input.setHint(hint);
        input.setHintTextColor(ClaudedroidTheme.color(activity, R.attr.cdTextSecondary));
        input.setInputType(InputType.TYPE_CLASS_TEXT | (lines == 1 ? 0 : InputType.TYPE_TEXT_FLAG_MULTI_LINE | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES));
        input.setGravity(Gravity.TOP | Gravity.START);
        input.setMinLines(lines);
        input.setMaxLines(lines == 1 ? 1 : 10);
        input.setId(label); // for the labels, and the tests
        title.setLabelFor(label);
        form.addView(input, ClaudedroidViews.matchWidth());
        return input;
    }
}
