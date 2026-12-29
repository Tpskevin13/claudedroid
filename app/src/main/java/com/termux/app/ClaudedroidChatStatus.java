package com.termux.app;

import android.app.AlertDialog;
import android.content.Context;
import android.graphics.Typeface;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.termux.R;

import org.json.JSONObject;

import java.text.DateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;

/**
 * Claudedroid: what the chat screen shows above the message box: Claude's task list, the messages
 * that wait, the context window, the plan's limits and what runs in the background.
 */
final class ClaudedroidChatStatus extends ClaudedroidChatPart {

    private final LinearLayout mStatus;
    /** The task list unfolded. */
    private boolean mTodosOpen;

    ClaudedroidChatStatus(ClaudedroidChatActivity activity, ClaudedroidChat chat) {
        super(activity, chat);
        mStatus = activity.findViewById(R.id.claudedroid_chat_status);
    }

    /**
     * Claude's task list (folded to the step it is on; tap to see all), and chips for the context
     * window, the plan's limits and what runs in the background.
     */
    void update() {
        mStatus.removeAllViews();
        List<ClaudedroidTodos.Todo> todos = mChat.getTodos();
        if (!todos.isEmpty()) mStatus.addView(createTodos(todos));

        LinearLayout chips = new LinearLayout(mActivity);
        chips.setGravity(Gravity.CENTER_VERTICAL);
        for (ClaudedroidChat apart : ClaudedroidChat.getApart()) chips.addView(apartChip(apart));
        for (ClaudedroidChat.Queued queued : mChat.getQueue()) {
            String label = queued.label();
            TextView chip = statusChip(getString(R.string.claudedroid_queue_chip,
                label.length() > 28 ? label.substring(0, 28) + "…" : label), R.attr.cdText);
            chip.setCompoundDrawablesRelative(small(R.drawable.claudedroid_ic_send, 0), null, null, null);
            chip.setOnClickListener(v -> mActivity.showQueued(queued));
            chips.addView(chip);
        }
        int percent = mChat.getContextPercent();
        if (percent >= 0) {
            TextView context = statusChip(getString(R.string.claudedroid_context_chip, percent),
                percent >= 80 ? R.attr.cdError : R.attr.cdTextSecondary);
            Ring ring = new Ring(mActivity, percent, percent >= 80 ? ClaudedroidTheme.color(mActivity, R.attr.cdError) : ClaudedroidTheme.accent(mActivity));
            ring.setBounds(0, 0, dp(14), dp(14));
            context.setCompoundDrawablesRelative(ring, null, null, null);
            context.setOnClickListener(v -> showUsage());
            chips.addView(context);
        }
        String limit = limitText(mChat.getRateLimit());
        if (limit != null) {
            TextView chip = statusChip(limit, R.attr.cdError);
            chip.setOnClickListener(v -> showUsage());
            chips.addView(chip);
        }
        List<ClaudedroidChat.Task> tasks = mChat.getTasks();
        if (!tasks.isEmpty()) {
            TextView chip = statusChip(mActivity.getResources().getQuantityString(R.plurals.claudedroid_tasks_chip, tasks.size(), tasks.size()), R.attr.cdText);
            chip.setCompoundDrawablesRelative(small(R.drawable.claudedroid_ic_timer, 0), null, null, null);
            chip.setOnClickListener(v -> showTasks());
            chips.addView(chip);
        }
        if (chips.getChildCount() > 0) {
            android.widget.HorizontalScrollView scroll = new android.widget.HorizontalScrollView(mActivity);
            scroll.setHorizontalScrollBarEnabled(false);
            scroll.addView(chips);
            LinearLayout.LayoutParams params = matchWidth();
            params.topMargin = dp(4);
            mStatus.addView(scroll, params);
        }
        mStatus.setVisibility(mStatus.getChildCount() > 0 ? View.VISIBLE : View.GONE);
    }

