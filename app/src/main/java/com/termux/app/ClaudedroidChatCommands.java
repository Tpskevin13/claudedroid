package com.termux.app;

import android.app.AlertDialog;
import android.content.Context;
import android.text.InputType;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.Nullable;

import com.termux.R;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Claudedroid: what goes into the message box with a tap: the messages the user saved and Claude
 * Code's slash commands.
 */
final class ClaudedroidChatCommands extends ClaudedroidChatPart {

    private final EditText mInput;
    /** The panel of commands, once opened. */
    @Nullable private ClaudedroidSheet mSheet;
    /** The app is putting a text in the box: it is not the user typing "/". */
    private boolean mInserting;

    ClaudedroidChatCommands(ClaudedroidChatActivity activity, ClaudedroidChat chat) {
        super(activity, chat);
        mInput = activity.findViewById(R.id.claudedroid_chat_input);
    }

    /** "/" typed alone in the box opens the commands. */
    boolean isSlash(CharSequence text) {
        return !mInserting && mActivity.hasWindowFocus() && text.toString().equals("/") && (mSheet == null || !mSheet.isShowing());
    }

    /** Saved texts and Claude Code's slash commands: a tap puts one in the message box. @param slash opened by typing "/" */
    void choose(boolean slash) {
        ClaudedroidSheet sheet = mSheet = new ClaudedroidSheet(mActivity, getString(R.string.claudedroid_commands_title))
            .search(getString(R.string.claudedroid_commands_search));
        // Closed without choosing: it was not a command (a path…), and what was typed stays.
        if (slash) sheet.typingFrom(mInput, search -> insert("/" + search));
        String typed = mInput.getText().toString().trim();
        if (!typed.isEmpty())
            sheet.action(getString(R.string.claudedroid_commands_save), () -> {
                ClaudedroidSnippets.add(mActivity, typed);
                Toast.makeText(mActivity, R.string.claudedroid_commands_saved, Toast.LENGTH_SHORT).show();
            }).icon(R.drawable.claudedroid_ic_plus);
        List<String> phrases = ClaudedroidSnippets.list(mActivity);
        if (!phrases.isEmpty()) sheet.note(getString(R.string.claudedroid_commands_phrases));
        for (String phrase : phrases)
            sheet.option(brief(phrase), null, false, () -> use(phrase), () -> new AlertDialog.Builder(mActivity)
                    .setMessage(getString(R.string.claudedroid_commands_delete_confirm, phrase))
                    .setPositiveButton(R.string.claudedroid_history_delete, (d, w) -> ClaudedroidSnippets.remove(mActivity, phrase))
                    .setNegativeButton(R.string.claudedroid_chat_cancel, null)
                    .show())
                .searchText(phrase);
        if (phrases.isEmpty()) sheet.note(getString(R.string.claudedroid_commands_phrases_hint));
        List<ClaudedroidModels.Command> commands = ClaudedroidModels.getCommands();
        if (!commands.isEmpty()) sheet.note(getString(R.string.claudedroid_commands_slash));
        for (ClaudedroidModels.Command command : commands)
            if (explain(command.name) != 0) option(sheet, command, getString(explain(command.name)));
        boolean more = false;
        for (ClaudedroidModels.Command command : commands) {
            if (explain(command.name) != 0 || isInternal(command)) continue;
            if (!more) sheet.note(getString(R.string.claudedroid_commands_more));
            more = true;
            option(sheet, command, command.description.length() > 140 ? command.description.substring(0, 140) + "…" : command.description);
        }
        if (commands.isEmpty()) {
            sheet.note(getString(R.string.claudedroid_model_loading));
            mChat.loadModels();
        }
        sheet.show();
    }

    /** Replaces the message box's text and opens the keyboard. */
    void insert(String text) {
        mInserting = true;
        mInput.setText(text);
        mInserting = false;
        mInput.setSelection(text.length());
        mInput.requestFocus();
        android.view.inputmethod.InputMethodManager keyboard = (android.view.inputmethod.InputMethodManager) mActivity.getSystemService(Context.INPUT_METHOD_SERVICE);
        if (keyboard != null) keyboard.showSoftInput(mInput, 0);
    }

