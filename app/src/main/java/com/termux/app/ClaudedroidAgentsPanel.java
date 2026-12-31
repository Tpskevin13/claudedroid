package com.termux.app;

import android.app.Activity;
import android.app.AlertDialog;
import android.graphics.Typeface;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;

import com.termux.R;

import java.util.ArrayList;
import java.util.List;

/**
 * Claudedroid: the panel with the agents that work for a chat (Ultracode, or the ones Claude sends by
 * itself): what each one is doing, what it used, and a button to stop them. It is drawn again every
 * second while it is open.
 */
final class ClaudedroidAgentsPanel {

    private static final long REFRESH_MS = 1000;

    private final Activity mActivity;
    private final ClaudedroidChat mChat;
    private final ClaudedroidSheet mSheet;
    private final LinearLayout mList;
    /** A finger is on the list: drawing it again would lose the tap. */
    private boolean mTouched;
    private final Handler mHandler = new Handler(Looper.getMainLooper());

    static void show(Activity activity, ClaudedroidChat chat) {
        ClaudedroidAgentsPanel panel = new ClaudedroidAgentsPanel(activity, chat);
        panel.draw();
        panel.mSheet.show();
        panel.mHandler.postDelayed(panel.mRefresh, REFRESH_MS);
    }

    private ClaudedroidAgentsPanel(Activity activity, ClaudedroidChat chat) {
        mActivity = activity;
        mChat = chat;
        mSheet = new ClaudedroidSheet(activity, activity.getString(R.string.claudedroid_team_title));
        mList = new LinearLayout(activity) {
            @Override
            public boolean dispatchTouchEvent(android.view.MotionEvent event) {
                int action = event.getActionMasked();
                mTouched = action != android.view.MotionEvent.ACTION_UP && action != android.view.MotionEvent.ACTION_CANCEL;
                return super.dispatchTouchEvent(event);
            }
        };
        mList.setOrientation(LinearLayout.VERTICAL);
        mSheet.view(mList);
    }

    private final Runnable mRefresh = new Runnable() {
        @Override
        public void run() {
            if (!mSheet.isShowing()) return;
            if (!mTouched) draw();
            mHandler.postDelayed(this, REFRESH_MS);
        }
    };

    private void draw() {
        mList.removeAllViews();
        for (ClaudedroidAgents.Team team : mChat.getAgents().list()) mList.addView(team(team));
        if (mList.getChildCount() > 0) return;
        TextView none = text(14, R.attr.cdTextSecondary);
        none.setText(R.string.claudedroid_team_none);
        none.setPadding(dp(12), dp(8), dp(12), dp(8));
        mList.addView(none);
    }

    private View team(ClaudedroidAgents.Team team) {
        LinearLayout card = new LinearLayout(mActivity);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackgroundResource(R.drawable.claudedroid_card);
        card.setPadding(dp(12), dp(10), dp(12), dp(10));
        boolean working = team.state == ClaudedroidAgents.State.WORKING;

        LinearLayout header = new LinearLayout(mActivity);
        header.setGravity(Gravity.CENTER_VERTICAL);
        TextView name = text(15, R.attr.cdText);
        name.setTypeface(Typeface.DEFAULT_BOLD);
        name.setText(team.name);
        name.setMaxLines(2);
        name.setEllipsize(TextUtils.TruncateAt.END);
        header.addView(name, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        if (working) {
            TextView stop = text(14, R.attr.cdError);
            stop.setText(R.string.claudedroid_tasks_stop);
            stop.setTypeface(Typeface.DEFAULT_BOLD);
            stop.setGravity(Gravity.CENTER);
            stop.setMinHeight(dp(40));
            stop.setPadding(dp(14), 0, dp(4), 0);
            stop.setOnClickListener(v -> new AlertDialog.Builder(mActivity)
                .setMessage(mActivity.getString(R.string.claudedroid_team_stop, team.name))
                .setPositiveButton(R.string.claudedroid_tasks_stop, (d, w) -> mChat.stopTask(team.id))
                .setNegativeButton(R.string.claudedroid_chat_cancel, null).show());
            header.addView(stop);
        } else {
            header.addView(state(team.state), new LinearLayout.LayoutParams(dp(18), dp(18)));
        }
        card.addView(header, ClaudedroidViews.matchWidth());

        List<String> facts = new ArrayList<>();
        if (!team.agents.isEmpty()) facts.add(mActivity.getString(R.string.claudedroid_team_count, team.ended(), team.count()));
        addUse(facts, team.tokens, team.tools, team.time());
        card.addView(line(TextUtils.join(" · ", facts), 1));
        if (!team.agents.isEmpty() && working) {
            ProgressBar bar = new ProgressBar(mActivity, null, android.R.attr.progressBarStyleHorizontal);
            bar.setMax(team.count());
            bar.setProgress(team.ended());
            bar.setProgressTintList(android.content.res.ColorStateList.valueOf(ClaudedroidTheme.accent(mActivity)));
            card.addView(bar, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(12)));
        } else if (team.agents.isEmpty() && working && !team.doing.isEmpty()) {
            card.addView(line(team.doing, 2));
        }

        String phase = "";
        for (ClaudedroidAgents.Agent agent : team.agents.values()) {
            if (!agent.phase.isEmpty() && !agent.phase.equals(phase)) {
                TextView title = text(12, 0);
                title.setText(phase = agent.phase);
                title.setTypeface(Typeface.DEFAULT_BOLD);
                title.setPadding(0, dp(10), 0, 0);
                card.addView(title);
            }
            card.addView(agent(agent), ClaudedroidViews.matchWidth());
        }
        LinearLayout.LayoutParams params = ClaudedroidViews.matchWidth();
        params.bottomMargin = dp(8);
        card.setLayoutParams(params);
        return card;
    }

