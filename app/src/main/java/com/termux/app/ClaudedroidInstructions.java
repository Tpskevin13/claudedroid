package com.termux.app;

import android.app.Activity;
import android.app.AlertDialog;
import android.text.InputType;
import android.view.Gravity;
import android.widget.EditText;
import android.widget.Toast;

import com.termux.R;
import com.termux.shared.termux.TermuxConstants;

import java.io.File;

/**
 * Claudedroid: the project's instructions, a CLAUDE.md that Claude Code reads at the start of
 * every chat ("answer briefly", "use Python"). For General, ~/.claude/CLAUDE.md: it applies to
 * every project.
 */
final class ClaudedroidInstructions {

    private ClaudedroidInstructions() {}

    static File file(ClaudedroidProjects.Project project) {
        if (project.isGeneral()) return new File(TermuxConstants.TERMUX_HOME_DIR_PATH, ".claude/CLAUDE.md");
        return new File(project.getDirectory(), "CLAUDE.md");
    }

    static String read(ClaudedroidProjects.Project project) {
        File file = file(project);
        if (!file.isFile()) return "";
        try {
            String text = ClaudedroidTheme.readFile(file).trim();
            // General's file also holds the profile (Settings > Account), edited apart.
            return project.isGeneral() ? ClaudedroidProfile.strip(text) : text;
        } catch (Exception e) {
            return "";
        }
    }

    /** The panel's line: the first line of the instructions, or how to start. */
    static String summary(Activity activity, ClaudedroidProjects.Project project) {
        String text = read(project);
        if (text.isEmpty()) return activity.getString(R.string.claudedroid_instructions_none);
        String first = text.split("\n", 2)[0].replaceAll("^[#>*\\-\\s]+", "").trim();
        if (first.length() > 60) first = first.substring(0, 60) + "…";
        return first;
    }

    static void edit(Activity activity, ClaudedroidProjects.Project project, Runnable onSaved) {
        EditText input = new EditText(activity);
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        input.setGravity(Gravity.TOP | Gravity.START);
        input.setMinLines(6);
        input.setMaxLines(14);
        input.setHint(R.string.claudedroid_instructions_hint);
        input.setHintTextColor(ClaudedroidTheme.color(activity, R.attr.cdTextSecondary));
        input.setText(read(project));
        int pad = (int) (20 * activity.getResources().getDisplayMetrics().density);
        android.widget.FrameLayout box = new android.widget.FrameLayout(activity);
        box.setPadding(pad, pad / 2, pad, 0);
        box.addView(input);
        new AlertDialog.Builder(activity)
            .setTitle(project.isGeneral() ? R.string.claudedroid_instructions_general : R.string.claudedroid_instructions_title)
            .setMessage(project.isGeneral() ? R.string.claudedroid_instructions_general_text : R.string.claudedroid_instructions_text)
            .setView(box)
            .setPositiveButton(R.string.claudedroid_mcp_save, (d, w) -> {
                String text = input.getText().toString().trim();
                File file = file(project);
                if (text.isEmpty()) {
                    //noinspection ResultOfMethodCallIgnored
                    file.delete();
                } else {
                    //noinspection ResultOfMethodCallIgnored
                    file.getParentFile().mkdirs();
                    ClaudedroidTheme.writeFile(file, text + "\n");
                }
                if (project.isGeneral()) ClaudedroidProfile.update(activity); // puts the profile back
                ClaudedroidChat.get(activity).restart(); // the next message reads them
                Toast.makeText(activity, R.string.claudedroid_instructions_saved, Toast.LENGTH_SHORT).show();
                onSaved.run();
            })
            .setNegativeButton(android.R.string.cancel, null)
            .show();
    }
}
