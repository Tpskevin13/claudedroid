package com.termux.app;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.os.Build;
import android.text.InputType;
import android.view.Gravity;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.Toast;

import com.termux.BuildConfig;
import com.termux.R;
import com.termux.shared.termux.TermuxConstants;

import java.io.File;

/**
 * Claudedroid: the user's profile (Settings > Account), a Markdown text that Claude reads at the
 * start of every chat. The user writes the "about me" part; the app adds the projects and the
 * phone, kept up to date. It goes into ~/.claude/CLAUDE.md (Claude Code's memory for every
 * project, also in the terminal and Remote Control) between two markers, so the General
 * instructions around it are kept. A copy is saved in the phone's Claudedroid folder.
 */
final class ClaudedroidProfile {

    private static final String START = "<!-- claudedroid-profile: written by the app, edit it in Settings > Account -->";
    private static final String END = "<!-- /claudedroid-profile -->";

    private ClaudedroidProfile() {}

    /** What the user wrote about themself. */
    private static File aboutFile() {
        return new File(TermuxConstants.TERMUX_HOME_DIR_PATH, ".claudedroid/profile.md");
    }

    private static File claudeMd() {
        return new File(TermuxConstants.TERMUX_HOME_DIR_PATH, ".claude/CLAUDE.md");
    }

    static String readAbout() {
        File file = aboutFile();
        return file.isFile() ? ClaudedroidTheme.readFile(file).trim() : "";
    }

    /** CLAUDE.md without the profile block (what the General instructions editor shows). */
    static String strip(String text) {
        int start = text.indexOf(START);
        if (start < 0) return text;
        int end = text.indexOf(END, start);
        String after = end < 0 ? "" : text.substring(end + END.length());
        return (text.substring(0, start) + after).trim();
    }

    /** The whole profile, as Claude reads it. */
    static String build(Context context) {
        StringBuilder md = new StringBuilder();
        String about = readAbout();
        md.append("# ").append(ClaudedroidLocale.getString(context, R.string.claudedroid_profile_heading)).append("\n\n");
        if (!about.isEmpty()) md.append(about).append("\n\n");
        md.append("## ").append(ClaudedroidLocale.getString(context, R.string.claudedroid_profile_projects)).append("\n");
        for (ClaudedroidProjects.Project project : ClaudedroidProjects.list(context))
            md.append("- ").append(project.name).append(": `").append(project.path).append("`\n");
        md.append("\n## ").append(ClaudedroidLocale.getString(context, R.string.claudedroid_profile_phone)).append("\n")
            .append("- ").append(Build.MANUFACTURER).append(' ').append(Build.MODEL)
            .append(", Android ").append(Build.VERSION.RELEASE).append('\n')
            .append("- Claudedroid ").append(BuildConfig.VERSION_NAME)
            .append(" (Claude Code runs in a Termux environment on the phone)\n");
        File shared = ClaudedroidStorage.isAvailable() ? ClaudedroidStorage.root() : null;
        if (shared != null)
            md.append("- ").append(ClaudedroidLocale.getString(context, R.string.claudedroid_profile_folder))
                .append(": `").append(shared.getAbsolutePath()).append("`\n");
        return md.toString().trim();
    }

    /**
     * Writes the profile block into ~/.claude/CLAUDE.md (only when it changed). Call before
     * Claude starts and after the profile, the projects or the General instructions change.
     */
    static void update(Context context) {
        try {
            File file = claudeMd();
            String current = file.isFile() ? ClaudedroidTheme.readFile(file) : "";
            String instructions = strip(current);
            String next = (instructions.isEmpty() ? "" : instructions + "\n\n") + START + "\n" + build(context) + "\n" + END + "\n";
            if (!next.equals(current)) ClaudedroidTheme.writeFile(file, next);
            File folder = ClaudedroidStorage.folder(null);
            if (folder != null) {
                File copy = new File(folder, "profile.md");
                String profile = build(context) + "\n";
                if (!copy.isFile() || !profile.equals(ClaudedroidTheme.readFile(copy))) ClaudedroidTheme.writeFile(copy, profile);
            }
        } catch (Exception ignored) {}
    }

    /** First line for Settings: what the user wrote, or how to start. */
    static String summary(Context context) {
        String about = readAbout();
        if (about.isEmpty()) return ClaudedroidLocale.getString(context, R.string.claudedroid_profile_none);
        String first = about.split("\n", 2)[0].replaceAll("^[#>*\\-\\s]+", "").trim();
        return first.length() > 60 ? first.substring(0, 60) + "…" : first;
    }

    static void edit(Activity activity, Runnable onSaved) {
        EditText input = new EditText(activity);
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        input.setGravity(Gravity.TOP | Gravity.START);
        input.setMinLines(6);
        input.setMaxLines(14);
        input.setHint(R.string.claudedroid_profile_hint);
        input.setHintTextColor(ClaudedroidTheme.color(activity, R.attr.cdTextSecondary));
        input.setText(readAbout());
        int pad = (int) (20 * activity.getResources().getDisplayMetrics().density);
        FrameLayout box = new FrameLayout(activity);
        box.setPadding(pad, pad / 2, pad, 0);
        box.addView(input);
        new AlertDialog.Builder(activity)
            .setTitle(R.string.claudedroid_profile_title)
            .setMessage(R.string.claudedroid_profile_text)
            .setView(box)
            .setPositiveButton(R.string.claudedroid_mcp_save, (d, w) -> {
                String text = input.getText().toString().trim();
                ClaudedroidTheme.writeFile(aboutFile(), text.isEmpty() ? "" : text + "\n");
                update(activity);
                ClaudedroidChat.get(activity).restart(); // the next message reads it
                Toast.makeText(activity, R.string.claudedroid_profile_saved, Toast.LENGTH_SHORT).show();
                onSaved.run();
            })
            .setNeutralButton(R.string.claudedroid_profile_show, (d, w) -> new AlertDialog.Builder(activity)
                .setTitle(R.string.claudedroid_profile_title)
                .setMessage(build(activity))
                .setPositiveButton(android.R.string.ok, null)
                .show())
            .setNegativeButton(android.R.string.cancel, null)
            .show();
    }
}
