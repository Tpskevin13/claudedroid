package com.termux.app;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.text.InputType;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.Toast;

import androidx.annotation.Nullable;

import com.termux.R;
import com.termux.shared.logger.Logger;
import com.termux.shared.termux.TermuxConstants;
import com.termux.shared.termux.shell.ClaudedroidProot;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Claudedroid: projects. A project is a folder where Claude Code works, with its own chat.
 * "General" is the home folder. New projects are created in ~/projects/&lt;name&gt;; an existing
 * folder can be added too (for example one in ~/storage/shared). The list is saved in
 * ~/.claudedroid/projects.json; removing a project never deletes its files.
 */
final class ClaudedroidProjects {

    static final String GENERAL = "general";

    static final class Project {
        final String id;
        final String name;
        /** As the terminal shows it: ~/projects/app, ~/storage/shared/Code... */
        final String path;

        Project(String id, String name, String path) {
            this.id = id;
            this.name = name;
            this.path = path;
        }

        /** The folder as the app sees it (the real path inside /data/data/com.claudedroid). */
        File getDirectory() {
            String real = path.startsWith("~") ? TermuxConstants.TERMUX_HOME_DIR_PATH + path.substring(1)
                : path.replaceFirst("^" + ClaudedroidProot.VIRTUAL_DATA_DIR_PATH, TermuxConstants.TERMUX_INTERNAL_PRIVATE_APP_DATA_DIR_PATH);
            return new File(real);
        }

        boolean isGeneral() {
            return GENERAL.equals(id);
        }
    }

    private static final String LOG_TAG = "ClaudedroidProjects";

    private ClaudedroidProjects() {}

    private static File getFile() {
        return new File(TermuxConstants.TERMUX_HOME_DIR_PATH, ".claudedroid/projects.json");
    }

    static Project general(Context context) {
        return new Project(GENERAL, ClaudedroidLocale.getString(context, R.string.claudedroid_project_general), "~");
    }

    /** General first, then the user's projects. */
    static List<Project> list(Context context) {
        List<Project> projects = new ArrayList<>();
        projects.add(general(context));
        try {
            JSONArray array = readJson().optJSONArray("projects");
            if (array != null)
                for (int i = 0; i < array.length(); i++) {
                    JSONObject project = array.getJSONObject(i);
                    projects.add(new Project(project.getString("id"), project.getString("name"), project.getString("path")));
                }
        } catch (Exception e) {
            Logger.logStackTraceWithMessage(LOG_TAG, "Could not read the projects", e);
        }
        return projects;
    }

    static Project current(Context context) {
        String id = readJson().optString("current", GENERAL);
        for (Project project : list(context)) if (project.id.equals(id)) return project;
        return general(context);
    }

    static void setCurrent(Context context, String id) {
        JSONObject json = readJson();
        try {
            json.put("current", id);
        } catch (Exception ignored) {}
        writeJson(json);
    }

