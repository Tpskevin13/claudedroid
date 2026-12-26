package com.termux.app;

import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.text.InputType;
import android.text.format.DateUtils;
import android.view.ViewGroup;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.Nullable;

import com.termux.R;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

import io.noties.markwon.Markwon;
import io.noties.markwon.ext.strikethrough.StrikethroughPlugin;
import io.noties.markwon.linkify.LinkifyPlugin;

/**
 * Claudedroid: the pull requests and issues of a project on GitHub (from the Git screen): the
 * list, one of them with its comments and changes, and making new ones.
 */
public final class ClaudedroidIssuesActivity extends ClaudedroidScreen {

    private static final String EXTRA_PROJECT = "project";

    private ClaudedroidProjects.Project mProject;
    private File mDirectory;
    private LinearLayout mContent;
    private ScrollView mScroll;
    private ProgressBar mProgress;
    private Markwon mMarkwon;
    private boolean mRunning;
    /** The window with what the user is writing: it stays until GitHub has it. */
    @Nullable private AlertDialog mWriting;

    /** What is listed: pull requests or issues, the open ones or the closed ones. */
    private boolean mPulls = true, mOpen = true;
    /** Null while it is loading, or could not be read. */
    @Nullable private List<ClaudedroidIssues.Issue> mList;
    /** The one on screen, over the list. */
    @Nullable private ClaudedroidIssues.Detail mDetail;
    /** Why there is no list. */
    @Nullable private String mNote;

