package com.termux.app;

import android.content.Context;

import androidx.annotation.Nullable;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.text.ParseException;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.TimeZone;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Claudedroid: the pull requests and issues of a project on GitHub, through GitHub CLI (gh) with
 * the user's account. For {@link ClaudedroidIssuesActivity}.
 */
final class ClaudedroidIssues {

    static final int MAX = 50;

    static final class Issue {
        final boolean pull;
        final int number;
        final String title, author, url;
        /** OPEN, CLOSED or, a pull request, MERGED. */
        final String state;
        final boolean draft;
        /** Pull request: its branch. */
        final String branch;
        final long updated;

        Issue(boolean pull, JSONObject json) {
            this.pull = pull;
            number = json.optInt("number");
            title = json.optString("title");
            author = login(json);
            url = json.optString("url");
            state = json.optString("state");
            draft = json.optBoolean("isDraft");
            branch = json.optString("headRefName");
            updated = time(json.optString("updatedAt"));
        }

        boolean isOpen() {
            return "OPEN".equals(state);
        }
    }

    static final class Comment {
        final String author, body;
        final long time;

        Comment(JSONObject json) {
            author = login(json);
            body = json.optString("body");
            time = time(json.optString("createdAt"));
        }
    }

    /** One of them, opened. */
    static final class Detail {
        final Issue issue;
        final String body, base;
        final int added, removed, files;
        /** Pull request: its checks that failed, are not over yet, and all. */
        int failed, pending, checks;
        final List<Comment> comments = new ArrayList<>();

        Detail(boolean pull, JSONObject json) {
            issue = new Issue(pull, json);
            body = json.optString("body").trim();
            base = json.optString("baseRefName");
            added = json.optInt("additions");
            removed = json.optInt("deletions");
            files = json.optInt("changedFiles");
            JSONArray list = json.optJSONArray("comments");
            for (int i = 0; list != null && i < list.length(); i++)
                if (list.optJSONObject(i) != null) comments.add(new Comment(list.optJSONObject(i)));
            JSONArray runs = json.optJSONArray("statusCheckRollup");
            for (int i = 0; runs != null && i < runs.length(); i++) {
                JSONObject run = runs.optJSONObject(i);
                if (run == null) continue;
                checks++;
                // An Action has a conclusion once it ends; other services, only a state.
                String end = run.optString("conclusion", run.optString("state")).toUpperCase(Locale.ROOT);
                if (end.isEmpty() || "PENDING".equals(end) || "EXPECTED".equals(end)) pending++;
                else if (!"SUCCESS".equals(end) && !"NEUTRAL".equals(end) && !"SKIPPED".equals(end)) failed++;
            }
        }
    }

    private ClaudedroidIssues() {}

    private static String login(JSONObject json) {
        JSONObject author = json.optJSONObject("author");
        return author == null ? "" : author.optString("login");
    }

    static long time(String iso) {
        SimpleDateFormat format = new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US);
        format.setTimeZone(TimeZone.getTimeZone("UTC"));
        try {
            return format.parse(iso).getTime();
        } catch (ParseException e) {
            return 0;
        }
    }

    /** The answer, without the notices gh can write before it. */
    @Nullable
    private static String json(String output, char start) {
        for (int line = 0; line >= 0 && line < output.length(); line = output.indexOf('\n', line) + 1) {
            if (output.charAt(line) == start) return output.substring(line);
            if (output.indexOf('\n', line) < 0) break;
        }
        return null;
    }

    /** Null when it is not a list. */
    @Nullable
    static List<Issue> parseList(boolean pull, String output) {
        String json = json(output, '[');
        if (json == null) return null;
        List<Issue> list = new ArrayList<>();
        try {
            JSONArray items = new JSONArray(json);
            for (int i = 0; i < items.length(); i++) list.add(new Issue(pull, items.getJSONObject(i)));
        } catch (JSONException e) {
            return null;
        }
        return list;
    }

    @Nullable
    static Detail parseDetail(boolean pull, String output) {
        String json = json(output, '{');
        try {
            return json == null ? null : new Detail(pull, new JSONObject(json));
        } catch (JSONException e) {
            return null;
        }
    }

    private static final Pattern LINK = Pattern.compile("https://\\S+/(?:pull|issues)/(\\d{1,9})\\b");

    /** The number of the one just made: gh ends with its address. 0: not found. */
    static int madeNumber(String output) {
        int number = 0;
        for (Matcher link = LINK.matcher(output); link.find(); ) number = Integer.parseInt(link.group(1));
        return number;
    }

    /** The project's repository is not on GitHub. */
    static boolean isElsewhere(ClaudedroidGit.Result result) {
        return !result.ok && (result.output.contains("known GitHub host") || result.output.contains("no git remotes found"));
    }

    // ---------------------------------------------------------------- commands

    private static String kind(boolean pull) {
        return pull ? "pr" : "issue";
    }

    static void list(Context context, File directory, boolean pull, boolean open, ClaudedroidGit.OnResult onResult) {
        ClaudedroidGit.run(context, directory, onResult, "gh " + kind(pull) + " list --state " + (open ? "open" : "closed") + " --limit " + MAX
            + " --json number,title,author,updatedAt,state,url" + (pull ? ",isDraft,headRefName" : ""));
    }

    static void read(Context context, File directory, boolean pull, int number, ClaudedroidGit.OnResult onResult) {
        ClaudedroidGit.run(context, directory, onResult, "gh " + kind(pull) + " view \"$1\" --json number,title,author,updatedAt,state,url,body,comments"
            + (pull ? ",isDraft,headRefName,baseRefName,additions,deletions,changedFiles,statusCheckRollup" : ""), String.valueOf(number));
    }

    static void diff(Context context, File directory, int number, ClaudedroidGit.OnResult onResult) {
        ClaudedroidGit.run(context, directory, onResult, "gh pr diff \"$1\"", String.valueOf(number));
    }

    /** Its branch comes to this folder, and is the one in use. */
    static void checkout(Context context, File directory, int number, ClaudedroidGit.OnResult onResult) {
        ClaudedroidGit.run(context, directory, onResult, "gh pr checkout \"$1\"", String.valueOf(number));
    }

    static void comment(Context context, File directory, boolean pull, int number, String text, ClaudedroidGit.OnResult onResult) {
        ClaudedroidGit.run(context, directory, onResult, "gh " + kind(pull) + " comment \"$1\" --body \"$2\"", String.valueOf(number), text);
    }

    static void newIssue(Context context, File directory, String title, String body, ClaudedroidGit.OnResult onResult) {
        ClaudedroidGit.run(context, directory, onResult, "gh issue create --title \"$1\" --body \"$2\"", title, body);
    }

    /** From the branch in use: what is only here is pushed first. */
    static void newPull(Context context, File directory, ClaudedroidGit.State state, String title, String body, boolean draft, ClaudedroidGit.OnResult onResult) {
        String push = state.upstream == null ? "git push -u \"$3\" HEAD && " : state.ahead > 0 ? "git push && " : "";
        ClaudedroidGit.run(context, directory, onResult, push + "gh pr create --title \"$1\" --body \"$2\"" + (draft ? " --draft" : ""),
            title, body, state.remotes.isEmpty() ? "origin" : ClaudedroidGit.remote(state));
    }
}