    /**
     * A name as a folder and id: "My App" → "my-app". Dots and dashes are trimmed from the ends,
     * so ".." (the folder above) or ".hidden" can never be one.
     */
    private static String slug(String name) {
        return name.trim().toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9._-]+", "-").replaceAll("^[.-]+|[.-]+$", "");
    }

    /**
     * Creates the project's folder and adds it: in the phone's Claudedroid folder, where a file
     * manager finds it, or in ~/projects without the storage permission. Returns null if the name
     * is not usable.
     */
    @Nullable
    static Project create(Context context, String name) {
        String folder = slug(name);
        if (folder.isEmpty()) return null;
        File shared = ClaudedroidStorage.folder(null);
        String parent = shared != null ? shared.getAbsolutePath() : "~/projects";
        // The id is unique ("app", "app-2"...): it is also the folder, so two projects never share
        // one, and a folder that is already there (made by hand) is left alone.
        String id = folder;
        int n = 2;
        while (exists(context, id) || (shared != null && new File(shared, id).exists())) id = folder + "-" + n++;
        Project project = new Project(id, name.trim(), parent + "/" + id);
        //noinspection ResultOfMethodCallIgnored
        project.getDirectory().mkdirs();
        add(project);
        return project;
    }

    /** Adds an existing folder (~/... or an absolute path). Returns null if it does not exist. */
    @Nullable
    static Project addExisting(Context context, String path) {
        path = path.trim();
        if (path.endsWith("/") && path.length() > 1) path = path.substring(0, path.length() - 1);
        if (!path.startsWith("~") && !path.startsWith("/")) path = "~/" + path;
        path = ClaudedroidChat.shortenPath(path);
        String name = path.substring(path.lastIndexOf('/') + 1);
        if (name.isEmpty() || name.equals("~")) return null;
        // The same folder twice: open the project that already has it.
        for (Project existing : list(context))
            if (!existing.isGeneral() && existing.path.equals(path)) return existing;
        String id = slug(name);
        Project project = new Project(uniqueId(context, id.isEmpty() ? "project" : id), name, path);
        if (!project.getDirectory().isDirectory()) return null;
        add(project);
        return project;
    }

    /** Removes the project from the list and deletes its chat (the folder is kept). */
    static void remove(Context context, Project project) {
        if (project.isGeneral()) return;
        JSONObject json = readJson();
        JSONArray kept = new JSONArray();
        JSONArray array = json.optJSONArray("projects");
        if (array != null)
            for (int i = 0; i < array.length(); i++) {
                JSONObject item = array.optJSONObject(i);
                if (item != null && !project.id.equals(item.optString("id"))) kept.put(item);
            }
        try {
            json.put("projects", kept);
            if (project.id.equals(json.optString("current"))) json.put("current", GENERAL);
        } catch (Exception ignored) {}
        writeJson(json);
        //noinspection ResultOfMethodCallIgnored
        getChatFile(project.id).delete();
        File[] history = getHistoryDirectory(project.id).listFiles();
        if (history != null) for (File file : history) //noinspection ResultOfMethodCallIgnored
            file.delete();
        //noinspection ResultOfMethodCallIgnored
        getHistoryDirectory(project.id).delete();
    }

    /** Saved chat of a project. General keeps the file of earlier versions. */
    static File getChatFile(String projectId) {
        if (GENERAL.equals(projectId)) return new File(TermuxConstants.TERMUX_HOME_DIR_PATH, ".claudedroid/chat.json");
        return new File(TermuxConstants.TERMUX_HOME_DIR_PATH, ".claudedroid/chats/" + projectId + ".json");
    }

    /** Earlier chats of a project (one JSON file each). */
    static File getHistoryDirectory(String projectId) {
        return new File(TermuxConstants.TERMUX_HOME_DIR_PATH, ".claudedroid/history/" + projectId);
    }

    /**
     * ~/.claudedroid/current-dir: the current project's folder, for the terminal
     * (profile.d/claudedroid.sh opens new sessions there).
     */
    static void writeCurrentDir(Project project) {
        ClaudedroidTheme.writeFile(new File(TermuxConstants.TERMUX_HOME_DIR_PATH, ".claudedroid/current-dir"), project.path + "\n");
    }

    private static String uniqueId(Context context, String base) {
        String id = base;
        int n = 2;
        while (exists(context, id)) id = base + "-" + n++;
        return id;
    }

    private static boolean exists(Context context, String id) {
        for (Project project : list(context)) if (project.id.equals(id)) return true;
        return false;
    }

    private static void add(Project project) {
        JSONObject json = readJson();
        try {
            JSONArray array = json.optJSONArray("projects");
            if (array == null) json.put("projects", array = new JSONArray());
            array.put(new JSONObject().put("id", project.id).put("name", project.name).put("path", project.path));
        } catch (Exception e) {
            Logger.logStackTraceWithMessage(LOG_TAG, "Could not add the project", e);
        }
        writeJson(json);
    }

    private static JSONObject readJson() {
        File file = getFile();
        if (!file.isFile()) return new JSONObject();
        try {
            return new JSONObject(ClaudedroidTheme.readFile(file));
        } catch (Exception e) {
            return new JSONObject();
        }
    }

    private static void writeJson(JSONObject json) {
        try {
            ClaudedroidTheme.writeFile(getFile(), json.toString(2));
        } catch (Exception e) {
            Logger.logStackTraceWithMessage(LOG_TAG, "Could not save the projects", e);
        }
    }

    // ---------------------------------------------------------------- dialogs

    interface OnChosen {
        void onChosen(Project project);
    }

    /** Panel with the projects plus "New project", "Add a folder" and "Remove a project". */
    static void showPicker(Activity activity, OnChosen onChosen) {
        List<Project> projects = list(activity);
        String currentId = current(activity).id;
        ClaudedroidSheet sheet = new ClaudedroidSheet(activity, activity.getString(R.string.claudedroid_project_title));
        for (Project project : projects)
            sheet.option(project.name, project.isGeneral() ? "~" : project.path, project.id.equals(currentId),
                () -> onChosen.onChosen(project));
        sheet.action(activity.getString(R.string.claudedroid_files_title),
            () -> ClaudedroidFiles.show(activity, current(activity).getDirectory())).icon(R.drawable.claudedroid_ic_folder);
        sheet.action(activity.getString(R.string.claudedroid_project_new), () -> askName(activity, onChosen)).icon(R.drawable.claudedroid_ic_plus);
        sheet.action(activity.getString(R.string.claudedroid_project_add_folder), () -> askFolder(activity, onChosen)).icon(R.drawable.claudedroid_ic_folder);
        if (projects.size() > 1)
            sheet.action(activity.getString(R.string.claudedroid_project_remove),
                () -> showRemove(activity, projects.subList(1, projects.size()))).icon(R.drawable.claudedroid_ic_delete);
        sheet.show();
    }

    private static void askName(Activity activity, OnChosen onChosen) {
        EditText input = dialogInput(activity, R.string.claudedroid_project_name_hint);
        new AlertDialog.Builder(activity)
            .setTitle(R.string.claudedroid_project_new)
            .setMessage(R.string.claudedroid_project_new_text)
            .setView(wrap(activity, input))
            .setPositiveButton(R.string.claudedroid_project_create, (dialog, which) -> {
                Project project = create(activity, input.getText().toString());
                if (project != null) onChosen.onChosen(project);
            })
            .setNegativeButton(R.string.claudedroid_chat_cancel, null)
            .show();
    }

    private static void askFolder(Activity activity, OnChosen onChosen) {
        EditText input = dialogInput(activity, R.string.claudedroid_project_folder_hint);
        input.setText("~/storage/shared/");
        input.setSelection(input.getText().length());
        new AlertDialog.Builder(activity)
            .setTitle(R.string.claudedroid_project_add_folder)
            .setMessage(R.string.claudedroid_project_add_folder_text)
            .setView(wrap(activity, input))
            .setPositiveButton(R.string.claudedroid_project_add, (dialog, which) -> {
                Project project = addExisting(activity, input.getText().toString());
                if (project != null) onChosen.onChosen(project);
                else Toast.makeText(activity, R.string.claudedroid_project_folder_missing, Toast.LENGTH_LONG).show();
            })
            .setNegativeButton(R.string.claudedroid_chat_cancel, null)
            .show();
    }

    private static void showRemove(Activity activity, List<Project> projects) {
        ClaudedroidSheet sheet = new ClaudedroidSheet(activity, activity.getString(R.string.claudedroid_project_remove));
        for (Project project : projects)
            sheet.option(project.name, project.path, false, () -> new AlertDialog.Builder(activity)
                .setMessage(activity.getString(R.string.claudedroid_project_remove_confirm, project.name, project.path))
                .setPositiveButton(R.string.claudedroid_project_remove_button, (d, w) -> {
                    boolean wasCurrent = project.id.equals(current(activity).id);
                    if (wasCurrent && !ClaudedroidChat.get(activity).switchProject(general(activity))) {
                        Toast.makeText(activity, R.string.claudedroid_project_busy, Toast.LENGTH_LONG).show();
                        return;
                    }
                    remove(activity, project);
                })
                .setNegativeButton(R.string.claudedroid_chat_cancel, null)
                .show());
        sheet.show();
    }

    private static EditText dialogInput(Activity activity, int hintRes) {
        EditText input = new EditText(activity);
        input.setHint(hintRes);
        input.setSingleLine(true);
        input.setInputType(InputType.TYPE_CLASS_TEXT);
        return input;
    }

    private static FrameLayout wrap(Activity activity, EditText input) {
        FrameLayout frame = new FrameLayout(activity);
        int padding = Math.round(20 * activity.getResources().getDisplayMetrics().density);
        frame.setPadding(padding, 0, padding, 0);
        frame.addView(input);
        return frame;
    }
}