    static void open(Context context, ClaudedroidProjects.Project project) {
        context.startActivity(new Intent(context, ClaudedroidIssuesActivity.class).putExtra(EXTRA_PROJECT, project.id));
    }

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        String id = getIntent().getStringExtra(EXTRA_PROJECT);
        for (ClaudedroidProjects.Project project : ClaudedroidProjects.list(this)) if (project.id.equals(id)) mProject = project;
        if (mProject == null) {
            finish();
            return;
        }
        mDirectory = mProject.getDirectory();
        LinearLayout root = createScreen("GitHub");
        setTitles("GitHub", mProject.name);
        addButton(R.drawable.claudedroid_ic_refresh, R.string.claudedroid_git_fetch, this::refresh);
        mProgress = newProgress();
        root.addView(mProgress, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(6)));
        mContent = new LinearLayout(this);
        mContent.setOrientation(LinearLayout.VERTICAL);
        mContent.setPadding(0, 0, 0, dp(24));
        mScroll = new ScrollView(this);
        mScroll.addView(mContent);
        root.addView(mScroll, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));
        mMarkwon = Markwon.builder(this).usePlugin(StrikethroughPlugin.create()).usePlugin(LinkifyPlugin.create()).build();
        load();
    }

    @Override
    public void onBackPressed() {
        if (mDetail == null) {
            super.onBackPressed();
            return;
        }
        mDetail = null;
        fill();
    }

    // ---------------------------------------------------------------- commands

    private interface Command {
        void run(ClaudedroidGit.OnResult onResult);
    }

    private interface Done {
        void on(String output);
    }

    private void run(Command command, Done done) {
        if (mRunning) return;
        setRunning(true);
        command.run(result -> {
            if (isDestroyed()) return;
            setRunning(false);
            if (result.ok) done.on(result.output);
            else if (result.isSignIn()) ClaudedroidGitActivity.askSignIn(this, () -> run(command, done));
            else ClaudedroidGitActivity.showError(this, result.output);
        });
    }

    private void setRunning(boolean running) {
        mRunning = running;
        mProgress.setVisibility(running ? ProgressBar.VISIBLE : ProgressBar.INVISIBLE);
        if (mWriting != null && mWriting.isShowing()) mWriting.getButton(AlertDialog.BUTTON_POSITIVE).setEnabled(!running);
    }

    private void refresh() {
        if (mDetail != null) read(mDetail.issue.pull, mDetail.issue.number);
        else load();
    }

    private void load() {
        if (mRunning) return;
        mList = null;
        mNote = null;
        if (ClaudedroidGitHub.user() == null) {
            mNote = getString(R.string.claudedroid_git_sign_in_text);
            fill();
            return;
        }
        fill();
        boolean pulls = mPulls;
        setRunning(true);
        ClaudedroidIssues.list(this, mDirectory, pulls, mOpen, result -> {
            if (isDestroyed()) return;
            setRunning(false);
            mList = result.ok ? ClaudedroidIssues.parseList(pulls, result.output) : null;
            if (ClaudedroidIssues.isElsewhere(result)) mNote = getString(R.string.claudedroid_issues_elsewhere);
            else if (mList == null) mNote = result.output.trim();
            fill();
            if (result.isSignIn()) ClaudedroidGitActivity.askSignIn(this, this::load);
        });
    }

    private void read(boolean pull, int number) {
        run(onResult -> ClaudedroidIssues.read(this, mDirectory, pull, number, onResult), output -> {
            ClaudedroidIssues.Detail detail = ClaudedroidIssues.parseDetail(pull, output);
            if (detail == null) {
                ClaudedroidGitActivity.showError(this, output);
                return;
            }
            mDetail = detail;
            fill();
            mScroll.scrollTo(0, 0);
        });
    }

    // ---------------------------------------------------------------- what is shown

    private void show(boolean pulls, boolean open) {
        if (mRunning) return;
        mPulls = pulls;
        mOpen = open;
        load();
    }

    private void fill() {
        mContent.removeAllViews();
        if (mDetail != null) {
            fillDetail(mDetail);
            return;
        }
        LinearLayout kinds = newButtons();
        addChoice(kinds, getString(R.string.claudedroid_issues_pulls), mPulls, () -> show(true, mOpen));
        addChoice(kinds, getString(R.string.claudedroid_issues_issues), !mPulls, () -> show(false, mOpen));
        mContent.addView(kinds);
        if (mNote != null) {
            mContent.addView(newNote(mNote));
            if (ClaudedroidGitHub.user() == null) {
                LinearLayout buttons = newButtons();
                addMain(buttons, getString(R.string.claudedroid_git_sign_in), () -> ClaudedroidGitHub.login(this, () -> {
                    if (!isDestroyed() && ClaudedroidGitHub.user() != null) load();
                }));
                mContent.addView(buttons);
            }
            return;
        }
        LinearLayout buttons = newButtons();
        addMain(buttons, getString(mPulls ? R.string.claudedroid_issues_new_pull : R.string.claudedroid_issues_new_issue), mPulls ? this::askPull : this::askIssue);
        addChip(buttons, R.drawable.claudedroid_ic_tune, getString(mOpen ? R.string.claudedroid_issues_open : R.string.claudedroid_issues_closed), () -> show(mPulls, !mOpen));
        mContent.addView(buttons);
        if (mList == null) return; // it is coming
        if (mList.isEmpty()) mContent.addView(newNote(getString(R.string.claudedroid_issues_none)));
        for (ClaudedroidIssues.Issue issue : mList) {
            String text = "#" + issue.number + " · " + issue.author + " · " + when(issue.updated)
                + (issue.draft ? " · " + getString(R.string.claudedroid_issues_draft) : "");
            mContent.addView(newRow(icon(issue), issue.title, text, () -> read(issue.pull, issue.number)));
        }
        if (mList.size() == ClaudedroidIssues.MAX) mContent.addView(newNote(getString(R.string.claudedroid_issues_more, ClaudedroidIssues.MAX)));
    }

    private static int icon(ClaudedroidIssues.Issue issue) {
        if (!issue.isOpen()) return "MERGED".equals(issue.state) ? R.drawable.claudedroid_ic_check : R.drawable.claudedroid_ic_close;
        return issue.pull ? R.drawable.claudedroid_ic_branch : R.drawable.claudedroid_ic_info;
    }

    private static CharSequence when(long time) {
        return time == 0 ? "?" : DateUtils.getRelativeTimeSpanString(time, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS);
    }

    private int stateName(ClaudedroidIssues.Issue issue) {
        if (issue.draft && issue.isOpen()) return R.string.claudedroid_issues_draft;
        return issue.isOpen() ? R.string.claudedroid_issues_state_open
            : "MERGED".equals(issue.state) ? R.string.claudedroid_issues_state_merged : R.string.claudedroid_issues_state_closed;
    }

    private void fillDetail(ClaudedroidIssues.Detail detail) {
        ClaudedroidIssues.Issue issue = detail.issue;
        TextView title = ClaudedroidViews.newText(this, 19, R.attr.cdText);
        title.setText(issue.title);
        title.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        title.setTextIsSelectable(true);
        title.setPadding(dp(20), dp(12), dp(20), dp(4));
        mContent.addView(title);
        List<String> facts = new ArrayList<>();
        facts.add("#" + issue.number);
        facts.add(getString(stateName(issue)));
        facts.add(issue.author);
        facts.add(String.valueOf(when(issue.updated)));
        if (issue.pull) {
            facts.add(issue.branch + " → " + detail.base);
            facts.add("+" + detail.added + " −" + detail.removed);
            if (detail.checks > 0) facts.add(getString(detail.failed > 0 ? R.string.claudedroid_issues_checks_failed
                : detail.pending > 0 ? R.string.claudedroid_issues_checks_pending : R.string.claudedroid_issues_checks_ok));
        }
        TextView text = newNote(String.join(" · ", facts));
        text.setTextSize(13);
        if (detail.failed > 0) text.setTextColor(ClaudedroidTheme.color(this, R.attr.cdError));
        mContent.addView(text);

        LinearLayout buttons = newButtons();
        addMain(buttons, getString(R.string.claudedroid_issues_ask), () -> {
            ClaudedroidChatActivity.ask(this, getString(issue.pull ? R.string.claudedroid_issues_ask_pull : R.string.claudedroid_issues_ask_issue, issue.number));
            finish();
        });
        if (issue.pull)
            addChip(buttons, R.drawable.claudedroid_ic_code, getString(R.string.claudedroid_git_changes), () ->
                run(onResult -> ClaudedroidIssues.diff(this, mDirectory, issue.number, onResult), diff ->
                    ClaudedroidToolDetail.diff(this, issue.title, diff).show()));
        mContent.addView(buttons);
        mContent.addView(newMarkdown(detail.body.isEmpty() ? getString(R.string.claudedroid_issues_no_text) : detail.body));

        if (issue.pull && issue.isOpen())
            mContent.addView(newRow(R.drawable.claudedroid_ic_down, getString(R.string.claudedroid_issues_checkout), getString(R.string.claudedroid_issues_checkout_text), () -> checkout(issue)));
        mContent.addView(newRow(R.drawable.claudedroid_ic_github, getString(R.string.claudedroid_issues_web), null, () -> {
            try {
                startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(issue.url)));
            } catch (ActivityNotFoundException e) {
                Toast.makeText(this, issue.url, Toast.LENGTH_LONG).show();
            }
        }));

        mContent.addView(newHeader(getString(R.string.claudedroid_issues_comments) + (detail.comments.isEmpty() ? "" : " · " + detail.comments.size())));
        for (ClaudedroidIssues.Comment comment : detail.comments) {
            TextView who = newNote(comment.author + " · " + when(comment.time));
            who.setTextSize(12);
            who.setPadding(dp(20), dp(10), dp(20), 0);
            mContent.addView(who);
            mContent.addView(newMarkdown(comment.body));
        }
        mContent.addView(newRow(R.drawable.claudedroid_ic_edit, getString(R.string.claudedroid_issues_comment), null, () -> askComment(issue)));
    }

    private TextView newMarkdown(String text) {
        TextView view = ClaudedroidViews.newText(this, 15, R.attr.cdText);
        view.setPadding(dp(20), dp(6), dp(20), dp(8));
        view.setLinkTextColor(ClaudedroidTheme.accent(this));
        // GitHub's templates have comments for who writes them.
        mMarkwon.setMarkdown(view, text.replaceAll("(?s)<!--.*?-->", "").trim());
        return view;
    }

    // ---------------------------------------------------------------- dialogs

    private void checkout(ClaudedroidIssues.Issue issue) {
        if (ClaudedroidChat.isBusyIn(mProject.id)) {
            Toast.makeText(this, R.string.claudedroid_chat_busy, Toast.LENGTH_LONG).show();
            return;
        }
        run(onResult -> ClaudedroidIssues.checkout(this, mDirectory, issue.number, onResult), output ->
            Toast.makeText(this, getString(R.string.claudedroid_issues_checked_out, issue.branch), Toast.LENGTH_LONG).show());
    }

    private void askComment(ClaudedroidIssues.Issue issue) {
        EditText text = newInput(R.string.claudedroid_issues_comment_hint, "", 4);
        ask(R.string.claudedroid_issues_comment, null, R.string.claudedroid_issues_send, () -> {
            String comment = text.getText().toString().trim();
            if (comment.isEmpty()) return false;
            run(onResult -> ClaudedroidIssues.comment(this, mDirectory, issue.pull, issue.number, comment, onResult), output -> {
                mWriting.dismiss();
                read(issue.pull, issue.number);
            });
            return true;
        }, text);
    }

    private void askIssue() {
        EditText title = newInput(R.string.claudedroid_issues_title, "", 1), body = newInput(R.string.claudedroid_issues_body, "", 5);
        ask(R.string.claudedroid_issues_new_issue, getString(R.string.claudedroid_issues_public), R.string.claudedroid_project_create, () -> {
            String name = title.getText().toString().trim();
            if (name.isEmpty()) return false;
            run(onResult -> ClaudedroidIssues.newIssue(this, mDirectory, name, body.getText().toString().trim(), onResult), output -> made(false, output));
            return true;
        }, title, body);
    }

    /** A pull request comes from a branch: it says so when there is nothing to propose. */
    private void askPull() {
        if (mRunning) return;
        setRunning(true);
        ClaudedroidGit.read(this, mDirectory, state -> {
            if (isDestroyed()) return;
            setRunning(false);
            if (state.branch == null || state.branch.equals("main") || state.branch.equals("master") || state.commits.isEmpty()) {
                new AlertDialog.Builder(this).setTitle(R.string.claudedroid_issues_new_pull).setMessage(R.string.claudedroid_issues_needs_branch)
                    .setPositiveButton(R.string.claudedroid_close, null).show();
                return;
            }
            EditText title = newInput(R.string.claudedroid_issues_title, state.commits.get(0).subject, 1), body = newInput(R.string.claudedroid_issues_body, "", 5);
            CheckBox draft = new CheckBox(this);
            draft.setText(R.string.claudedroid_issues_as_draft);
            String message = getString(R.string.claudedroid_issues_pull_text, state.branch) + (state.changes.isEmpty() ? ""
                : "\n\n" + getString(R.string.claudedroid_issues_uncommitted));
            ask(R.string.claudedroid_issues_new_pull, message, R.string.claudedroid_project_create, () -> {
                String name = title.getText().toString().trim();
                if (name.isEmpty()) return false;
                run(onResult -> ClaudedroidIssues.newPull(this, mDirectory, state, name, body.getText().toString().trim(), draft.isChecked(), onResult),
                    output -> made(true, output));
                return true;
            }, title, body, draft);
        });
    }

    /** The new one opens. */
    private void made(boolean pull, String output) {
        mWriting.dismiss();
        Toast.makeText(this, R.string.claudedroid_issues_made, Toast.LENGTH_SHORT).show();
        int number = ClaudedroidIssues.madeNumber(output);
        mPulls = pull;
        mOpen = true;
        load();
        if (number == 0) return;
        mProgress.post(new Runnable() { // one command at a time: after the list
            @Override public void run() {
                if (isDestroyed()) return;
                if (mRunning) mProgress.postDelayed(this, 200);
                else read(pull, number);
            }
        });
    }

    /** Returns false when something is missing. The window stays until it is sent: without a connection nothing written is lost. */
    private interface Send {
        boolean send();
    }

    private void ask(int title, @Nullable String message, int button, Send send, TextView... fields) {
        LinearLayout form = new LinearLayout(this);
        form.setOrientation(LinearLayout.VERTICAL);
        form.setPadding(dp(20), dp(4), dp(20), 0);
        for (TextView field : fields) form.addView(field, ClaudedroidViews.matchWidth());
        ScrollView scroll = new ScrollView(this);
        scroll.addView(form);
        AlertDialog dialog = new AlertDialog.Builder(this).setTitle(title).setMessage(message).setView(scroll)
            .setPositiveButton(button, null)
            .setNegativeButton(R.string.claudedroid_chat_cancel, null).create();
        dialog.setCanceledOnTouchOutside(false); // a tap outside would lose what is written
        dialog.setOnShowListener(d -> dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            if (!send.send()) fields[0].setError(getString(R.string.claudedroid_skills_empty));
        }));
        mWriting = dialog;
        dialog.show();
        setRunning(mRunning); // a command can be going on
    }

    private EditText newInput(int hint, String text, int lines) {
        EditText input = new EditText(this);
        input.setHint(hint);
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES | (lines == 1 ? 0 : InputType.TYPE_TEXT_FLAG_MULTI_LINE));
        input.setMinLines(lines);
        input.setMaxLines(lines == 1 ? 1 : 10);
        input.setGravity(android.view.Gravity.TOP | android.view.Gravity.START);
        input.setText(text);
        input.setSelection(text.length());
        return input;
    }
}
