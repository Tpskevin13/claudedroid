package com.termux.app;

import android.app.Activity;
import android.app.AlertDialog;
import android.graphics.Typeface;
import android.os.Handler;
import android.os.Looper;
import android.util.TypedValue;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.annotation.Nullable;

import com.termux.R;

/** Claudedroid: what a command writes, while it runs. Asks Claude Code again every moment until it ends. */
final class ClaudedroidTaskOutput {

    private static final long REFRESH_MS = 1500;
    /** Only the end of a long output: that is what is happening now. */
    static final int MAX_CHARS = 20_000;

    private ClaudedroidTaskOutput() {}

    static void show(Activity activity, String taskId, String title) {
        ClaudedroidChat chat = ClaudedroidChat.get(activity);
        int padding = Math.round(20 * activity.getResources().getDisplayMetrics().density);
        TextView view = new TextView(activity);
        view.setTypeface(Typeface.MONOSPACE);
        view.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        view.setTextColor(ClaudedroidTheme.color(activity, R.attr.cdText));
        view.setTextIsSelectable(true);
        view.setText(R.string.claudedroid_tasks_no_output);
        view.setPadding(padding, padding / 2, padding, padding / 2);
        ScrollView scroll = new ScrollView(activity);
        scroll.addView(view);

        AlertDialog.Builder builder = new AlertDialog.Builder(activity).setTitle(title).setView(scroll)
            .setPositiveButton(R.string.claudedroid_close, null);
        if (chat.isBackground(taskId)) builder.setNegativeButton(R.string.claudedroid_tasks_stop, (d, w) -> chat.stopTask(taskId));
        AlertDialog dialog = builder.create();

        Handler handler = new Handler(Looper.getMainLooper());
        Runnable refresh = new Runnable() {
            @Override
            public void run() {
                if (!dialog.isShowing()) return;
                boolean running = chat.isRunning(taskId); // before asking: the last answer has it all
                chat.taskOutput(taskId, (response, error) -> {
                    if (!dialog.isShowing()) return;
                    String output = response == null ? "" : tail(response.optString("output"));
                    // Claude Code forgets a command it waited for: its result is in the chat.
                    if (!running && output.isEmpty()) output = tail(chat.resultOf(taskId));
                    if (!output.isEmpty() && !output.contentEquals(view.getText()) && !view.hasSelection()) {
                        boolean atBottom = !scroll.canScrollVertically(1);
                        view.setText(output);
                        if (atBottom) scroll.post(() -> scroll.scrollTo(0, view.getHeight()));
                    }
                    if (running) handler.postDelayed(this, REFRESH_MS);
                });
            }
        };
        dialog.setOnDismissListener(d -> handler.removeCallbacks(refresh));
        dialog.show();
        refresh.run();
    }

    /** The end of an output, from a whole line, without the terminal's color codes. */
    static String tail(@Nullable String output) {
        if (output == null) return "";
        String text = output.replaceAll("\u001B\\[[0-9;?]*[A-Za-z]", "").trim();
        if (text.length() <= MAX_CHARS) return text;
        text = text.substring(text.length() - MAX_CHARS);
        return "…\n" + text.substring(text.indexOf('\n') + 1);
    }
}
