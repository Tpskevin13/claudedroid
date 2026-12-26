package com.termux.app;

import android.app.Activity;
import android.app.AlertDialog;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.view.Gravity;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.Nullable;

import com.termux.R;
import com.termux.shared.logger.Logger;
import com.termux.shared.termux.TermuxConstants;

import org.json.JSONArray;

import java.io.BufferedReader;
import java.io.File;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Claudedroid: a project from GitHub (Projects > New project): the user's repositories in a list,
 * or any other by its address. It is cloned in ~/projects, where links and npm work (they do not in
 * the phone's shared storage).
 */
final class ClaudedroidClone {

    private static final String LOG_TAG = "ClaudedroidClone";
    private static final Handler sHandler = new Handler(Looper.getMainLooper());

    /** What was done lately first; those of the organizations too. */
    private static final String LIST = "gh api 'user/repos?per_page=100&sort=pushed&affiliation=owner,collaborator,organization_member'"
        + " --jq '.[] | [.full_name, (.description // \"\"), .private] | @json'";
    private static final String CLONE = "export GIT_TERMINAL_PROMPT=0; { command -v git >/dev/null || { export DEBIAN_FRONTEND=noninteractive;"
        + " apt-get update -q && apt-get install -y -q -o Dpkg::Options::=--force-confnew git; }; } && git clone --progress -- \"$1\" \"$2\"";

    static final class Repository {
        /** "owner/name" */
        final String name;
        final String description;
        final boolean isPrivate;

        Repository(String name, String description, boolean isPrivate) {
            this.name = name;
            this.description = description;
            this.isPrivate = isPrivate;
        }
    }

    private ClaudedroidClone() {}

    static void start(Activity activity, ClaudedroidProjects.OnChosen onChosen) {
        if (ClaudedroidGitHub.user() != null) {
            list(activity, onChosen);
            return;
        }
        new ClaudedroidSheet(activity, activity.getString(R.string.claudedroid_clone_title))
            .option(activity.getString(R.string.claudedroid_git_sign_in), activity.getString(R.string.claudedroid_clone_sign_in_text), false,
                () -> ClaudedroidGitHub.login(activity, () -> {
                    if (ClaudedroidGitHub.user() != null) list(activity, onChosen);
                })).icon(R.drawable.claudedroid_ic_github)
            .option(activity.getString(R.string.claudedroid_clone_address), activity.getString(R.string.claudedroid_clone_address_text), false,
                () -> askAddress(activity, onChosen)).icon(R.drawable.claudedroid_ic_link)
            .show();
    }

    private static void list(Activity activity, ClaudedroidProjects.OnChosen onChosen) {
        Work work = new Work(activity, R.string.claudedroid_clone_listing);
        work.run(new File(TermuxConstants.TERMUX_HOME_DIR_PATH), LIST, new String[0], (ok, output) -> {
            if (!ok) {
                showError(activity, output);
                return;
            }
            ClaudedroidSheet sheet = new ClaudedroidSheet(activity, activity.getString(R.string.claudedroid_clone_title))
                .search(activity.getString(R.string.claudedroid_clone_search));
            sheet.action(activity.getString(R.string.claudedroid_clone_address), () -> askAddress(activity, onChosen)).icon(R.drawable.claudedroid_ic_link);
            List<Repository> repositories = parse(output);
            for (Repository repository : repositories)
                sheet.option(repository.name, repository.description, false,
                        () -> clone(activity, "https://github.com/" + repository.name + ".git", onChosen))
                    .icon(repository.isPrivate ? R.drawable.claudedroid_ic_lock : R.drawable.claudedroid_ic_book, R.attr.cdTextSecondary)
                    .searchText(repository.name + " " + repository.description);
            if (repositories.isEmpty()) sheet.note(activity.getString(R.string.claudedroid_clone_none));
            sheet.show();
        });
    }

    /** One ["owner/name", "description", private] on each line. */
    static List<Repository> parse(String output) {
        List<Repository> repositories = new ArrayList<>();
        for (String line : output.split("\n")) {
            if (!line.startsWith("[")) continue;
            try {
                JSONArray fields = new JSONArray(line);
                String description = fields.optString(1);
                repositories.add(new Repository(fields.getString(0),
                    description.length() > 140 ? description.substring(0, 140) + "…" : description, fields.optBoolean(2)));
            } catch (Exception ignored) {} // the rest is still good
        }
        return repositories;
    }

    private static void askAddress(Activity activity, ClaudedroidProjects.OnChosen onChosen) {
        EditText input = new EditText(activity);
        input.setHint(R.string.claudedroid_clone_hint);
        input.setSingleLine(true);
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        FrameLayout frame = new FrameLayout(activity);
        int padding = ClaudedroidViews.dp(activity, 20);
        frame.setPadding(padding, 0, padding, 0);
        frame.addView(input);
        new AlertDialog.Builder(activity)
            .setTitle(R.string.claudedroid_clone_address)
            .setMessage(R.string.claudedroid_clone_address_text)
            .setView(frame)
            .setPositiveButton(R.string.claudedroid_clone_button, (d, w) -> {
                String address = address(input.getText().toString());
                if (address != null) clone(activity, address, onChosen);
                else Toast.makeText(activity, R.string.claudedroid_clone_bad_address, Toast.LENGTH_LONG).show();
            })
            .setNegativeButton(R.string.claudedroid_chat_cancel, null)
            .show();
    }

    /**
     * What git can clone, from what the user wrote or copied: "owner/name" and a page of GitHub's are
     * the repository's address. Null for anything else: git runs commands from some addresses (ext::).
     */
    @Nullable
    static String address(String text) {
        String address = text.trim();
        if (address.matches("[\\w.-]+/[\\w.-]+") && !address.startsWith("-") && !address.startsWith(".")) address = "https://github.com/" + address;
        else if (address.startsWith("github.com/")) address = "https://" + address;
        if (address.matches("https://github\\.com/[\\w.-]+/[\\w.-]+(/.*|[?#].*)?"))
            address = address.replaceAll("^(https://github\\.com/[\\w.-]+/[\\w.-]+).*", "$1");
        return address.matches("https://[\\w.-]+(:\\d+)?/\\S+|ssh://[\\w@][\\w@.-]*(:\\d+)?/\\S+|git@[\\w][\\w.-]*:\\S+") ? address : null;
    }

    /** The folder's name: the last part of the address. */
    static String folderName(String address) {
        String path = address.replaceAll("[/?#]+$", "").replaceAll("\\.git$", "");
        return ClaudedroidProjects.slug(path.substring(Math.max(path.lastIndexOf('/'), path.lastIndexOf(':')) + 1));
    }

    private static void clone(Activity activity, String address, ClaudedroidProjects.OnChosen onChosen) {
        File projects = new File(TermuxConstants.TERMUX_HOME_DIR_PATH, "projects");
        String base = folderName(address), name = base;
        for (int n = 2; new File(projects, name).exists(); n++) name = base + "-" + n;
        //noinspection ResultOfMethodCallIgnored
        projects.mkdirs();
        String folder = name;
        Work work = new Work(activity, R.string.claudedroid_clone_working);
        work.run(projects, CLONE, new String[]{address, folder}, (ok, output) -> {
            ClaudedroidProjects.Project project = ok ? ClaudedroidProjects.addExisting(activity, "~/projects/" + folder) : null;
            if (project != null) onChosen.onChosen(project);
            else showError(activity, output);
        });
    }

    private static void showError(Activity activity, String output) {
        String[] lines = output.trim().split("\n");
        StringBuilder end = new StringBuilder();
        for (int i = Math.max(0, lines.length - 6); i < lines.length; i++) end.append(lines[i]).append('\n');
        new AlertDialog.Builder(activity)
            .setTitle(R.string.claudedroid_clone_failed)
            .setMessage(end.toString().trim())
            .setPositiveButton(R.string.claudedroid_close, null)
            .show();
    }

    private interface OnEnd {
        void onEnd(boolean ok, String output);
    }

    /** A command with a dialog that shows its last line and can cancel it. */
    private static final class Work {
        private final Activity mActivity;
        private final AlertDialog mDialog;
        private final TextView mLine;
        @Nullable private volatile Process mProcess;
        private volatile boolean mCancelled;

        Work(Activity activity, int message) {
            mActivity = activity;
            LinearLayout content = new LinearLayout(activity);
            content.setGravity(Gravity.CENTER_VERTICAL);
            int padding = ClaudedroidViews.dp(activity, 24);
            content.setPadding(padding, padding, padding, 0);
            content.addView(new ProgressBar(activity), new LinearLayout.LayoutParams(padding * 3 / 2, padding * 3 / 2));
            mLine = ClaudedroidViews.newText(activity, 14, R.attr.cdText);
            mLine.setText(message);
            mLine.setMaxLines(3);
            mLine.setPadding(padding * 2 / 3, 0, 0, 0);
            content.addView(mLine);
            mDialog = new AlertDialog.Builder(activity).setView(content).setCancelable(false)
                .setNegativeButton(R.string.claudedroid_chat_cancel, (d, w) -> {
                    mCancelled = true;
                    Process process = mProcess;
                    if (process != null) ClaudedroidProcess.terminate(process, 1); // git deletes what it had cloned
                }).show();
        }

        void run(File directory, String script, String[] arguments, OnEnd onEnd) {
            List<String> command = new ArrayList<>();
            Collections.addAll(command, "-c", script, "clone");
            Collections.addAll(command, arguments);
            new Thread(() -> {
                StringBuilder output = new StringBuilder();
                boolean ok = false;
                try {
                    Process process = ClaudedroidProcess.startBashIn(mActivity.getApplicationContext(), directory, true, command.toArray(new String[0]));
                    mProcess = process;
                    if (mCancelled) ClaudedroidProcess.terminate(process, 1);
                    process.getOutputStream().close();
                    try (BufferedReader reader = new BufferedReader(new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8))) {
                        String line;
                        while ((line = reader.readLine()) != null) { // git's progress too: a line ends with \r as well
                            String text = line.trim();
                            if (text.isEmpty()) continue;
                            if (!text.contains("%") || text.contains("100%")) output.append(text).append('\n');
                            if (!text.startsWith("[")) sHandler.post(() -> mLine.setText(text));
                        }
                    }
                    ok = process.waitFor() == 0;
                } catch (Exception e) {
                    Logger.logStackTraceWithMessage(LOG_TAG, "Could not run it", e);
                    output.append(e.getMessage());
                }
                boolean done = ok;
                sHandler.post(() -> {
                    if (mActivity.isFinishing() || mActivity.isDestroyed()) return;
                    mDialog.dismiss();
                    if (!mCancelled) onEnd.onEnd(done, output.toString());
                });
            }, "claudedroid-clone").start();
        }
    }
}
