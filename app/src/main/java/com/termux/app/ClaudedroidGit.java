package com.termux.app;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;

import androidx.annotation.Nullable;

import com.termux.shared.termux.TermuxConstants;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Claudedroid: Git in a project's folder, for its screen ({@link ClaudedroidGitActivity}). The
 * commands run in the background, one shell each, and answer on the main thread.
 */
final class ClaudedroidGit {

    /**
     * How the app calls Git: in any folder (shared storage belongs to another user), without
     * questions nobody can answer, and with the paths as they are.
     */
    private static final String GIT = "export GIT_TERMINAL_PROMPT=0 GIT_EDITOR=true GIT_PAGER=cat LC_ALL=C.UTF-8 "
        + "GIT_OPTIONAL_LOCKS=0 " // looking at the changes never gets in the way of a commit Claude is making
        + "GIT_CONFIG_COUNT=1 GIT_CONFIG_KEY_0=safe.directory GIT_CONFIG_VALUE_0='*'; " // not -c: it is for the git that gh runs too
        + "git() { command git -c core.quotePath=false -c color.ui=false --literal-pathspecs \"$@\"; }; ";
    /** More output than this is not kept (the diff of a huge file). */
    private static final int MAX_OUTPUT = 2_000_000;
    private static final int MAX_COMMITS = 40;

    private static final Handler sHandler = new Handler(Looper.getMainLooper());

    private ClaudedroidGit() {}

    static final class Result {
        final boolean ok;
        /** What it said, errors too. */
        final String output;

        Result(boolean ok, String output) {
            this.ok = ok;
            this.output = output;
        }

        /** The remote did not let it in: nobody signed in, or without permission there. */
        boolean isSignIn() {
            // gh names "gh auth login" too when the remote is GitLab or another place.
            return !ok && !output.contains("known GitHub host") && (output.contains("could not read Username") || output.contains("Authentication failed")
                || output.contains("terminal prompts disabled") || output.contains("gh auth login")
                || output.contains("gh: command not found"));
        }

        /** The remote has commits that are not here: they have to be brought first. */
        boolean isBehind() {
            return !ok && output.contains("[rejected]") && (output.contains("fetch first") || output.contains("non-fast-forward"));
        }

        /** Git does not know who makes the commit. */
        boolean isNameless() {
            return !ok && (output.contains("Please tell me who you are") || output.contains("unable to auto-detect email address"));
        }
    }

    interface OnResult {
        void onResult(Result result);
    }

    static final class Change {
        static final char MODIFIED = 'M', ADDED = 'A', DELETED = 'D', RENAMED = 'R', NEW = '?', CONFLICT = 'U';

        final char kind;
        /** From the project's folder; a new folder ends with "/". */
        final String path;
        /** RENAMED: its path before. */
        @Nullable final String from;
        /** The index already has it as it is now ("git add" does not find a file deleted there). */
        final boolean staged;

        Change(char kind, String path, @Nullable String from, boolean staged) {
            this.kind = kind;
            this.path = path;
            this.from = from;
            this.staged = staged;
        }
    }

    static final class Commit {
        final String hash, subject, author;
        final long time;

        Commit(String hash, String subject, String author, long time) {
            this.hash = hash;
            this.subject = subject;
            this.author = author;
            this.time = time;
        }
    }

    static final class State {
        /** Null: on a commit, not on a branch. */
        @Nullable String branch;
        /** The branch of the remote it goes with ("origin/main"), or null. */
        @Nullable String upstream;
        /** Commits only here, and only there (as of the last time it was asked). */
        int ahead, behind;
        final List<Change> changes = new ArrayList<>();
        final List<Commit> commits = new ArrayList<>();
        final List<String> branches = new ArrayList<>(), remoteBranches = new ArrayList<>(), remotes = new ArrayList<>();

        boolean hasConflicts() {
            for (Change change : changes) if (change.kind == Change.CONFLICT) return true;
            return false;
        }
    }

    interface OnState {
        void onState(State state);
    }

    static boolean isInstalled() {
        return new File(TermuxConstants.TERMUX_BIN_PREFIX_DIR_PATH, "git").exists();
    }

    static boolean isRepository(File directory) {
        return new File(directory, ".git").exists(); // a file, in a worktree
    }

    // ---------------------------------------------------------------- what there is

    static void read(Context context, File directory, OnState onState) {
        run(context, directory, result -> onState.onState(parse(result.output)),
            "{ git status --porcelain=v1 -b -z; printf '\\036'; git log -n " + MAX_COMMITS + " --pretty=format:'%h%x1f%s%x1f%an%x1f%at%x1d'; printf '\\036';"
                + " git for-each-ref --sort=-committerdate --format='%(refname)' refs/heads refs/remotes; printf '\\036'; git remote; } 2>/dev/null");
    }

