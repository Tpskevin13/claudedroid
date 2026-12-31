package com.termux.app;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Typeface;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.TextUtils;
import android.text.style.ForegroundColorSpan;
import android.text.style.RelativeSizeSpan;
import android.text.style.StyleSpan;
import android.widget.CheckBox;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Toast;

import androidx.annotation.Nullable;

import com.termux.R;
import com.termux.shared.logger.Logger;
import com.termux.shared.termux.TermuxConstants;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Claudedroid: what Claude may never do in a project (delete, publish, use the internet...),
 * whatever its permission mode. They are Claude Code's own "deny" rules, which win over any
 * permission given. They go in the command that starts Claude (--settings) and are kept with the
 * app's settings, not in the project: nothing is written in the user's folder.
 *
 * They stop mistakes, not a program that wants to get around them: a rule looks at how the command
 * is written, and there are many ways to write one. The screen says so.
 */
final class ClaudedroidRules {

    private static final String LOG_TAG = "ClaudedroidRules";
    /** The rules of each project, by its id: "delete,publish". */
    static final String PREFS = "claudedroid_rules";

    /** A * at the end also stands for nothing, but only when it is the only one in the rule. */
    enum Rule {
        READ("read", R.string.claudedroid_rules_read, R.string.claudedroid_rules_read_text,
            "Bash", "Edit", "Write", "NotebookEdit", "mcp__" + ClaudedroidPower.SERVER), // without Bash there is no Monitor either
        DELETE("delete", R.string.claudedroid_rules_delete, R.string.claudedroid_rules_delete_text,
            "Bash(rm *)", "Bash(rmdir *)", "Bash(unlink *)", "Bash(shred *)",
            // The same programs by their path or from another one, which the rules above do not see.
            "Bash(*/rm *)", "Bash(*/rmdir *)", "Bash(xargs *rm *)", "Bash(xargs *rm)",
            "Bash(find *-delete*)", "Bash(find *-exec*rm *)",
            "Bash(bash -c *rm *)", "Bash(sh -c *rm *)", "Bash(git rm *)", "Bash(git clean *)", "Bash(git reset --hard*)"),
        PUBLISH("publish", R.string.claudedroid_rules_publish, R.string.claudedroid_rules_publish_text,
            "Bash(git push *)", "Bash(git -* push *)", "Bash(git -* push)", "Bash(gh pr *)", "Bash(gh release *)", "Bash(gh repo *)", "Bash(gh issue *)",
            "Bash(gh gist *)", "Bash(gh api *)", "Bash(npm publish *)", "Bash(twine *)", "Artifact"),
        INTERNET("internet", R.string.claudedroid_rules_internet, R.string.claudedroid_rules_internet_text,
            "WebFetch", "WebSearch", "Artifact", "RemoteTrigger",
            "mcp__claude_ai_*", "mcp__plugin_*", // the connectors of the account (Gmail, Drive...) and of the plugins
            "Bash(curl *)", "Bash(*/curl *)", "Bash(wget *)", "Bash(*/wget *)", "Bash(ssh *)", "Bash(scp *)",
            "Bash(sftp *)", "Bash(rsync *)", "Bash(nc *)", "Bash(telnet *)", "Bash(ftp *)", "Bash(gh *)",
            "Bash(git push *)", "Bash(git -* push *)", "Bash(git -* push)", "Bash(git pull *)", "Bash(git fetch *)", "Bash(git clone *)", "Bash(npx *)",
            "Bash(npm install *)", "Bash(npm i *)", "Bash(npm ci *)", "Bash(npm publish *)", "Bash(pip install *)", "Bash(pip3 install *)",
            "Bash(python -m pip *)", "Bash(python3 -m pip *)", "Bash(pkg *)", "Bash(apt *)", "Bash(apt-get *)"),
        PHONE("phone", R.string.claudedroid_rules_phone, R.string.claudedroid_rules_phone_text,
            "mcp__" + ClaudedroidPhone.SERVER, "mcp__" + ClaudedroidPower.SERVER);

        final String id;
        final int title, text;
        private final String[] deny;

        Rule(String id, int title, int text, String... deny) {
            this.id = id;
            this.title = title;
            this.text = text;
            this.deny = deny;
        }
    }

    private ClaudedroidRules() {}

    private static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    /** The rules of a project, in their order. */
    static List<Rule> get(Context context, String projectId) {
        List<String> ids = java.util.Arrays.asList(prefs(context).getString(projectId, "").split(","));
        List<Rule> rules = new ArrayList<>();
        for (Rule rule : Rule.values()) if (ids.contains(rule.id)) rules.add(rule);
        return rules;
    }

    static void set(Context context, String projectId, Collection<Rule> rules) {
        List<String> ids = new ArrayList<>();
        for (Rule rule : rules) ids.add(rule.id);
        if (ids.isEmpty()) prefs(context).edit().remove(projectId).apply();
        else prefs(context).edit().putString(projectId, TextUtils.join(",", ids)).apply();
    }

    /** The project is gone: another one could have its id later. */
    static void forget(Context context, String projectId) {
        set(context, projectId, Collections.emptyList());
    }

    // ---------------------------------------------------------------- Claude Code

    /** What Claude Code gets as settings, or null when the project has no rules. */
    @Nullable
    static String settings(Context context, String projectId) {
        return settings(context, projectId, false);
    }

