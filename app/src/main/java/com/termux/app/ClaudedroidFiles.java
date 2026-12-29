package com.termux.app;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Environment;
import android.text.format.Formatter;
import android.webkit.MimeTypeMap;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.Toast;

import androidx.annotation.Nullable;
import androidx.core.content.FileProvider;

import com.termux.R;

import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Claudedroid: a simple browser of the project's folder, to edit, open or share what Claude made
 * (a page, a script, a PDF...). Folders open inside the panel; a file asks what to do with it.
 */
final class ClaudedroidFiles {

    /** More entries than this in one folder are not listed (node_modules...). */
    private static final int MAX_ENTRIES = 300;

    private ClaudedroidFiles() {}

    static void show(Activity activity, File root) {
        show(activity, root, root, false);
    }

    private static void show(Activity activity, File root, File directory, boolean hidden) {
        String title = directory.equals(root) ? activity.getString(R.string.claudedroid_files_title)
            : ClaudedroidToolText.shortenPath(directory.getAbsolutePath());
        ClaudedroidSheet sheet = new ClaudedroidSheet(activity, title).search(activity.getString(R.string.claudedroid_files_search));
        if (!directory.equals(root) && directory.getParentFile() != null)
            sheet.action(activity.getString(R.string.claudedroid_files_up), () -> show(activity, root, directory.getParentFile(), hidden))
                .icon(R.drawable.claudedroid_ic_up);
        sheet.action(activity.getString(R.string.claudedroid_files_new), () -> askNew(activity, directory)).icon(R.drawable.claudedroid_ic_plus);

        File[] list = directory.listFiles();
        List<File> files = list == null ? new ArrayList<>() : new ArrayList<>(Arrays.asList(list));
        // Folders first, then by name; hidden ones (.git, .env...) only when asked for.
        int all = files.size();
        for (java.util.Iterator<File> it = files.iterator(); it.hasNext(); )
            if (it.next().getName().startsWith(".") && !hidden) it.remove();
        java.util.Collections.sort(files, (a, b) -> a.isDirectory() != b.isDirectory() ? (a.isDirectory() ? -1 : 1)
            : a.getName().compareToIgnoreCase(b.getName()));
        int shown = 0;
        for (File file : files) {
            if (shown++ >= MAX_ENTRIES) {
                sheet.note(activity.getString(R.string.claudedroid_files_more, files.size() - MAX_ENTRIES));
                break;
            }
            if (file.isDirectory()) {
                sheet.option(file.getName(), null, false, () -> show(activity, root, file, hidden))
                    .icon(R.drawable.claudedroid_ic_folder).searchText(file.getName());
            } else {
                sheet.option(file.getName(), Formatter.formatShortFileSize(activity, file.length()), false,
                    () -> chooseAction(activity, file)).icon(iconOf(file), R.attr.cdTextSecondary).searchText(file.getName());
            }
        }
        if (all == 0) sheet.note(activity.getString(R.string.claudedroid_files_empty));
        if (all > files.size())
            sheet.option(activity.getResources().getQuantityString(R.plurals.claudedroid_files_hidden, all - files.size(), all - files.size()), null, false,
                () -> show(activity, root, directory, true)).icon(R.drawable.claudedroid_ic_eye_off, R.attr.cdTextSecondary);
        sheet.show();
    }

