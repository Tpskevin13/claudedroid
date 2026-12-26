package com.termux.app;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.os.Bundle;
import android.text.InputType;
import android.text.format.DateUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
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
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Claudedroid: Git without the terminal (session panel > Git): the changed files with their
 * differences, commit, push, pull, the branches and the history of a project. The commands are in
 * {@link ClaudedroidGit}.
 */
public final class ClaudedroidGitActivity extends ClaudedroidScreen {

    private static final String EXTRA_PROJECT = "project";
    /** More changed files than these are not listed (they are committed all the same). */
    private static final int MAX_FILES = 200;

    private ClaudedroidProjects.Project mProject;
    private File mDirectory;
    private LinearLayout mContent;
    private ProgressBar mProgress;
    private EditText mMessage;
    @Nullable private ClaudedroidGit.State mState;
    /** The files that stay out of the next commit: the user took their mark off. */
    private final Set<String> mLeftOut = new HashSet<>();
    /** A command at a time. */
    private boolean mRunning;

    static void open(Context context, ClaudedroidProjects.Project project) {
        context.startActivity(new Intent(context, ClaudedroidGitActivity.class).putExtra(EXTRA_PROJECT, project.id));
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
        LinearLayout root = createScreen(mProject.name);
        addButton(R.drawable.claudedroid_ic_refresh, R.string.claudedroid_git_fetch, this::fetch);

        mProgress = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        mProgress.setIndeterminate(true);
        mProgress.setIndeterminateTintList(ColorStateList.valueOf(ClaudedroidTheme.accent(this)));
        mProgress.setVisibility(View.INVISIBLE);
        root.addView(mProgress, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(6)));

