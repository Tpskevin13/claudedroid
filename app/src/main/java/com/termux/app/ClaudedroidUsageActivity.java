package com.termux.app;

import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.text.InputType;
import android.text.TextUtils;
import android.text.format.DateUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.annotation.Nullable;

import com.termux.R;

import java.util.ArrayList;
import java.util.Calendar;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeSet;

/**
 * Claudedroid: how much Claude is used (Settings › Work, and "Usage" in the chat): a chart by day,
 * the projects from the one that uses most, the limit for a day and the same numbers as a list.
 * Tapping a day or a project shows only that one.
 */
public class ClaudedroidUsageActivity extends ClaudedroidScreen {

    private static final int[] PERIODS = {7, 30};

    private LinearLayout mContent;
    private ClaudedroidUsage.Log mLog;
    private int mDays = PERIODS[0];
    private boolean mInCost = true;
    /** What was tapped, or null. */
    private String mDay, mProject;

    static void open(Context context) {
        context.startActivity(new Intent(context, ClaudedroidUsageActivity.class));
    }

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        LinearLayout root = createScreen(getString(R.string.claudedroid_usage_title));
        ScrollView scroll = new ScrollView(this);
        mContent = new LinearLayout(this);
        mContent.setOrientation(LinearLayout.VERTICAL);
        mContent.setPadding(0, 0, 0, dp(24));
        scroll.addView(mContent);
        root.addView(scroll, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));
    }

    @Override
    protected void onResume() {
        super.onResume();
        ClaudedroidUsage.load(log -> {
            if (isDestroyed()) return;
            mLog = log;
            show();
        });
    }

    /** The days of the period, today the last one. */
    private List<Calendar> days() {
        List<Calendar> days = new ArrayList<>();
        for (int i = mDays - 1; i >= 0; i--) {
            Calendar day = Calendar.getInstance();
            day.add(Calendar.DATE, -i);
            days.add(day);
        }
        return days;
    }

    private void show() {
        mContent.removeAllViews();
        List<Calendar> days = days();
        String[] names = new String[mDays];
        for (int i = 0; i < mDays; i++) names[i] = ClaudedroidUsage.day(days.get(i).getTimeInMillis());

        ClaudedroidUsage.Amount total = new ClaudedroidUsage.Amount();
        Map<String, ClaudedroidUsage.Amount> projects = new HashMap<>();
        double[] values = new double[mDays];
        String[] labels = new String[mDays];
        int chosen = -1;
        for (int i = 0; i < mDays; i++) {
            ClaudedroidUsage.Amount amount = mLog.of(names[i], mProject);
            values[i] = amount.get(mInCost);
            // The name of each day, or a date every week.
            labels[i] = mDays <= 7 || (mDays - 1 - i) % 7 == 0 ? ClaudedroidLocale.date(this, mDays <= 7 ? "EEE" : "Md", days.get(i).getTimeInMillis()) : "";
            if (names[i].equals(mDay)) chosen = i;
            if (mDay != null && !names[i].equals(mDay)) continue;
            total.add(amount);
            Map<String, ClaudedroidUsage.Amount> used = mLog.days.get(names[i]);
            if (used != null) for (String id : used.keySet()) {
                if (!projects.containsKey(id)) projects.put(id, new ClaudedroidUsage.Amount());
                projects.get(id).add(used.get(id));
            }
        }

        if (mProject != null && !projects.containsKey(mProject)) projects.put(mProject, new ClaudedroidUsage.Amount()); // to tap it again

        addFilters();
        addTotal(total, chosen < 0 ? getString(R.string.claudedroid_usage_last_days, mDays) : longDate(days.get(chosen)), names[mDays - 1]);
        double limit = ClaudedroidUsage.getLimit(this, mInCost);
        ClaudedroidUsageChart chart = new ClaudedroidUsageChart(this, values, labels, mInCost, mProject == null ? limit : 0, chosen, index -> {
            mDay = names[index].equals(mDay) ? null : names[index];
            show();
        });
        chart.setContentDescription(getString(R.string.claudedroid_usage_chart));
        addCard(chart);
        addProjects(projects);

        mContent.addView(newHeader(getString(R.string.claudedroid_usage_day_limit)));
        mContent.addView(newRow(R.drawable.claudedroid_ic_bell, limit > 0 ? ClaudedroidUsage.format(limit, mInCost) : getString(R.string.claudedroid_usage_no_limit),
            getString(R.string.claudedroid_usage_limit_text), () -> askLimit(false)));
        addMonthLimit(names[mDays - 1]);
        addList(days, names);
        TextView note = ClaudedroidViews.newText(this, 12, R.attr.cdTextSecondary);
        note.setText(R.string.claudedroid_usage_note);
        note.setPadding(dp(20), dp(20), dp(20), 0);
        mContent.addView(note);
    }

    private void addMonthLimit(String today) {
        double limit = ClaudedroidUsage.getMonthLimit(this, mInCost), used = mLog.ofMonth(today).get(mInCost);
        String amount = ClaudedroidUsage.format(used, mInCost);
        mContent.addView(newHeader(getString(R.string.claudedroid_usage_month_limit)));
        mContent.addView(newRow(R.drawable.claudedroid_ic_calendar, limit > 0 ? ClaudedroidUsage.format(limit, mInCost) : getString(R.string.claudedroid_usage_no_limit),
            (limit > 0 ? getString(R.string.claudedroid_usage_month_part, amount, Math.round(used * 100 / limit)) : getString(R.string.claudedroid_usage_month_used, amount))
                + "\n" + getString(R.string.claudedroid_usage_month_text), () -> askLimit(true)));
    }

    private String longDate(Calendar day) {
        return DateUtils.isToday(day.getTimeInMillis()) ? getString(R.string.claudedroid_usage_today)
            : ClaudedroidLocale.date(this, "EEEEMMMMd", day.getTimeInMillis());
    }

    // ---------------------------------------------------------------- the parts

    private void addFilters() {
        LinearLayout row = new LinearLayout(this);
        row.setPadding(dp(16), dp(8), dp(16), dp(4));
        for (int period : PERIODS) addChip(row, getString(R.string.claudedroid_usage_days, period), mDays == period, () -> {
            mDays = period;
            mDay = null;
        });
        row.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1));
        addChip(row, getString(R.string.claudedroid_options_usage_cost), mInCost, () -> mInCost = true);
        addChip(row, getString(R.string.claudedroid_options_usage_tokens), !mInCost, () -> mInCost = false);
        mContent.addView(row);
    }

    private void addChip(LinearLayout row, String text, boolean on, Runnable action) {
        TextView chip = ClaudedroidViews.newText(this, 14, on ? R.attr.cdText : R.attr.cdTextSecondary);
        chip.setText(text);
        chip.setGravity(Gravity.CENTER);
        chip.setMinHeight(dp(40));
        chip.setPadding(dp(14), 0, dp(14), 0);
        if (on) chip.setTypeface(Typeface.DEFAULT_BOLD);
        GradientDrawable background = new GradientDrawable();
        background.setCornerRadius(dp(20));
        background.setColor(on ? ClaudedroidTheme.color(this, R.attr.cdSurface) : 0);
        background.setStroke(dp(1), on ? ClaudedroidTheme.accent(this) : ClaudedroidTheme.color(this, R.attr.cdTrack));
        chip.setBackground(background);
        chip.setSelected(on);
        chip.setOnClickListener(v -> {
            action.run();
            show();
        });
        LinearLayout.LayoutParams params = ClaudedroidViews.wrap();
        params.setMarginEnd(row.getChildCount() == 4 ? 0 : dp(6)); // the last one
        row.addView(chip, params);
    }

    /** The number of what is on screen, and under it the other one: tokens for a cost, a cost for tokens. */
    private void addTotal(ClaudedroidUsage.Amount total, String when, String today) {
        TextView caption = ClaudedroidViews.newText(this, 14, R.attr.cdTextSecondary);
        caption.setText(mProject == null ? when : when + "  ·  " + nameOf(mProject));
        caption.setPadding(dp(20), dp(14), dp(20), 0);
        mContent.addView(caption);
        TextView number = ClaudedroidViews.newText(this, 34, R.attr.cdText);
        number.setText(ClaudedroidUsage.format(total.get(mInCost), mInCost));
        number.setTypeface(Typeface.DEFAULT_BOLD);
        number.setPadding(dp(20), 0, dp(20), 0);
        mContent.addView(number);
        TextView under = ClaudedroidViews.newText(this, 13, R.attr.cdTextSecondary);
        String other = mInCost ? getString(R.string.claudedroid_usage_tokens, ClaudedroidUsage.formatTokens(total.tokens)) : ClaudedroidUsage.format(total.cost, true);
        under.setText(mDay != null ? other : other + "  ·  " + getString(R.string.claudedroid_usage_today_amount,
            ClaudedroidUsage.format(mLog.of(today, mProject).get(mInCost), mInCost)));
        under.setPadding(dp(20), 0, dp(20), dp(12));
        mContent.addView(under);
    }

    private void addCard(View view) {
        FrameLayout card = new FrameLayout(this);
        card.setBackgroundResource(R.drawable.claudedroid_settings_card);
        card.setPadding(dp(14), dp(12), dp(14), dp(10));
        card.addView(view);
        LinearLayout.LayoutParams params = ClaudedroidViews.matchWidth();
        params.setMargins(dp(12), 0, dp(12), 0);
        mContent.addView(card, params);
    }

    private String nameOf(String id) {
        for (ClaudedroidProjects.Project project : ClaudedroidProjects.list(this)) if (project.id.equals(id)) return project.name;
        String name = mLog.names.get(id);
        return name == null ? id : name; // it is gone
    }

    /** The one that uses most, first. */
    private void addProjects(Map<String, ClaudedroidUsage.Amount> projects) {
        mContent.addView(newHeader(getString(R.string.claudedroid_usage_projects)));
        List<String> ids = new ArrayList<>(projects.keySet());
        Collections.sort(ids, (a, b) -> Double.compare(projects.get(b).get(mInCost), projects.get(a).get(mInCost)));
        if (ids.isEmpty()) {
            TextView none = ClaudedroidViews.newText(this, 14, R.attr.cdTextSecondary);
            none.setText(R.string.claudedroid_usage_nothing);
            none.setPadding(dp(20), dp(4), dp(20), dp(8));
            mContent.addView(none);
            return;
        }
        double most = projects.get(ids.get(0)).get(mInCost);
        for (String id : ids) {
            double value = projects.get(id).get(mInCost);
            boolean on = id.equals(mProject);
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.VERTICAL);
            row.setBackgroundResource(R.drawable.claudedroid_drawer_row); // before the padding: its inset would replace it
            row.setPadding(dp(20), dp(9), dp(20), dp(11));
            row.setSelected(on);
            row.setOnClickListener(v -> {
                mProject = on ? null : id;
                show();
            });
            row.addView(newLine(nameOf(id), ClaudedroidUsage.format(value, mInCost), on));
            View bar = new View(this);
            GradientDrawable shape = new GradientDrawable();
            float round = dp(4);
            shape.setCornerRadii(new float[]{0, 0, round, round, round, round, 0, 0});
            shape.setColor(ClaudedroidTheme.accent(this));
            bar.setBackground(shape);
            if (mProject != null && !on) bar.setAlpha(0.35f);
            LinearLayout track = new LinearLayout(this); // the bar takes its part of the width
            float part = value <= 0 ? 0 : (float) Math.max(0.01, value / most); // something is not nothing
            track.addView(bar, new LinearLayout.LayoutParams(0, dp(8), part));
            track.addView(new View(this), new LinearLayout.LayoutParams(0, dp(8), 1 - part));
            LinearLayout.LayoutParams params = ClaudedroidViews.matchWidth();
            params.topMargin = dp(6);
            row.addView(track, params);
            mContent.addView(row);
        }
    }

    /** A name and, at the end, its number. */
    private LinearLayout newLine(CharSequence name, CharSequence value, boolean bold) {
        LinearLayout line = new LinearLayout(this);
        TextView first = ClaudedroidViews.newText(this, 14, R.attr.cdText), second = ClaudedroidViews.newText(this, 14, R.attr.cdText);
        first.setText(name);
        first.setSingleLine(true);
        first.setEllipsize(TextUtils.TruncateAt.END);
        second.setText(value);
        second.setFontFeatureSettings("tnum"); // the digits, one under the other
        if (bold) for (TextView text : new TextView[]{first, second}) text.setTypeface(Typeface.DEFAULT_BOLD);
        line.addView(first, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        LinearLayout.LayoutParams params = ClaudedroidViews.wrap();
        params.setMarginStart(dp(12));
        line.addView(second, params);
        return line;
    }

    /** The same as the chart, for who cannot see it or wants both numbers. */
    private void addList(List<Calendar> days, String[] names) {
        TreeSet<Integer> used = new TreeSet<>(Collections.reverseOrder());
        for (int i = 0; i < names.length; i++) if (mLog.days.containsKey(names[i]) && mLog.of(names[i], mProject).tokens + mLog.of(names[i], mProject).cost > 0) used.add(i);
        if (used.isEmpty()) return;
        mContent.addView(newHeader(getString(R.string.claudedroid_usage_each_day)));
        for (int i : used) {
            ClaudedroidUsage.Amount amount = mLog.of(names[i], mProject);
            LinearLayout line = newLine(longDate(days.get(i)), ClaudedroidUsage.format(amount.cost, true) + "  ·  "
                + getString(R.string.claudedroid_usage_tokens, ClaudedroidUsage.formatTokens(amount.tokens)), names[i].equals(mDay));
            line.setPadding(dp(20), dp(7), dp(20), dp(7));
            mContent.addView(line);
        }
    }

    // ---------------------------------------------------------------- the limit

    private void askLimit(boolean month) {
        boolean inCost = mInCost;
        double limit = month ? ClaudedroidUsage.getMonthLimit(this, inCost) : ClaudedroidUsage.getLimit(this, inCost);
        EditText input = new EditText(this);
        input.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL);
        input.setHint(inCost ? R.string.claudedroid_usage_limit_cost : R.string.claudedroid_usage_limit_tokens);
        if (limit > 0) input.setText(new java.math.BigDecimal(String.format(Locale.US, "%.3f", inCost ? limit : limit / 1_000_000)).stripTrailingZeros().toPlainString());
        input.setSelection(input.length());
        FrameLayout frame = new FrameLayout(this);
        frame.setPadding(dp(20), 0, dp(20), 0);
        frame.addView(input);
        new AlertDialog.Builder(this)
            .setTitle(month ? R.string.claudedroid_usage_month_limit : R.string.claudedroid_usage_day_limit)
            .setMessage(month ? inCost ? R.string.claudedroid_usage_month_ask_cost : R.string.claudedroid_usage_month_ask_tokens
                : inCost ? R.string.claudedroid_usage_ask_cost : R.string.claudedroid_usage_ask_tokens)
            .setView(frame)
            .setPositiveButton(R.string.claudedroid_style_save, (dialog, which) -> {
                double value = 0; // empty: no limit
                try {
                    value = Double.parseDouble(input.getText().toString().trim().replace(',', '.'));
                } catch (NumberFormatException ignored) {}
                if (!inCost) value *= 1_000_000;
                if (month) ClaudedroidUsage.setMonthLimit(this, inCost, value);
                else ClaudedroidUsage.setLimit(this, inCost, value);
                show();
            })
            .setNegativeButton(R.string.claudedroid_chat_cancel, null)
            .show();
    }
}