    private View agent(ClaudedroidAgents.Agent agent) {
        LinearLayout row = new LinearLayout(mActivity);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, dp(8), 0, dp(4));
        row.addView(state(agent.state), new LinearLayout.LayoutParams(dp(16), dp(16)));

        LinearLayout labels = new LinearLayout(mActivity);
        labels.setOrientation(LinearLayout.VERTICAL);
        labels.setPadding(dp(10), 0, 0, 0);
        TextView name = text(14, R.attr.cdText);
        name.setText(agent.name);
        name.setSingleLine(true);
        name.setEllipsize(TextUtils.TruncateAt.END);
        labels.addView(name);
        List<String> facts = new ArrayList<>();
        if (agent.state == ClaudedroidAgents.State.WAITING) facts.add(mActivity.getString(R.string.claudedroid_team_waiting));
        else addUse(facts, agent.tokens, agent.tools, agent.state == ClaudedroidAgents.State.WORKING
            ? System.currentTimeMillis() - agent.started : agent.duration);
        labels.addView(line(TextUtils.join(" · ", facts), 1));
        String now = agent.state == ClaudedroidAgents.State.WORKING ? agent.doing : agent.result;
        if (!now.isEmpty()) labels.addView(line(now, 2));
        row.addView(labels, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));

        row.setOnClickListener(v -> new AlertDialog.Builder(mActivity)
            .setTitle(agent.name)
            .setMessage(mActivity.getString(R.string.claudedroid_team_task) + "\n" + agent.prompt
                + (agent.result.isEmpty() ? "" : "\n\n" + mActivity.getString(R.string.claudedroid_team_result) + "\n" + agent.result))
            .setPositiveButton(R.string.claudedroid_close, null).show());
        return row;
    }

    /** What it used: "12k tokens · 3 tools · 0:42". */
    private void addUse(List<String> facts, long tokens, int tools, long millis) {
        if (tokens > 0) facts.add(mActivity.getString(R.string.claudedroid_team_tokens, ClaudedroidUsage.formatTokens(tokens)));
        if (tools > 0) facts.add(mActivity.getResources().getQuantityString(R.plurals.claudedroid_agent_tools, tools, tools));
        if (millis > 0) facts.add(android.text.format.DateUtils.formatElapsedTime(millis / 1000));
    }

    private View state(ClaudedroidAgents.State state) {
        if (state == ClaudedroidAgents.State.WORKING) {
            // Not a spinner: drawn again every second, it would start over each time.
            android.graphics.drawable.GradientDrawable dot = new android.graphics.drawable.GradientDrawable();
            dot.setShape(android.graphics.drawable.GradientDrawable.OVAL);
            dot.setColor(ClaudedroidTheme.accent(mActivity));
            View view = new View(mActivity);
            view.setBackground(new android.graphics.drawable.InsetDrawable(dot, dp(4)));
            return view;
        }
        ImageView icon = new ImageView(mActivity);
        boolean failed = state == ClaudedroidAgents.State.FAILED;
        icon.setImageDrawable(ClaudedroidTheme.icon(mActivity, failed ? R.drawable.claudedroid_ic_close
            : state == ClaudedroidAgents.State.DONE ? R.drawable.claudedroid_ic_check : R.drawable.claudedroid_ic_timer,
            ClaudedroidTheme.color(mActivity, failed ? R.attr.cdError : R.attr.cdTextSecondary)));
        return icon;
    }

    private TextView line(String value, int lines) {
        TextView line = text(12, R.attr.cdTextSecondary);
        line.setText(value.replace('\n', ' '));
        line.setMaxLines(lines);
        line.setEllipsize(TextUtils.TruncateAt.END);
        line.setPadding(0, dp(2), 0, 0);
        return line;
    }

    /** @param color a theme attribute, or 0 for the accent color. */
    private TextView text(int sp, int color) {
        TextView view = ClaudedroidViews.newText(mActivity, sp, color == 0 ? R.attr.cdText : color);
        if (color == 0) view.setTextColor(ClaudedroidTheme.accent(mActivity));
        return view;
    }

    private int dp(int value) {
        return ClaudedroidViews.dp(mActivity, value);
    }
}
