package com.termux.app;

import android.app.Activity;
import android.app.AlertDialog;
import android.graphics.Typeface;
import android.text.InputType;
import android.view.Gravity;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.Toast;

import com.termux.R;
import com.termux.shared.termux.TermuxConstants;

import org.json.JSONObject;

import java.io.File;

/**
 * Claudedroid: edits Claude Code's own settings file, ~/.claude/settings.json (permissions,
 * environment variables, hooks...), from Settings > Account. Saved only if it is valid JSON.
 */
final class ClaudedroidClaudeSettings {

    private ClaudedroidClaudeSettings() {}

    static File file() {
        return new File(TermuxConstants.TERMUX_HOME_DIR_PATH, ".claude/settings.json");
    }

    static void edit(Activity activity) {
        File file = file();
        String text = file.isFile() ? ClaudedroidTheme.readFile(file).trim() : "";
        if (text.isEmpty()) text = "{\n}";

        EditText input = new EditText(activity);
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        input.setTypeface(Typeface.MONOSPACE);
        input.setTextSize(13);
        input.setGravity(Gravity.TOP | Gravity.START);
        input.setMinLines(8);
        input.setMaxLines(16);
        input.setHorizontallyScrolling(false);
        input.setText(text);
        int pad = (int) (20 * activity.getResources().getDisplayMetrics().density);
        FrameLayout box = new FrameLayout(activity);
        box.setPadding(pad, pad / 2, pad, 0);
        box.addView(input);

        AlertDialog dialog = new AlertDialog.Builder(activity)
            .setTitle("settings.json")
            .setMessage(R.string.claudedroid_claude_settings_text)
            .setView(box)
            .setPositiveButton(R.string.claudedroid_mcp_save, null)
            .setNegativeButton(android.R.string.cancel, null)
            .create();
        // The Save button checks the JSON first and keeps the dialog open if it is wrong.
        dialog.setOnShowListener(d -> dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            try {
                String value = input.getText().toString().trim();
                JSONObject json = new JSONObject(value.isEmpty() ? "{}" : value);
                //noinspection ResultOfMethodCallIgnored
                file.getParentFile().mkdirs();
                ClaudedroidTheme.writeFile(file, json.toString(2).replace("\\/", "/") + "\n");
                ClaudedroidChat.get(activity).restart();
                Toast.makeText(activity, R.string.claudedroid_claude_settings_saved, Toast.LENGTH_SHORT).show();
                dialog.dismiss();
            } catch (Exception e) {
                input.setError(activity.getString(R.string.claudedroid_claude_settings_invalid, e.getMessage()));
            }
        }));
        dialog.show();
    }
}