        mContent = new LinearLayout(this);
        mContent.setOrientation(LinearLayout.VERTICAL);
        mContent.setPadding(0, 0, 0, dp(24));
        ScrollView scroll = new ScrollView(this);
        scroll.addView(mContent);
        root.addView(scroll, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));

        mMessage = new EditText(this);
        mMessage.setHint(R.string.claudedroid_git_message);
        mMessage.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        mMessage.setMaxLines(6);
        mMessage.setTextSize(15);
        mMessage.setTextColor(ClaudedroidTheme.color(this, R.attr.cdText));
        mMessage.setHintTextColor(ClaudedroidTheme.color(this, R.attr.cdTextSecondary));
        mMessage.setBackgroundResource(R.drawable.claudedroid_input);
        mMessage.setPadding(dp(18), dp(12), dp(18), dp(12));
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (mProject != null) refresh();
    }

    // ---------------------------------------------------------------- commands

    private void refresh() {
        if (mRunning) return;
        if (!ClaudedroidGit.isInstalled() || !ClaudedroidGit.isRepository(mDirectory)) {
            mState = null;
            fill();
            return;
        }
        setRunning(true);
        ClaudedroidGit.read(this, mDirectory, state -> {
            if (isDestroyed()) return;
            setRunning(false);
            mState = state;
            fill();
        });
    }

    private void setRunning(boolean running) {
        mRunning = running;
        mProgress.setVisibility(running ? View.VISIBLE : View.INVISIBLE);
    }

    /** One command, waiting for its answer. */
    private interface Command {
        void run(ClaudedroidGit.OnResult onResult);
    }

    /** Runs a command and shows how it went. @param done what to say when it worked, or 0 */
    private void run(Command command, int done, Runnable onDone) {
        if (mRunning) return;
        setRunning(true);
        command.run(result -> {
            if (isDestroyed()) return;
            setRunning(false);
            if (result.ok) {
                if (done != 0) Toast.makeText(this, done, Toast.LENGTH_SHORT).show();
                onDone.run();
            } else if (result.isNameless()) {
                askIdentity(() -> run(command, done, onDone));
                return;
            } else if (result.isSignIn()) {
                askSignIn(() -> run(command, done, onDone));
            } else if (result.isBehind()) {
                askPull();
            } else if (!result.output.contains("CONFLICT")) { // the conflicts are shown with the files
                showError(result.output);
            }
            refresh();
        });
    }

    /** What changes the files waits for Claude to end, if it is working on them. */
    private boolean isClaudeWorking() {
        ClaudedroidChat chat = ClaudedroidChat.get(this);
        if (!chat.isBusy() || !chat.getProject().id.equals(mProject.id)) return false;
        Toast.makeText(this, R.string.claudedroid_chat_busy, Toast.LENGTH_LONG).show();
        return true;
    }

    private void fetch() {
        if (mState == null || mState.remotes.isEmpty()) refresh();
        else run(onResult -> ClaudedroidGit.fetch(this, mDirectory, onResult), 0, () -> {});
    }

    private void pull() {
        ClaudedroidGit.State state = mState;
        if (state != null && !isClaudeWorking()) run(onResult -> ClaudedroidGit.pull(this, mDirectory, state, onResult), R.string.claudedroid_git_pulled, () -> {});
    }

    private void push() {
        ClaudedroidGit.State state = mState;
        if (state != null) run(onResult -> ClaudedroidGit.push(this, mDirectory, state, onResult), R.string.claudedroid_git_pushed, () -> {});
    }

    private void commit(boolean push) {
        String message = mMessage.getText().toString().trim();
        List<ClaudedroidGit.Change> changes = new ArrayList<>();
        for (ClaudedroidGit.Change change : mState.changes) if (!mLeftOut.contains(change.path)) changes.add(change);
        if (message.isEmpty() || changes.isEmpty()) {
            Toast.makeText(this, message.isEmpty() ? R.string.claudedroid_git_no_message : R.string.claudedroid_git_no_files, Toast.LENGTH_SHORT).show();
            if (message.isEmpty()) mMessage.requestFocus();
            return;
        }
        boolean all = changes.size() == mState.changes.size();
        ClaudedroidGit.State state = mState;
        run(onResult -> ClaudedroidGit.commit(this, mDirectory, message, all ? null : changes, onResult),
            push ? 0 : R.string.claudedroid_git_committed, () -> {
                mMessage.setText("");
                mLeftOut.clear();
                if (push) run(onResult -> ClaudedroidGit.push(this, mDirectory, state, onResult), R.string.claudedroid_git_pushed, () -> {});
            });
    }

    // ---------------------------------------------------------------- what is shown

    private void fill() {
        mContent.removeAllViews();
        ClaudedroidGit.State state = mState;
        if (state == null) {
            setTitles(mProject.name, null);
            boolean missing = !ClaudedroidGit.isInstalled();
            addNote(getString(missing ? R.string.claudedroid_git_missing : R.string.claudedroid_git_none));
            LinearLayout buttons = addButtons();
            if (missing) addMain(buttons, getString(R.string.claudedroid_git_install), this::install);
            else addMain(buttons, getString(R.string.claudedroid_git_create), () ->
                run(onResult -> ClaudedroidGit.init(this, mDirectory, onResult), 0, () -> {}));
            return;
        }
        setTitles(mProject.name, ClaudedroidToolText.shortenPath(mDirectory.getAbsolutePath()));
        addBranch(state);
        if (state.hasConflicts()) addConflicts();
        addChanges(state);
        addHistory(state);
    }

    private void addBranch(ClaudedroidGit.State state) {
        String branch = state.branch != null ? state.branch
            : getString(R.string.claudedroid_git_detached, state.commits.isEmpty() ? "?" : state.commits.get(0).hash);
        List<String> text = new ArrayList<>();
        if (state.ahead > 0) text.add(getResources().getQuantityString(R.plurals.claudedroid_git_ahead, state.ahead, state.ahead));
        if (state.behind > 0) text.add(getResources().getQuantityString(R.plurals.claudedroid_git_behind, state.behind, state.behind));
        if (text.isEmpty()) text.add(state.upstream != null ? getString(R.string.claudedroid_git_up_to_date, state.upstream)
            : getString(R.string.claudedroid_git_only_here));
        LinearLayout row = newRow(R.drawable.claudedroid_ic_branch, branch, String.join(" · ", text), this::chooseBranch);
        row.addView(chevron());
        mContent.addView(row);

        LinearLayout buttons = addButtons();
        if (state.upstream != null)
            addChip(buttons, R.drawable.claudedroid_ic_down, state.behind > 0 ? getString(R.string.claudedroid_git_pull) + " " + state.behind
                : getString(R.string.claudedroid_git_pull), this::pull);
        if (state.remotes.isEmpty()) {
            if (!state.commits.isEmpty()) addChip(buttons, R.drawable.claudedroid_ic_github, getString(R.string.claudedroid_git_publish), this::publish);
        } else if (state.branch != null && !state.commits.isEmpty()) {
            addChip(buttons, R.drawable.claudedroid_ic_up, state.ahead > 0 ? getString(R.string.claudedroid_git_push) + " " + state.ahead
                : getString(R.string.claudedroid_git_push), this::push);
        }
    }

    private void addConflicts() {
        TextView note = addNote(getString(R.string.claudedroid_git_conflicts));
        note.setTextColor(ClaudedroidTheme.color(this, R.attr.cdError));
        addMain(addButtons(), getString(R.string.claudedroid_git_ask_claude), () -> {
            ClaudedroidChatActivity.ask(this, getString(R.string.claudedroid_git_ask_claude_message));
            finish();
        });
    }

    private void addChanges(ClaudedroidGit.State state) {
        int count = state.changes.size();
        mContent.addView(newHeader(count == 0 ? getString(R.string.claudedroid_git_changes) : getString(R.string.claudedroid_git_changes) + " · " + count));
        if (count == 0) {
            addNote(getString(R.string.claudedroid_git_clean));
            return;
        }
        if (mMessage.getParent() != null) ((ViewGroup) mMessage.getParent()).removeView(mMessage);
        LinearLayout.LayoutParams message = ClaudedroidViews.matchWidth();
        message.setMargins(dp(16), dp(4), dp(16), 0);
        mContent.addView(mMessage, message);
        LinearLayout buttons = addButtons();
        addMain(buttons, getString(R.string.claudedroid_git_commit), () -> commit(false));
        if (!state.remotes.isEmpty() && state.branch != null)
            addChip(buttons, R.drawable.claudedroid_ic_up, getString(R.string.claudedroid_git_commit_push), () -> commit(true));
        for (int i = 0; i < Math.min(count, MAX_FILES); i++) mContent.addView(fileRow(state.changes.get(i)));
        if (count > MAX_FILES) addNote(getString(R.string.claudedroid_git_more_files, count - MAX_FILES));
    }

    private View fileRow(ClaudedroidGit.Change change) {
        String path = change.path.endsWith("/") ? change.path.substring(0, change.path.length() - 1) : change.path;
        int slash = path.lastIndexOf('/');
        String name = path.substring(slash + 1) + (change.path.endsWith("/") ? "/" : "");
        String folder = change.from != null ? change.from + " →" : slash > 0 ? path.substring(0, slash) : null;
        LinearLayout row = newRow(0, name, folder, () -> showDiff(change));
        row.setPadding(dp(12), dp(4), dp(20), dp(4));
        row.setMinimumHeight(dp(44));
        CheckBox mark = new CheckBox(this);
        mark.setButtonTintList(ColorStateList.valueOf(ClaudedroidTheme.accent(this)));
        mark.setChecked(!mLeftOut.contains(change.path));
        mark.setContentDescription(getString(R.string.claudedroid_git_include, change.path));
        mark.setOnCheckedChangeListener((view, checked) -> {
            if (checked) mLeftOut.remove(change.path);
            else mLeftOut.add(change.path);
        });
        row.addView(mark, 0, new LinearLayout.LayoutParams(dp(44), dp(44)));
        TextView kind = ClaudedroidViews.newText(this, 13, R.attr.cdTextSecondary);
        kind.setText(kindName(change.kind));
        kind.setTextColor(change.kind == ClaudedroidGit.Change.NEW || change.kind == ClaudedroidGit.Change.ADDED ? ClaudedroidToolDetail.added(this)
            : change.kind == ClaudedroidGit.Change.DELETED || change.kind == ClaudedroidGit.Change.CONFLICT ? ClaudedroidToolDetail.removed(this)
            : ClaudedroidTheme.accent(this));
        row.addView(kind);
        return row;
    }

    private int kindName(char kind) {
        switch (kind) {
            case ClaudedroidGit.Change.NEW:
            case ClaudedroidGit.Change.ADDED: return R.string.claudedroid_git_kind_new;
            case ClaudedroidGit.Change.DELETED: return R.string.claudedroid_git_kind_deleted;
            case ClaudedroidGit.Change.RENAMED: return R.string.claudedroid_git_kind_renamed;
            case ClaudedroidGit.Change.CONFLICT: return R.string.claudedroid_git_kind_conflict;
            default: return R.string.claudedroid_git_kind_modified;
        }
    }

    private void addHistory(ClaudedroidGit.State state) {
        mContent.addView(newHeader(getString(R.string.claudedroid_git_history)));
        if (state.commits.isEmpty()) addNote(getString(R.string.claudedroid_git_no_commits));
        for (int i = 0; i < state.commits.size(); i++) {
            ClaudedroidGit.Commit commit = state.commits.get(i);
            CharSequence when = DateUtils.getRelativeTimeSpanString(commit.time, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS);
            boolean here = i < state.ahead; // not pushed yet
            mContent.addView(newRow(0, commit.subject, (here ? "↑ " : "") + commit.hash + " · " + commit.author + " · " + when, () -> {
                if (mRunning) return;
                setRunning(true);
                ClaudedroidGit.show(this, mDirectory, commit, result -> {
                    if (isDestroyed()) return;
                    setRunning(false);
                    ClaudedroidToolDetail.diff(this, commit.subject, result.output).show();
                });
            }));
        }
    }

    // ---------------------------------------------------------------- dialogs

    private void showDiff(ClaudedroidGit.Change change) {
        if (mRunning) return;
        setRunning(true);
        ClaudedroidGit.diff(this, mDirectory, change, result -> {
            if (isDestroyed()) return;
            setRunning(false);
            AlertDialog.Builder dialog = ClaudedroidToolDetail.diff(this, change.path, result.output)
                .setNegativeButton(R.string.claudedroid_git_discard, (d, w) -> confirmDiscard(change));
            File file = new File(mDirectory, change.path);
            if (file.isFile()) dialog.setNeutralButton(R.string.claudedroid_files_open, (d, w) -> ClaudedroidFiles.openAny(this, file));
            dialog.show();
        });
    }

    private void confirmDiscard(ClaudedroidGit.Change change) {
        if (isClaudeWorking()) return;
        new AlertDialog.Builder(this)
            .setMessage(getString(R.string.claudedroid_git_discard_confirm, change.path))
            .setPositiveButton(R.string.claudedroid_git_discard, (d, w) ->
                run(onResult -> ClaudedroidGit.discard(this, mDirectory, change, onResult), 0, () -> mLeftOut.remove(change.path)))
            .setNegativeButton(R.string.claudedroid_chat_cancel, null)
            .show();
    }

    private void chooseBranch() {
        ClaudedroidGit.State state = mState;
        if (state == null) return;
        ClaudedroidSheet sheet = new ClaudedroidSheet(this, getString(R.string.claudedroid_git_branches));
        sheet.action(getString(R.string.claudedroid_git_new_branch), this::askBranch).icon(R.drawable.claudedroid_ic_plus);
        for (String branch : state.branches)
            sheet.option(branch, null, branch.equals(state.branch), () -> switchTo(branch, false));
        boolean first = true;
        for (String branch : state.remoteBranches) {
            if (state.branches.contains(branch.substring(branch.indexOf('/') + 1))) continue; // it is here already
            if (first) sheet.note(getString(R.string.claudedroid_git_remote_branches));
            first = false;
            sheet.option(branch, null, false, () -> switchTo(branch, true)).icon(R.drawable.claudedroid_ic_cloud, R.attr.cdTextSecondary);
        }
        sheet.show();
    }

    private void switchTo(String branch, boolean remote) {
        if (branch.equals(mState.branch) || isClaudeWorking()) return;
        run(onResult -> ClaudedroidGit.switchTo(this, mDirectory, branch, remote, onResult), 0, () -> {});
    }

    private void askBranch() {
        EditText name = newInput(R.string.claudedroid_git_branch_name, "");
        new AlertDialog.Builder(this)
            .setTitle(R.string.claudedroid_git_new_branch)
            .setMessage(R.string.claudedroid_git_new_branch_text)
            .setView(form(name))
            .setPositiveButton(R.string.claudedroid_project_create, (d, w) -> {
                String branch = name.getText().toString().trim().replaceAll("\\s+", "-");
                if (!branch.isEmpty() && !isClaudeWorking())
                    run(onResult -> ClaudedroidGit.createBranch(this, mDirectory, branch, onResult), 0, () -> {});
            })
            .setNegativeButton(R.string.claudedroid_chat_cancel, null)
            .show();
    }

    private void askIdentity(Runnable onDone) {
        EditText name = newInput(R.string.claudedroid_git_who_name, ""), email = newInput(R.string.claudedroid_git_who_email, "");
        email.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS);
        new AlertDialog.Builder(this)
            .setTitle(R.string.claudedroid_git_who)
            .setMessage(R.string.claudedroid_git_who_text)
            .setView(form(name, email))
            .setPositiveButton(R.string.claudedroid_git_commit, (d, w) -> {
                String who = name.getText().toString().trim(), where = email.getText().toString().trim();
                if (!who.isEmpty() && !where.isEmpty())
                    run(onResult -> ClaudedroidGit.setIdentity(this, mDirectory, who, where, onResult), 0, onDone);
            })
            .setNegativeButton(R.string.claudedroid_chat_cancel, null)
            .show();
    }

    private void askSignIn(Runnable onDone) {
        new AlertDialog.Builder(this)
            .setTitle(R.string.claudedroid_git_sign_in)
            .setMessage(R.string.claudedroid_git_sign_in_text)
            .setPositiveButton(R.string.claudedroid_git_sign_in, (d, w) -> ClaudedroidGitHub.login(this, () -> {
                if (!isDestroyed() && ClaudedroidGitHub.user() != null) onDone.run();
            }))
            .setNegativeButton(R.string.claudedroid_chat_cancel, null)
            .show();
    }

    private void askPull() {
        new AlertDialog.Builder(this)
            .setMessage(R.string.claudedroid_git_pull_first)
            .setPositiveButton(R.string.claudedroid_git_pull, (d, w) -> pull())
            .setNegativeButton(R.string.claudedroid_chat_cancel, null)
            .show();
    }

    private void publish() {
        String user = ClaudedroidGitHub.user();
        if (user == null) {
            askSignIn(this::publish);
            return;
        }
        EditText name = newInput(R.string.claudedroid_project_name_hint, ClaudedroidProjects.slug(mProject.name));
        new AlertDialog.Builder(this)
            .setTitle(R.string.claudedroid_git_publish)
            .setMessage(getString(R.string.claudedroid_git_publish_text, user))
            .setView(form(name))
            .setPositiveButton(R.string.claudedroid_project_create, (d, w) -> {
                String repository = ClaudedroidProjects.slug(name.getText().toString());
                run(onResult -> ClaudedroidGit.publish(this, mDirectory, repository, onResult), R.string.claudedroid_git_published, () -> {});
            })
            .setNegativeButton(R.string.claudedroid_chat_cancel, null)
            .show();
    }

    private void showError(String output) {
        new AlertDialog.Builder(this)
            .setTitle(R.string.claudedroid_git_failed)
            .setMessage(output.trim().isEmpty() ? "?" : ClaudedroidToolText.shortenPath(output.trim()))
            .setPositiveButton(R.string.claudedroid_close, null)
            .setNeutralButton(R.string.claudedroid_git_ask_error, (d, w) -> {
                ClaudedroidChatActivity.ask(this, getString(R.string.claudedroid_git_ask_error_message) + "\n\n" + output.trim());
                finish();
            })
            .show();
    }

    private void install() {
        if (mRunning) return;
        setRunning(true);
        TextView log = addNote(getString(R.string.claudedroid_git_installing));
        List<ClaudedroidTools.Tool> git = new ArrayList<>();
        for (ClaudedroidTools.Tool tool : ClaudedroidTools.TOOLS) if ("git".equals(tool.binary)) git.add(tool);
        ClaudedroidTools.install(this, git, new ClaudedroidTools.Listener() {
            @Override public void onLine(String line) { log.setText(line); }
            @Override public void onFinished(boolean success) {
                if (isDestroyed()) return;
                setRunning(false);
                if (!success) Toast.makeText(ClaudedroidGitActivity.this, R.string.claudedroid_git_install_failed, Toast.LENGTH_LONG).show();
                refresh();
            }
        });
    }

    // ---------------------------------------------------------------- pieces

    private TextView addNote(CharSequence text) {
        TextView note = ClaudedroidViews.newText(this, 14, R.attr.cdTextSecondary);
        note.setText(text);
        note.setPadding(dp(20), dp(6), dp(20), dp(6));
        mContent.addView(note);
        return note;
    }

    private LinearLayout addButtons() {
        LinearLayout buttons = new LinearLayout(this);
        buttons.setGravity(Gravity.CENTER_VERTICAL);
        buttons.setPadding(dp(16), dp(8), dp(16), dp(6));
        mContent.addView(buttons);
        return buttons;
    }

    private void addMain(LinearLayout buttons, String text, Runnable action) {
        Button button = ClaudedroidViews.newButton(this, 0, R.attr.cdText);
        button.setText(text);
        button.setTextColor(0xFFFFFFFF);
        button.setBackgroundResource(R.drawable.claudedroid_lock_button);
        button.setMinHeight(0);
        button.setMinimumHeight(0);
        button.setPadding(dp(20), 0, dp(20), 0);
        button.setOnClickListener(v -> action.run());
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(40));
        params.setMarginEnd(dp(8));
        buttons.addView(button, params);
    }

    private void addChip(LinearLayout buttons, int icon, String text, Runnable action) {
        TextView chip = ClaudedroidViews.newText(this, 14, R.attr.cdText);
        chip.setText(text);
        chip.setGravity(Gravity.CENTER);
        chip.setCompoundDrawablesRelative(ClaudedroidViews.small(this, icon, R.attr.cdText), null, null, null);
        chip.setCompoundDrawablePadding(dp(6));
        chip.setBackgroundResource(R.drawable.claudedroid_chip_outline);
        chip.setPadding(dp(14), 0, dp(16), 0);
        chip.setOnClickListener(v -> action.run());
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(40));
        params.setMarginEnd(dp(8));
        buttons.addView(chip, params);
    }

    private View chevron() {
        TextView arrow = new TextView(this);
        ClaudedroidViews.chevron(arrow, R.attr.cdTextSecondary);
        return arrow;
    }

    private EditText newInput(int hint, String text) {
        EditText input = new EditText(this);
        input.setHint(hint);
        input.setSingleLine(true);
        input.setText(text);
        input.setSelection(text.length());
        return input;
    }

    private View form(EditText... inputs) {
        LinearLayout form = new LinearLayout(this);
        form.setOrientation(LinearLayout.VERTICAL);
        form.setPadding(dp(20), 0, dp(20), 0);
        for (EditText input : inputs) form.addView(input, ClaudedroidViews.matchWidth());
        return form;
    }
}