    /** @param ultracode Claude plans every big task as a workflow of several agents. */
    @Nullable
    private static String settings(Context context, String projectId, boolean ultracode) {
        Set<String> deny = new LinkedHashSet<>();
        for (Rule rule : get(context, projectId)) {
            Collections.addAll(deny, rule.deny);
            if (rule == Rule.INTERNET) // the ones the user added: all of them are on the internet
                for (ClaudedroidMcp.Server server : ClaudedroidMcp.list(context)) deny.add("mcp__" + server.name);
        }
        if (deny.isEmpty() && !ultracode) return null;
        try {
            JSONObject settings = new JSONObject();
            if (!deny.isEmpty()) settings.put("permissions", new JSONObject().put("deny", new JSONArray(deny)));
            if (ultracode) settings.put("ultracode", true).put("enableWorkflows", true); // off by default in some plans, and Ultracode needs them
            return settings.toString();
        } catch (JSONException e) {
            throw new IllegalStateException(e); // never without the rules the user asked for
        }
    }

    /** For "claude": the rules of the project it works in. */
    static List<String> claudeArguments(Context context, String projectId) {
        return claudeArguments(context, projectId, false);
    }

    /** All in one: Claude Code only takes "--settings" once. */
    static List<String> claudeArguments(Context context, String projectId, boolean ultracode) {
        String settings = settings(context, projectId, ultracode);
        return settings == null ? Collections.emptyList() : java.util.Arrays.asList("--settings", settings);
    }

    /**
     * For "claude remote-control", which only takes a file: the one with the rules of the project, or
     * null when it has none. If it cannot be written Remote Control must not start without it.
     */
    @Nullable
    static File settingsFile(Context context, String projectId) throws java.io.IOException {
        String settings = settings(context, projectId);
        if (settings == null) return null;
        File file = new File(TermuxConstants.TERMUX_HOME_DIR_PATH, ".claudedroid/remote-settings.json");
        ClaudedroidTheme.replaceFile(file, settings.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        return file;
    }

    /** Whether this is what Claude Code answers to Claude when a rule stops it. */
    static boolean isBlocked(String output) {
        return output.startsWith("Permission to use ") && output.trim().endsWith(" has been denied.");
    }

    // ---------------------------------------------------------------- screens

    /** "Do not delete · No internet", or what they are for when there are none. */
    static String summary(Context context, String projectId) {
        List<Rule> rules = get(context, projectId);
        if (rules.isEmpty()) return context.getString(R.string.claudedroid_rules_none);
        List<String> names = new ArrayList<>();
        for (Rule rule : rules) names.add(context.getString(rule.title));
        return TextUtils.join(" · ", names);
    }

    /** Chooses the rules of a project. */
    static void show(Activity activity, ClaudedroidProjects.Project project, Runnable onChange) {
        List<Rule> before = get(activity, project.id);
        LinearLayout list = new LinearLayout(activity);
        list.setOrientation(LinearLayout.VERTICAL);
        int side = ClaudedroidViews.dp(activity, 18);
        list.setPadding(side, ClaudedroidViews.dp(activity, 8), side, 0);
        List<CheckBox> boxes = new ArrayList<>();
        for (Rule rule : Rule.values()) {
            SpannableStringBuilder label = new SpannableStringBuilder(activity.getString(rule.title));
            int title = label.length();
            label.append('\n').append(activity.getString(rule.text));
            label.setSpan(new StyleSpan(Typeface.BOLD), 0, title, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            label.setSpan(new RelativeSizeSpan(0.85f), title, label.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            label.setSpan(new ForegroundColorSpan(ClaudedroidTheme.color(activity, R.attr.cdTextSecondary)), title, label.length(),
                Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            CheckBox box = new CheckBox(activity);
            box.setText(label);
            box.setTextColor(ClaudedroidTheme.color(activity, R.attr.cdText));
            box.setChecked(before.contains(rule));
            box.setTag(rule);
            box.setPadding(box.getPaddingLeft(), ClaudedroidViews.dp(activity, 8), box.getPaddingRight(), ClaudedroidViews.dp(activity, 8));
            boxes.add(box);
            list.addView(box, ClaudedroidViews.matchWidth());
        }
        android.widget.TextView note = ClaudedroidViews.newText(activity, 13, R.attr.cdTextSecondary);
        note.setText(R.string.claudedroid_rules_note);
        note.setPadding(ClaudedroidViews.dp(activity, 6), ClaudedroidViews.dp(activity, 8), 0, 0);
        list.addView(note);
        ScrollView scroll = new ScrollView(activity);
        scroll.addView(list);
        new AlertDialog.Builder(activity)
            .setTitle(activity.getString(R.string.claudedroid_rules_title))
            .setMessage(activity.getString(R.string.claudedroid_rules_message, project.name))
            .setView(scroll)
            .setPositiveButton(R.string.claudedroid_history_rename_button, (d, w) -> {
                List<Rule> chosen = new ArrayList<>();
                for (CheckBox box : boxes) if (box.isChecked()) chosen.add((Rule) box.getTag());
                if (chosen.equals(before)) return;
                set(activity, project.id, chosen);
                ClaudedroidChat.restartIn(project.id); // the next message starts Claude Code with them
                boolean remote = ClaudedroidRemote.isServing(project.id);
                Toast.makeText(activity, remote ? R.string.claudedroid_rules_saved_remote : R.string.claudedroid_rules_saved, Toast.LENGTH_LONG).show();
                Logger.logDebug(LOG_TAG, "Rules of the project changed: " + chosen.size());
                onChange.run();
            })
            .setNegativeButton(R.string.claudedroid_chat_cancel, null)
            .show();
    }
}
