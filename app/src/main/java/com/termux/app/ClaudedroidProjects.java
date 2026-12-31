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

    /** "~/projects/app", or "Main folder" for the home folder. */
    static String folderText(Context context, Project project) {
        String path = ClaudedroidToolText.shortenPath(project.path);
        return "~".equals(path) ? context.getString(R.string.claudedroid_panel_home) : path;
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

    static synchronized void setCurrent(Context context, String id) {
        JSONObject json = readJson();
        try {
            json.put("current", id);
        } catch (Exception ignored) {}
        writeJson(json);
    }

    /**
     * A name as a folder and id: "Mi Canción" → "mi-cancion". Dots and dashes are trimmed from the
     * ends, so ".." (the folder above) or ".hidden" can never be one. A name without any Latin
     * letter or number ("日本") is "project".
     */
    static String slug(String name) {
        String plain = java.text.Normalizer.normalize(name.trim(), java.text.Normalizer.Form.NFD).replaceAll("\\p{M}+", "");
        String slug = plain.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9._-]+", "-").replaceAll("^[.-]+|[.-]+$", "");
        return slug.isEmpty() ? "project" : slug;
    }

    /**
     * Creates the project's folder and adds it: in the phone's Claudedroid folder, where a file
     * manager finds it, or in ~/projects without the storage permission. Returns null without a
     * name.
     */
    @Nullable
    static Project create(Context context, String name) {
        if (name.trim().isEmpty()) return null;
        String folder = slug(name);
        File shared = ClaudedroidStorage.folder(null);
        String parent = shared != null ? shared.getAbsolutePath() : "~/projects";
        File directory = shared != null ? shared : new File(TermuxConstants.TERMUX_HOME_DIR_PATH, "projects");
        // The id is unique ("app", "app-2"...): it is also the folder, so two projects never share
        // one, and a folder that is already there (made by hand) is left alone.
        String id = folder;
        int n = 2;
        while (exists(context, id) || new File(directory, id).exists()) id = folder + "-" + n++;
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
        path = ClaudedroidToolText.shortenPath(path);
        String name = path.substring(path.lastIndexOf('/') + 1);
        if (name.isEmpty() || name.equals("~")) return null;
        // The same folder twice: open the project that already has it.
        for (Project existing : list(context))
            if (!existing.isGeneral() && existing.path.equals(path)) return existing;
        Project project = new Project(uniqueId(context, slug(name)), name, path);
        if (!project.getDirectory().isDirectory()) return null;
        add(project);
        return project;
    }

    /** Removes the project from the list and deletes its chats and scheduled tasks (the folder is kept). */
    static void remove(Context context, Project project) {
        if (project.isGeneral()) return;
        ClaudedroidSchedule.removeProject(context, project.id); // they would run in General instead
        ClaudedroidChats.flush();
        removeFromList(project);
        //noinspection ResultOfMethodCallIgnored
        getChatFile(project.id).delete();
        deleteHistory(project.id);
        ClaudedroidRules.forget(context, project.id);
    }

    private static synchronized void removeFromList(Project project) {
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
    }

    /** Deletes a project's earlier chats, the archived ones too. */
    @SuppressWarnings("ResultOfMethodCallIgnored")
    static void deleteHistory(String projectId) {
        for (File folder : new File[]{getTrashDirectory(projectId), getArchiveDirectory(projectId), getHistoryDirectory(projectId)}) {
            File[] files = folder.listFiles();
            if (files != null) for (File file : files) file.delete();
            folder.delete();
        }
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

    /** The archived chats of a project: out of the lists, but kept. */
    static File getArchiveDirectory(String projectId) {
        return new File(getHistoryDirectory(projectId), "archived");
    }
    /** Deleted chats wait here until they are 30 days old (see {@link ClaudedroidChats#TRASH_DAYS}). */
    static File getTrashDirectory(String projectId) {
        return new File(getHistoryDirectory(projectId), "trash");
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

    private static synchronized void add(Project project) {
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
        String text = ClaudedroidTheme.readFile(file);
        try {
            return new JSONObject(text);
        } catch (Exception e) {
            // The next change writes the list again, without these projects: what there was is kept.
            File copy = new File(file.getPath() + ".damaged");
            if (!text.trim().isEmpty() && !text.equals(copy.isFile() ? ClaudedroidTheme.readFile(copy) : null)) {
                Logger.logStackTraceWithMessage(LOG_TAG, "The list of projects is damaged: copied to " + copy, e);
                ClaudedroidTheme.writeFile(copy, text);
            }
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
            sheet.option(project.name, folderText(activity, project), project.id.equals(currentId),
                () -> onChosen.onChosen(project));
        sheet.action(activity.getString(R.string.claudedroid_files_title),
            () -> ClaudedroidFiles.show(activity, current(activity).getDirectory())).icon(R.drawable.claudedroid_ic_folder);
        sheet.action(activity.getString(R.string.claudedroid_project_new), () -> chooseKind(activity, onChosen)).icon(R.drawable.claudedroid_ic_plus);
        sheet.action(activity.getString(R.string.claudedroid_project_add_folder), () -> askFolder(activity, onChosen)).icon(R.drawable.claudedroid_ic_folder);
        if (ClaudedroidShortcuts.isAvailable(activity))
            sheet.action(activity.getString(R.string.claudedroid_shortcut_project, current(activity).name),
                () -> ClaudedroidShortcuts.add(activity, current(activity))).icon(R.drawable.claudedroid_ic_screen);
        if (projects.size() > 1)
            sheet.action(activity.getString(R.string.claudedroid_project_remove),
                () -> showRemove(activity, projects.subList(1, projects.size()))).icon(R.drawable.claudedroid_ic_delete);
        sheet.show();
    }

    /** A new project: empty, with its first files or from GitHub. */
    static void chooseKind(Activity activity, OnChosen onChosen) {
        ClaudedroidSheet sheet = new ClaudedroidSheet(activity, activity.getString(R.string.claudedroid_project_new))
            .option(activity.getString(R.string.claudedroid_template_empty), activity.getString(R.string.claudedroid_template_empty_text), false,
                () -> askName(activity, null, onChosen)).icon(R.drawable.claudedroid_ic_folder)
            .option(activity.getString(R.string.claudedroid_clone_title), activity.getString(R.string.claudedroid_clone_text), false,
                () -> ClaudedroidClone.start(activity, onChosen)).icon(R.drawable.claudedroid_ic_github);
        for (ClaudedroidTemplates.Template template : ClaudedroidTemplates.ALL)
            sheet.option(activity.getString(template.name), activity.getString(template.text), false,
                () -> askName(activity, template, onChosen)).icon(template.icon);
        sheet.show();
    }

    private static void askName(Activity activity, @Nullable ClaudedroidTemplates.Template template, OnChosen onChosen) {
        EditText input = dialogInput(activity, R.string.claudedroid_project_name_hint);
        new AlertDialog.Builder(activity)
            .setTitle(template == null ? R.string.claudedroid_project_new : template.name)
            .setMessage(R.string.claudedroid_project_new_text)
            .setView(wrap(activity, input))
            .setPositiveButton(R.string.claudedroid_project_create, (dialog, which) -> {
                Project project = create(activity, input.getText().toString());
                if (project == null) return;
                if (template != null && !ClaudedroidTemplates.write(activity, template, project))
                    Toast.makeText(activity, R.string.claudedroid_template_failed, Toast.LENGTH_LONG).show();
                onChosen.onChosen(project);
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
            sheet.option(project.name, project.path, false, () -> confirmRemove(activity, project));
        sheet.show();
    }

    private static void confirmRemove(Activity activity, Project project) {
        String message = activity.getString(R.string.claudedroid_project_remove_confirm, project.name, project.path);
        if (ClaudedroidSchedule.hasTasks(project.id)) message += "\n\n" + activity.getString(R.string.claudedroid_project_remove_tasks);
        if (ClaudedroidChat.hasTasksIn(project.id)) message += "\n\n" + activity.getString(R.string.claudedroid_tasks_end);
        new AlertDialog.Builder(activity)
            .setMessage(message)
            .setPositiveButton(R.string.claudedroid_project_remove_button, (d, w) -> {
                if (!ClaudedroidChat.leaveProject(activity, project.id, general(activity))) {
                    Toast.makeText(activity, R.string.claudedroid_project_busy, Toast.LENGTH_LONG).show();
                    return;
                }
                remove(activity, project);
            })
            .setNegativeButton(R.string.claudedroid_chat_cancel, null)
            .show();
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