    /** Puts a saved message in the box, asking for its blanks first. */
    private void use(String phrase) {
        List<String> blanks = ClaudedroidSnippets.blanks(phrase);
        if (blanks.isEmpty()) {
            insert(phrase);
            return;
        }
        LinearLayout form = new LinearLayout(mActivity);
        form.setOrientation(LinearLayout.VERTICAL);
        form.setPadding(dp(24), dp(12), dp(24), 0);
        TextView whole = newText(14, R.attr.cdTextSecondary);
        whole.setText(phrase);
        form.addView(whole);
        Map<String, EditText> inputs = new LinkedHashMap<>();
        for (String blank : blanks) {
            TextView label = newText(13, R.color.claudedroid_orange);
            label.setText(blank);
            label.setPadding(dp(4), dp(14), dp(4), 0);
            form.addView(label);
            EditText input = new EditText(mActivity);
            input.setContentDescription(blank);
            input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
            input.setMaxLines(4);
            inputs.put(blank, input);
            form.addView(input, matchWidth());
        }
        ScrollView scroll = new ScrollView(mActivity);
        scroll.addView(form);
        AlertDialog dialog = new AlertDialog.Builder(mActivity).setTitle(R.string.claudedroid_snippets_fill).setView(scroll)
            .setPositiveButton(R.string.claudedroid_snippets_fill_done, (d, w) -> {
                Map<String, String> values = new HashMap<>();
                for (Map.Entry<String, EditText> input : inputs.entrySet())
                    values.put(input.getKey(), input.getValue().getText().toString().trim());
                insert(ClaudedroidSnippets.fill(phrase, values));
            })
            .setNegativeButton(R.string.claudedroid_chat_cancel, null).create();
        if (dialog.getWindow() != null)
            dialog.getWindow().setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE);
        dialog.show();
        inputs.get(blanks.get(0)).requestFocus();
    }

    private void option(ClaudedroidSheet sheet, ClaudedroidModels.Command command, String description) {
        sheet.option("/" + command.name, description, false, () -> insert("/" + command.name + " "))
            .searchText("/" + command.name + " " + description + " " + command.description);
    }

    /** Commands that Claude Code keeps for itself, or that no longer do anything. */
    static boolean isInternal(ClaudedroidModels.Command command) {
        return command.name.startsWith("_") || command.name.equals("workflow-launch-exec")
            || command.description.startsWith("(removed)") || command.description.startsWith("Renamed to");
    }

    /** What the most useful commands do, in the app's language (Claude Code only explains them in English), or 0. */
    static int explain(String command) {
        switch (command) {
            case ClaudedroidVideo.SKILL: return R.string.claudedroid_command_video;
            case "compact": return R.string.claudedroid_command_compact;
            case "clear": return R.string.claudedroid_command_clear;
            case "context": return R.string.claudedroid_command_context;
            case "usage": return R.string.claudedroid_command_usage;
            case "goal": return R.string.claudedroid_command_goal;
            case "loop": return R.string.claudedroid_command_loop;
            case "init": return R.string.claudedroid_command_init;
            case "code-review": return R.string.claudedroid_command_review;
            case "security-review": return R.string.claudedroid_command_security;
            case "simplify": return R.string.claudedroid_command_simplify;
            case "recap": return R.string.claudedroid_command_recap;
            case "deep-research": return R.string.claudedroid_command_research;
            case "docx": return R.string.claudedroid_command_word;
            case "xlsx": return R.string.claudedroid_command_excel;
            case "pptx": return R.string.claudedroid_command_slides;
            case "pdf": return R.string.claudedroid_command_pdf;
            default: return 0;
        }
    }

    /** The start of a saved text, in one line: they can be very long. */
    static String brief(String text) {
        String line = ClaudedroidText.oneLine(text);
        return line.length() > 100 ? line.substring(0, 100).trim() + "…" : line;
    }

    /** Saved messages (the same saved texts as the quick commands): tap puts one in the box, hold deletes it. */
    void chooseSaved() {
        ClaudedroidSheet sheet = new ClaudedroidSheet(mActivity, getString(R.string.claudedroid_snippets_title));
        String typed = mInput.getText().toString().trim();
        if (!typed.isEmpty())
            sheet.option(getString(R.string.claudedroid_snippets_save), brief(typed), false, () -> {
                ClaudedroidSnippets.add(mActivity, typed);
                Toast.makeText(mActivity, R.string.claudedroid_snippets_saved, Toast.LENGTH_SHORT).show();
            }).icon(R.drawable.claudedroid_ic_plus);
        List<String> snippets = ClaudedroidSnippets.list(mActivity);
        for (String snippet : snippets)
            sheet.option(brief(snippet), null, false, () -> use(snippet), () -> new AlertDialog.Builder(mActivity)
                .setMessage(getString(R.string.claudedroid_snippets_delete, snippet))
                .setPositiveButton(R.string.claudedroid_mcp_delete, (d, w) -> ClaudedroidSnippets.remove(mActivity, snippet))
                .setNegativeButton(android.R.string.cancel, null)
                .show()).icon(R.drawable.claudedroid_ic_bookmark, R.attr.cdTextSecondary);
        sheet.note(getString(snippets.isEmpty() ? R.string.claudedroid_snippets_empty : R.string.claudedroid_snippets_note));
        sheet.note(getString(R.string.claudedroid_snippets_blanks));
        sheet.show();
    }
}