    /**
     * Goes through the phone's folders until one is chosen.
     *
     * @param folder where to look, or null to start with the usual ones
     */
    static void chooseFolder(Activity activity, @Nullable File folder, androidx.core.util.Consumer<File> onChosen) {
        ClaudedroidSheet sheet = new ClaudedroidSheet(activity, folder == null ? activity.getString(R.string.claudedroid_files_folder)
            : ClaudedroidToolText.shortenPath(folder.getAbsolutePath()));
        if (folder == null) {
            ClaudedroidProjects.Project project = ClaudedroidProjects.current(activity);
            sheet.option(project.name, ClaudedroidToolText.shortenPath(project.path), false,
                () -> chooseFolder(activity, project.getDirectory(), onChosen)).icon(R.drawable.claudedroid_ic_folder);
            File phone = Environment.getExternalStorageDirectory(), downloads = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS);
            if (phone.canRead()) {
                sheet.option(activity.getString(R.string.claudedroid_files_downloads), downloads.getAbsolutePath(), false,
                        () -> chooseFolder(activity, downloads, onChosen)).icon(R.drawable.claudedroid_ic_down)
                    .option(activity.getString(R.string.claudedroid_files_phone), phone.getAbsolutePath(), false,
                        () -> chooseFolder(activity, phone, onChosen)).icon(R.drawable.claudedroid_ic_storage);
            } else {
                sheet.note(activity.getString(R.string.claudedroid_files_no_permission));
            }
            sheet.show();
            return;
        }
        sheet.search(activity.getString(R.string.claudedroid_files_search));
        sheet.action(activity.getString(R.string.claudedroid_files_use), () -> onChosen.accept(folder)).icon(R.drawable.claudedroid_ic_check);
        File parent = folder.getParentFile();
        sheet.option(activity.getString(R.string.claudedroid_files_up), null, false,
            () -> chooseFolder(activity, parent != null && parent.canRead() ? parent : null, onChosen)).icon(R.drawable.claudedroid_ic_up);
        File[] list = folder.listFiles(file -> file.isDirectory() && !file.getName().startsWith("."));
        if (list == null) list = new File[0];
        Arrays.sort(list, (a, b) -> a.getName().compareToIgnoreCase(b.getName()));
        for (int i = 0; i < Math.min(list.length, MAX_ENTRIES); i++) {
            File inside = list[i];
            sheet.option(inside.getName(), null, false, () -> chooseFolder(activity, inside, onChosen))
                .icon(R.drawable.claudedroid_ic_folder, R.attr.cdTextSecondary).searchText(inside.getName());
        }
        sheet.show();
    }

    /** An empty file, open in the editor. "folder/file" makes the folder too. */
    private static void askNew(Activity activity, File directory) {
        EditText input = new EditText(activity);
        input.setHint(R.string.claudedroid_files_new_hint);
        input.setSingleLine(true);
        FrameLayout frame = new FrameLayout(activity);
        int padding = ClaudedroidViews.dp(activity, 20);
        frame.setPadding(padding, 0, padding, 0);
        frame.addView(input);
        new AlertDialog.Builder(activity)
            .setTitle(R.string.claudedroid_files_new)
            .setView(frame)
            .setPositiveButton(R.string.claudedroid_project_create, (d, w) -> {
                File file = newFile(directory, input.getText().toString());
                if (file != null && ClaudedroidEditorActivity.canEdit(file)) ClaudedroidEditorActivity.open(activity, file);
                else Toast.makeText(activity, R.string.claudedroid_files_new_failed, Toast.LENGTH_LONG).show();
            })
            .setNegativeButton(R.string.claudedroid_chat_cancel, null)
            .show();
    }

    /** The file with that name, created if it was not there. Null when it cannot be, or would be out of the folder. */
    @Nullable
    static File newFile(File directory, String name) {
        name = name.trim();
        if (name.isEmpty() || name.endsWith("/") || ("/" + name + "/").contains("/../")) return null;
        File file = new File(directory, name);
        //noinspection ResultOfMethodCallIgnored
        file.getParentFile().mkdirs();
        try {
            return file.createNewFile() || file.isFile() ? file : null;
        } catch (java.io.IOException e) {
            return null;
        }
    }

    /** From a message: a folder opens in the browser, a file asks what to do. */
    static void openAny(Activity activity, File file) {
        if (file.isDirectory()) show(activity, file, file, file.getName().startsWith("."));
        else if (file.isFile()) chooseAction(activity, file);
        else Toast.makeText(activity, R.string.claudedroid_files_missing, Toast.LENGTH_LONG).show();
    }

    private static void chooseAction(Activity activity, File file) {
        if (ClaudedroidMedia.isMedia(file)) { // the player has the rest: share, another app...
            ClaudedroidMediaActivity.open(activity, file);
            return;
        }
        ClaudedroidSheet sheet = new ClaudedroidSheet(activity, file.getName());
        if (ClaudedroidEditorActivity.canEdit(file))
            sheet.option(activity.getString(R.string.claudedroid_editor_edit), null, false, () -> ClaudedroidEditorActivity.open(activity, file))
                .icon(R.drawable.claudedroid_ic_edit);
        if (ClaudedroidWebActivity.canPreview(file))
            sheet.option(activity.getString(R.string.claudedroid_files_preview), null, false, () -> ClaudedroidWebActivity.open(activity, file))
                .icon(R.drawable.claudedroid_ic_screen);
        sheet
            .option(activity.getString(R.string.claudedroid_files_open), null, false, () -> open(activity, file, Intent.ACTION_VIEW))
            .icon(R.drawable.claudedroid_ic_file)
            .option(activity.getString(R.string.claudedroid_message_share), null, false, () -> open(activity, file, Intent.ACTION_SEND))
            .icon(R.drawable.claudedroid_ic_share)
            .show();
    }

    static int iconOf(File file) {
        ClaudedroidMedia.Kind kind = ClaudedroidMedia.kindOf(file.getName());
        return kind == ClaudedroidMedia.Kind.IMAGE ? R.drawable.claudedroid_ic_image : kind == ClaudedroidMedia.Kind.AUDIO ? R.drawable.claudedroid_ic_music
            : kind != null && ClaudedroidMedia.isMedia(file) ? R.drawable.claudedroid_ic_video : R.drawable.claudedroid_ic_file;
    }

    static void open(Activity activity, File file, String action) {
        Intent intent;
        try {
            intent = sendIntent(activity, file, action);
        } catch (IllegalArgumentException e) {
            android.util.Log.e("ClaudedroidFiles", "No uri for " + file + ": " + e.getMessage());
            Toast.makeText(activity, R.string.claudedroid_files_cannot_open, Toast.LENGTH_LONG).show();
            return;
        }
        try {
            activity.startActivity(Intent.createChooser(intent, file.getName()));
        } catch (ActivityNotFoundException e) {
            android.util.Log.e("ClaudedroidFiles", "No app for " + intent.getType() + ": " + e.getMessage());
            Toast.makeText(activity, R.string.claudedroid_files_cannot_open, Toast.LENGTH_LONG).show();
        }
    }

    /** To view a file in another app, or send it there. Fails for a file the app cannot give. */
    static Intent sendIntent(Context context, File file, String action) {
        Uri uri = FileProvider.getUriForFile(context, context.getPackageName() + ".claudedroid.camera", systemPath(context, file));
        Intent intent = new Intent(action).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        return Intent.ACTION_SEND.equals(action) ? intent.setType(mimeType(file)).putExtra(Intent.EXTRA_STREAM, uri)
            : intent.setDataAndType(uri, mimeType(file));
    }

    /**
     * The same file under the folder Android gives the app (/data/user/0/... on many phones):
     * FileProvider only finds files by that path, not by /data/data/... .
     */
    private static File systemPath(Context context, File file) {
        String files = com.termux.shared.termux.TermuxConstants.TERMUX_FILES_DIR_PATH;
        String path = file.getAbsolutePath();
        return path.startsWith(files + "/") ? new File(context.getFilesDir(), path.substring(files.length() + 1)) : file;
    }

    /** By extension; code and other text files open as text. */
    static String mimeType(File file) {
        String name = file.getName();
        int dot = name.lastIndexOf('.');
        String extension = dot < 0 ? "" : name.substring(dot + 1).toLowerCase(java.util.Locale.ROOT);
        String type = MimeTypeMap.getSingleton().getMimeTypeFromExtension(extension);
        if (type != null) return type;
        List<String> text = Arrays.asList("md", "py", "js", "ts", "kt", "java", "sh", "json", "yml", "yaml", "toml", "log", "csv", "c", "cpp", "h", "rs", "go", "txt", "");
        return text.contains(extension) ? "text/plain" : "*/*";
    }
}