    /** Another chat Claude is working in: a tap opens it. */
    private View apartChip(ClaudedroidChat apart) {
        boolean waiting = apart.getDoing() == ClaudedroidChat.Doing.WAITING;
        String title = apart.getTitle().isEmpty() ? getString(R.string.claudedroid_history_untitled) : apart.getTitle();
        TextView chip = statusChip(getString(waiting ? R.string.claudedroid_apart_chip_waiting : R.string.claudedroid_apart_chip,
            title.length() > 24 ? title.substring(0, 24).trim() + "…" : title), R.attr.cdText);
        if (waiting) chip.setTextColor(ClaudedroidTheme.accent(mActivity));
        chip.setCompoundDrawablesRelative(small(waiting ? R.drawable.claudedroid_ic_lock : R.drawable.claudedroid_ic_new_chat, 0), null, null, null);
        chip.setOnClickListener(v -> {
            if (ClaudedroidChatActivity.waitsForCopy(mActivity)) return;
            if (mChat.openApart(apart) != null) Toast.makeText(mActivity, R.string.claudedroid_apart_ended, Toast.LENGTH_LONG).show();
        });
        return chip;
    }

    private TextView statusChip(String text, int color) {
        TextView chip = newText(12, color);
        chip.setText(text);
        chip.setSingleLine(true);
        chip.setGravity(Gravity.CENTER_VERTICAL);
        chip.setCompoundDrawablePadding(dp(6));
        chip.setBackgroundResource(R.drawable.claudedroid_chip);
        chip.setPadding(dp(10), dp(5), dp(12), dp(5));
        LinearLayout.LayoutParams params = wrap();
        params.setMarginEnd(dp(6));
        chip.setLayoutParams(params);
        return chip;
    }

    /** "5-hour limit: 85% · resets 14:30" when the plan is near or at a limit, else null. */
    @Nullable
    private String limitText(@Nullable JSONObject info) {
        if (info == null) return null;
        String status = info.optString("status");
        double used = info.optDouble("utilization", -1);
        if (used >= 0 && used <= 1) used *= 100; // a fraction in some versions
        if ("allowed".equals(status) && used < 80) return null;
        String window = "seven_day".equals(info.optString("rateLimitType")) || info.optString("rateLimitType").startsWith("seven_day")
            ? getString(R.string.claudedroid_limit_week) : getString(R.string.claudedroid_limit_5h);
        String text = "rejected".equals(status) ? getString(R.string.claudedroid_limit_reached, window)
            : getString(R.string.claudedroid_limit_near, window, (int) Math.round(Math.max(used, 0)));
        long resets = info.optLong("resetsAt") * 1000;
        if (resets > 0 && resets < System.currentTimeMillis()) return null; // it already started over
        if (resets > 0) text += " · " + getString(R.string.claudedroid_limit_resets, resetTime(resets));
        return text;
    }

    /** A reset time: the hour today, or the day and hour. */
    private String resetTime(long millis) {
        boolean today = android.text.format.DateUtils.isToday(millis);
        return today ? DateFormat.getTimeInstance(DateFormat.SHORT).format(new Date(millis))
            : DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(new Date(millis));
    }