    private static final Pattern BRANCH = Pattern.compile("(.+?)(?:\\.\\.\\.(\\S+))?(?: \\[(.*)\\])?");
    private static final Pattern AHEAD = Pattern.compile("ahead (\\d+)"), BEHIND = Pattern.compile("behind (\\d+)");

    /** The output of {@link #read}: status, commits, branches and remotes. */
    static State parse(String output) {
        State state = new State();
        String[] parts = output.split("\u001e", -1);
        String[] entries = parts[0].split("\0");
        for (int i = 0; i < entries.length; i++) {
            String entry = entries[i];
            if (entry.startsWith("## ")) {
                branch(state, entry.substring(3));
                continue;
            }
            if (entry.length() < 4) continue;
            char index = entry.charAt(0), file = entry.charAt(1);
            boolean moved = index == 'R' || index == 'C' || file == 'R' || file == 'C'; // the path before comes after
            String from = moved && i + 1 < entries.length ? entries[++i] : null;
            char kind = kind(index, file);
            state.changes.add(new Change(kind, entry.substring(3), kind == Change.RENAMED ? from : null, file == ' '));
        }
        if (parts.length < 4) return state;
        for (String commit : parts[1].split("\u001d")) {
            String[] fields = commit.trim().split("\u001f", -1);
            if (fields.length == 4) state.commits.add(new Commit(fields[0], fields[1], fields[2], seconds(fields[3])));
        }
        for (String ref : parts[2].trim().split("\n")) {
            if (ref.startsWith("refs/heads/")) state.branches.add(ref.substring("refs/heads/".length()));
            else if (ref.startsWith("refs/remotes/") && !ref.endsWith("/HEAD")) state.remoteBranches.add(ref.substring("refs/remotes/".length()));
        }
        for (String remote : parts[3].trim().split("\n")) if (!remote.trim().isEmpty()) state.remotes.add(remote.trim());
        return state;
    }