    private View createTodos(List<ClaudedroidTodos.Todo> todos) {
        LinearLayout card = new LinearLayout(mActivity);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackgroundResource(R.drawable.claudedroid_card);
        card.setPadding(dp(12), dp(8), dp(8), dp(8));
        int done = 0;
        ClaudedroidTodos.Todo current = null;
        for (ClaudedroidTodos.Todo todo : todos) {
            if (todo.done()) done++;
            else if (current == null || todo.running() && !current.running()) current = todo;
        }
        LinearLayout header = new LinearLayout(mActivity);
        header.setGravity(Gravity.CENTER_VERTICAL);
        TextView title = newText(13, R.attr.cdText);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setText(getString(R.string.claudedroid_todos_title, done, todos.size()));
        header.addView(title);
        TextView now = newText(13, R.attr.cdTextSecondary);
        now.setSingleLine(true);
        now.setEllipsize(TextUtils.TruncateAt.END);
        now.setPadding(dp(8), 0, dp(4), 0);
        if (current != null && !mTodosOpen)
            now.setText(current.running() && current.active != null && !current.active.isEmpty() ? current.active : current.text);
        header.addView(now, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        boolean finished = done == todos.size() && !mChat.isBusy();
        ImageView end = new ImageView(mActivity);
        end.setImageDrawable(ClaudedroidTheme.icon(mActivity, finished ? R.drawable.claudedroid_ic_close
            : mTodosOpen ? R.drawable.claudedroid_ic_chevron_up : R.drawable.claudedroid_ic_chevron_down,
            ClaudedroidTheme.color(mActivity, R.attr.cdTextSecondary)));
        end.setPadding(dp(4), dp(4), dp(4), dp(4));
        if (finished) {
            end.setContentDescription(getString(R.string.claudedroid_close));
            end.setOnClickListener(v -> mChat.clearTodos());
        }
        header.addView(end, new LinearLayout.LayoutParams(dp(26), dp(26)));
        header.setOnClickListener(v -> {
            mTodosOpen = !mTodosOpen;
            update();
        });
        card.addView(header, matchWidth());
        if (mTodosOpen) {
            for (ClaudedroidTodos.Todo todo : todos) {
                TextView line = newText(13, todo.done() ? R.attr.cdTextSecondary : R.attr.cdText);
                line.setText(todo.running() && todo.active != null && !todo.active.isEmpty() ? todo.active : todo.text);
                if (todo.done()) line.setPaintFlags(line.getPaintFlags() | android.graphics.Paint.STRIKE_THRU_TEXT_FLAG);
                if (todo.running()) line.setTypeface(Typeface.DEFAULT_BOLD);
                line.setCompoundDrawablePadding(dp(8));
                line.setCompoundDrawablesRelative(small(todo.done() ? R.drawable.claudedroid_ic_checkbox_on
                    : R.drawable.claudedroid_ic_checkbox_off, todo.running() ? 0 : R.attr.cdTextSecondary), null, null, null);
                line.setPadding(0, dp(5), 0, 0);
                card.addView(line, matchWidth());
            }
        }
        LinearLayout.LayoutParams params = matchWidth();
        params.topMargin = dp(4);
        card.setLayoutParams(params);
        return card;
    }

    /** The context window and the plan's limits, with "Compact". */
    private void showUsage() {
        if (mActivity.needsInstall()) return;
        LinearLayout content = new LinearLayout(mActivity);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(dp(24), dp(16), dp(24), dp(4));
        TextView context = newText(15, R.attr.cdText);
        TextView plan = newText(15, R.attr.cdText);
        context.setText(R.string.claudedroid_usage_loading);
        plan.setLineSpacing(0, 1.2f);
        context.setLineSpacing(0, 1.2f);
        content.addView(context, matchWidth());
        LinearLayout.LayoutParams planParams = matchWidth();
        planParams.topMargin = dp(14);
        content.addView(plan, planParams);
        AlertDialog dialog = new AlertDialog.Builder(mActivity)
            .setTitle(R.string.claudedroid_usage_title)
            .setView(content)
            .setPositiveButton(R.string.claudedroid_close, null)
            .setNegativeButton(R.string.claudedroid_usage_by_day, (d, w) -> ClaudedroidUsageActivity.open(mActivity))
            .setNeutralButton(R.string.claudedroid_usage_compact, (d, w) -> {
                if (mChat.isBusy()) Toast.makeText(mActivity, R.string.claudedroid_chat_busy, Toast.LENGTH_SHORT).show();
                else mChat.send("/compact", new ArrayList<>(), new ArrayList<>());
            })
            .show();
        mChat.requestUsage((response, error) -> {
            if (!dialog.isShowing()) return;
            if (response == null) {
                context.setText(R.string.claudedroid_usage_unknown);
                return;
            }
            context.setText(getString(R.string.claudedroid_usage_context, (int) Math.round(response.optDouble("percentage")),
                ClaudedroidUsage.formatTokens(response.optLong("totalTokens")), ClaudedroidUsage.formatTokens(response.optLong("maxTokens"))));
        }, (response, error) -> {
            if (!dialog.isShowing()) return;
            JSONObject limits = response == null ? null : response.optJSONObject("rate_limits");
            if (limits == null) {
                plan.setText(response != null ? getString(R.string.claudedroid_usage_no_plan) : "");
                return;
            }
            StringBuilder text = new StringBuilder();
            appendLimit(text, limits.optJSONObject("five_hour"), getString(R.string.claudedroid_limit_5h));
            appendLimit(text, limits.optJSONObject("seven_day"), getString(R.string.claudedroid_limit_week));
            plan.setText(text.length() > 0 ? text.toString().trim() : getString(R.string.claudedroid_usage_no_plan));
        });
    }

    private void appendLimit(StringBuilder text, @Nullable JSONObject window, String name) {
        if (window == null || window.isNull("utilization")) return;
        text.append(getString(R.string.claudedroid_usage_limit, name, (int) Math.round(window.optDouble("utilization"))));
        String resets = window.optString("resets_at");
        if (!resets.isEmpty() && !"null".equals(resets)) {
            try {
                java.text.SimpleDateFormat iso = new java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", java.util.Locale.ROOT);
                iso.setTimeZone(java.util.TimeZone.getTimeZone("UTC"));
                Date date = iso.parse(resets.length() > 19 ? resets.substring(0, 19) : resets);
                if (date != null) text.append(" · ").append(getString(R.string.claudedroid_limit_resets, resetTime(date.getTime())));
            } catch (Exception ignored) {}
        }
        text.append('\n');
    }

    /** Background commands and agents: see a command's output, or stop it. */
    private void showTasks() {
        List<ClaudedroidChat.Task> tasks = mChat.getTasks();
        if (tasks.isEmpty()) return;
        ClaudedroidSheet sheet = new ClaudedroidSheet(mActivity, getString(R.string.claudedroid_tasks_title));
        for (ClaudedroidChat.Task task : tasks) {
            String name = task.description.isEmpty() ? task.type : task.description;
            sheet.option(name, getString(task.isShell() ? R.string.claudedroid_tasks_shell : R.string.claudedroid_tasks_agent), false,
                () -> taskActions(task)).icon(task.isShell() ? R.drawable.claudedroid_ic_code : R.drawable.claudedroid_ic_timer);
        }
        sheet.show();
    }

    private void taskActions(ClaudedroidChat.Task task) {
        ClaudedroidSheet sheet = new ClaudedroidSheet(mActivity, task.description);
        if (task.isShell())
            sheet.option(getString(R.string.claudedroid_tasks_output), null, false,
                () -> ClaudedroidTaskOutput.show(mActivity, task.id, task.description)).icon(R.drawable.claudedroid_ic_text);
        sheet.option(getString(R.string.claudedroid_tasks_stop), null, false, () -> mChat.stopTask(task.id))
            .icon(R.drawable.claudedroid_ic_stop, R.attr.cdError);
        sheet.show();
    }

    /** A small ring that fills with the share of the context window in use. */
    private static final class Ring extends android.graphics.drawable.Drawable {
        private final android.graphics.Paint mPaint = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        private final int mPercent;
        private final int mColor;

        Ring(Context context, int percent, int color) {
            mPercent = Math.max(0, Math.min(100, percent));
            mColor = color;
            mPaint.setStyle(android.graphics.Paint.Style.STROKE);
            mPaint.setStrokeWidth(2.5f * context.getResources().getDisplayMetrics().density);
            mPaint.setStrokeCap(android.graphics.Paint.Cap.ROUND);
        }

        @Override
        public void draw(@NonNull android.graphics.Canvas canvas) {
            android.graphics.RectF box = new android.graphics.RectF(getBounds());
            float inset = mPaint.getStrokeWidth() / 2;
            box.inset(inset, inset);
            mPaint.setColor((mColor & 0x00FFFFFF) | 0x40000000);
            canvas.drawOval(box, mPaint);
            mPaint.setColor(mColor);
            canvas.drawArc(box, -90, 360f * mPercent / 100, false, mPaint);
        }

        @Override public void setAlpha(int alpha) { mPaint.setAlpha(alpha); }
        @Override public void setColorFilter(@Nullable android.graphics.ColorFilter filter) { mPaint.setColorFilter(filter); }
        @Override public int getOpacity() { return android.graphics.PixelFormat.TRANSLUCENT; }
    }
}