    private static long seconds(String value) {
        try {
            return Long.parseLong(value.trim()) * 1000;
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    private static char kind(char index, char file) {
        if (index == '?') return Change.NEW;
        if (index == 'U' || file == 'U' || index == 'A' && file == 'A' || index == 'D' && file == 'D') return Change.CONFLICT;
        if (index == 'R' || file == 'R') return Change.RENAMED;
        if (index == 'A' || index == 'C') return Change.ADDED;
        return index == 'D' || file == 'D' ? Change.DELETED : Change.MODIFIED;
    }

    /** "main...origin/main [ahead 1, behind 2]", "No commits yet on main", "HEAD (no branch)". */
    private static void branch(State state, String line) {
        if (line.startsWith("HEAD (no branch)")) return;
        for (String start : new String[]{"No commits yet on ", "Initial commit on "}) if (line.startsWith(start)) line = line.substring(start.length());
        Matcher branch = BRANCH.matcher(line);
        if (!branch.matches()) return;
        state.branch = branch.group(1);
        String distance = branch.group(3);
        if ("gone".equals(distance)) return; // the remote's was deleted
        state.upstream = branch.group(2);
        Matcher ahead = AHEAD.matcher(distance == null ? "" : distance), behind = BEHIND.matcher(distance == null ? "" : distance);
        if (ahead.find()) state.ahead = Integer.parseInt(ahead.group(1));
        if (behind.find()) state.behind = Integer.parseInt(behind.group(1));
    }

    // ---------------------------------------------------------------- commands

    static void init(Context context, File directory, OnResult onResult) {
        run(context, directory, onResult, "git init -b main 2>&1 || git init");
    }

    /** What changed in a file since the last commit, as a diff. The files of a new folder, by name. */
    static void diff(Context context, File directory, Change change, OnResult onResult) {
        String script = change.kind != Change.NEW
            ? "if git rev-parse -q --verify HEAD >/dev/null; then git diff -M HEAD -- \"$@\"; else git diff --cached -- \"$@\"; fi"
            : change.path.endsWith("/") ? "git ls-files --others --exclude-standard -- \"$1\" | sed 's/^/+ /'"
            : "git diff --no-index -- /dev/null \"$1\"; [ $? -le 1 ]"; // 1: they are different
        run(context, directory, onResult, script, paths(change));
    }

    static void show(Context context, File directory, Commit commit, OnResult onResult) {
        run(context, directory, onResult, "git show --stat --patch --format='%H%n%an, %ad%n%n%B' --date=short \"$1\"", commit.hash);
    }

    /**
     * Before anything is added: a commit that fails because Git does not know who makes it would leave
     * the files added, and it could not be repeated the same (a deleted file is not found again).
     */
    private static final String KNOWN = "git var GIT_AUTHOR_IDENT >/dev/null && git var GIT_COMMITTER_IDENT >/dev/null && ";
    /** $1: the message, $2: how many of the paths after it have to be added first. Git does not commit a part of a merge. */
    static final String COMMIT_SOME = "message=$1; count=$2; shift 2; " + KNOWN
        + "{ [ $count -eq 0 ] || git add -A -- \"${@:1:$count}\"; } && if git rev-parse -q --verify MERGE_HEAD >/dev/null; "
        + "then git commit -m \"$message\"; else git commit -m \"$message\" -- \"$@\"; fi";

    /** @param changes what goes in it, or null for everything */
    static void commit(Context context, File directory, String message, @Nullable List<Change> changes, OnResult onResult) {
        if (changes == null) {
            run(context, directory, onResult, KNOWN + "git add -A && git commit -m \"$1\"", message);
            return;
        }
        List<String> add = new ArrayList<>(), rest = new ArrayList<>();
        for (Change change : changes) {
            (change.staged ? rest : add).add(change.path);
            if (change.from != null) rest.add(change.from);
        }
        List<String> arguments = new ArrayList<>();
        Collections.addAll(arguments, message, String.valueOf(add.size()));
        arguments.addAll(add);
        arguments.addAll(rest);
        run(context, directory, onResult, COMMIT_SOME, arguments.toArray(new String[0]));
    }

    /** The file goes back to the last commit; a new one is deleted. */
    static void discard(Context context, File directory, Change change, OnResult onResult) {
        run(context, directory, onResult, change.kind == Change.NEW ? "git clean -fd -- \"$1\""
            : change.kind == Change.ADDED ? "git rm -rf -- \"$1\""
            : "git restore --source=HEAD --staged --worktree -- \"$@\"", paths(change));
    }

    /** Without a branch of the remote yet (its first push was rejected), the one with the same name. */
    static void pull(Context context, File directory, State state, OnResult onResult) {
        if (state.upstream != null || state.branch == null || state.remotes.isEmpty()) run(context, directory, onResult, "git pull --no-rebase --no-edit");
        else run(context, directory, onResult, "git pull --no-rebase --no-edit \"$1\" \"$2\"", remote(state), state.branch);
    }

    static String remote(State state) {
        return state.remotes.contains("origin") ? "origin" : state.remotes.get(0);
    }

    /** The first time, the remote gets the branch and they stay together. */
    static void push(Context context, File directory, State state, OnResult onResult) {
        if (state.upstream != null || state.remotes.isEmpty()) run(context, directory, onResult, "git push");
        else run(context, directory, onResult, "git push -u \"$1\" HEAD", remote(state));
    }

    static void fetch(Context context, File directory, OnResult onResult) {
        run(context, directory, onResult, "git fetch --quiet --prune");
    }

    /** To a branch of the remote too ("origin/fix"): then it is created here, and they go together. */
    static void switchTo(Context context, File directory, String branch, boolean remote, OnResult onResult) {
        run(context, directory, onResult, remote ? "git switch --track \"$1\"" : "git switch \"$1\"", branch);
    }

    static void createBranch(Context context, File directory, String branch, OnResult onResult) {
        run(context, directory, onResult, "git check-ref-format --branch \"$1\" >/dev/null && git switch -c \"$1\"", branch);
    }

    static void setIdentity(Context context, File directory, String name, String email, OnResult onResult) {
        run(context, directory, onResult, "git config --global user.name \"$1\" && git config --global user.email \"$2\"", name, email);
    }

    /** A private repository in the user's GitHub account, with this one's commits. */
    static void publish(Context context, File directory, String name, OnResult onResult) {
        run(context, directory, onResult, "gh repo create \"$1\" --private --source=. --remote=origin --push", name);
    }

    private static String[] paths(Change change) {
        return change.from == null ? new String[]{change.path} : new String[]{change.path, change.from};
    }

    /** Also for gh, that finds the repository by the folder ({@link ClaudedroidIssues}). */
    static void run(Context context, File directory, OnResult onResult, String script, String... arguments) {
        Context app = context.getApplicationContext();
        new Thread(() -> {
            Result result;
            try {
                List<String> command = new ArrayList<>();
                Collections.addAll(command, "-c", GIT + script, "git");
                Collections.addAll(command, arguments);
                Process process = ClaudedroidProcess.startBashIn(app, directory, true, command.toArray(new String[0]));
                process.getOutputStream().close();
                String output = readAll(process.getInputStream());
                result = new Result(process.waitFor() == 0, output);
            } catch (Exception e) {
                result = new Result(false, String.valueOf(e.getMessage()));
            }
            Result done = result;
            sHandler.post(() -> onResult.onResult(done));
        }, "claudedroid-git").start();
    }

    private static String readAll(InputStream in) throws java.io.IOException {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        byte[] buffer = new byte[16 * 1024];
        for (int count; (count = in.read(buffer)) > 0; ) if (output.size() < MAX_OUTPUT) output.write(buffer, 0, count);
        return new String(output.toByteArray(), StandardCharsets.UTF_8);
    }
}
