package com.termux.app;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.provider.DocumentsContract;
import android.text.format.Formatter;
import android.view.View;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.Nullable;

import com.termux.R;
import com.termux.shared.logger.Logger;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.security.GeneralSecurityException;
import java.text.DateFormat;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * Claudedroid: Settings › Storage, the backup file ({@link ClaudedroidBackup}): what goes in it,
 * where it is saved, and bringing one back. With a password it is closed with {@link ClaudedroidVault}.
 */
final class ClaudedroidBackupPage {

    private static final String LOG_TAG = "ClaudedroidBackupPage";
    private static final int REQUEST_BACKUP = 1811;
    private static final int REQUEST_RESTORE = 1812;
    /** Like REQUEST_BACKUP, for one that has to be closed with {@link #mBackupPassword}. */
    private static final int REQUEST_BACKUP_CLOSED = 1814;
    private static final String STATE_PROJECTS = "backup_projects";

    private final ClaudedroidSettingsActivity mActivity;
    /** The backup being saved includes the projects' files. */
    private boolean mBackupProjects;
    /** Only in memory: if Android closes the app while the user chooses where to save, the backup is not made. */
    @Nullable private String mBackupPassword;

    ClaudedroidBackupPage(ClaudedroidSettingsActivity activity) {
        mActivity = activity;
    }

    void onSaveInstanceState(Bundle state) {
        state.putBoolean(STATE_PROJECTS, mBackupProjects); // Android can close this screen while the user chooses the place
    }

    void onRestoreInstanceState(Bundle state) {
        mBackupProjects = state.getBoolean(STATE_PROJECTS);
    }

    /** The user chose where to save a backup, or the one to restore. */
    void onActivityResult(int requestCode, int resultCode, @Nullable Intent data) {
        Uri uri = data == null ? null : data.getData();
        if (resultCode != Activity.RESULT_OK || uri == null) mBackupPassword = null;
        else if (requestCode == REQUEST_BACKUP) saveBackup(uri, null);
        else if (requestCode == REQUEST_BACKUP_CLOSED) saveClosedBackup(uri);
        else if (requestCode == REQUEST_RESTORE) checkBackup(uri);
    }

    /** What goes in the backup, then where to save it (the phone, Drive...). */
    void ask() {
        CheckBox projects = new CheckBox(mActivity), close = new CheckBox(mActivity);
        projects.setText(R.string.claudedroid_backup_projects);
        projects.setTextColor(ClaudedroidTheme.color(mActivity, R.attr.cdText));
        close.setText(R.string.claudedroid_backup_close);
        close.setTextColor(ClaudedroidTheme.color(mActivity, R.attr.cdText));
        EditText first = mActivity.passwordField(R.string.claudedroid_drive_password_hint), second = mActivity.passwordField(R.string.claudedroid_drive_password_repeat);
        TextView warning = mActivity.text(13, ClaudedroidTheme.color(mActivity, R.attr.cdTextSecondary));
        warning.setText(R.string.claudedroid_backup_close_text);
        LinearLayout password = new LinearLayout(mActivity);
        password.setOrientation(LinearLayout.VERTICAL);
        password.addView(first);
        password.addView(second);
        password.addView(warning);
        password.setVisibility(View.GONE);
        close.setOnCheckedChangeListener((view, checked) -> {
            password.setVisibility(checked ? View.VISIBLE : View.GONE);
            if (checked) first.requestFocus();
        });
        LinearLayout box = new LinearLayout(mActivity);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(mActivity.dp(20), mActivity.dp(8), mActivity.dp(20), 0);
        box.addView(projects);
        box.addView(close);
        box.addView(password);
        ScrollView scroll = new ScrollView(mActivity);
        scroll.addView(box);
        AlertDialog dialog = new AlertDialog.Builder(mActivity)
            .setTitle(R.string.claudedroid_backup_title)
            .setMessage(R.string.claudedroid_backup_message)
            .setView(scroll)
            .setPositiveButton(R.string.claudedroid_backup_save, null)
            .setNegativeButton(android.R.string.cancel, null)
            .show();
        // Set apart from the builder: the dialog stays when the passwords are not right.
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            String chosen = close.isChecked() ? first.getText().toString() : null;
            if (chosen != null && chosen.length() < ClaudedroidDrive.MIN_PASSWORD) {
                first.setError(mActivity.getString(R.string.claudedroid_drive_password_short));
            } else if (chosen != null && !chosen.equals(second.getText().toString())) {
                second.setError(mActivity.getString(R.string.claudedroid_drive_password_different));
            } else {
                dialog.dismiss();
                chooseBackupPlace(projects.isChecked(), chosen);
            }
        });
    }

    private void chooseBackupPlace(boolean projects, @Nullable String password) {
        mBackupProjects = projects;
        mBackupPassword = password;
        String date = new SimpleDateFormat("yyyy-MM-dd", Locale.US).format(new Date());
        Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT)
            .addCategory(Intent.CATEGORY_OPENABLE)
            .setType(password == null ? "application/zip" : "application/octet-stream") // closed, no other app can open it
            .putExtra(Intent.EXTRA_TITLE, "claudedroid-backup-" + date + (password == null ? ".zip" : ".cdvault"));
        try {
            mActivity.startActivityForResult(intent, password == null ? REQUEST_BACKUP : REQUEST_BACKUP_CLOSED);
        } catch (ActivityNotFoundException e) {
            Toast.makeText(mActivity, R.string.claudedroid_backup_failed, Toast.LENGTH_LONG).show();
        }
    }

    void pick() {
        if (ClaudedroidChat.isAnyBusy()) {
            Toast.makeText(mActivity, R.string.claudedroid_history_busy, Toast.LENGTH_LONG).show();
            return;
        }
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT)
            .addCategory(Intent.CATEGORY_OPENABLE)
            .setType("*/*")
            .putExtra(Intent.EXTRA_MIME_TYPES, new String[]{"application/zip", "application/x-zip-compressed", "application/octet-stream"});
        try {
            mActivity.startActivityForResult(intent, REQUEST_RESTORE);
        } catch (ActivityNotFoundException e) {
            Toast.makeText(mActivity, R.string.claudedroid_restore_failed, Toast.LENGTH_LONG).show();
        }
    }

    private void saveClosedBackup(Uri uri) {
        String password = mBackupPassword;
        mBackupPassword = null;
        if (password != null) {
            saveBackup(uri, password);
            return;
        }
        // Never one without the password that was asked for. Only the empty file just made is deleted: it can be an older backup.
        new Thread(() -> {
            try (InputStream in = mActivity.getContentResolver().openInputStream(uri)) {
                if (in == null || in.read() != -1) return;
            } catch (Exception e) {
                return;
            }
            deleteDocument(uri);
        }).start();
        Toast.makeText(mActivity, R.string.claudedroid_backup_failed, Toast.LENGTH_LONG).show();
    }

    /** A backup that could not be written whole: nobody should trust it later. */
    private void deleteDocument(Uri uri) {
        try {
            DocumentsContract.deleteDocument(mActivity.getContentResolver(), uri);
        } catch (Exception ignored) {} // where it is does not let the app delete it
    }

    private void saveBackup(Uri uri, @Nullable String password) {
        AlertDialog progress = mActivity.progressDialog(R.string.claudedroid_backup_saving);
        boolean projects = mBackupProjects;
        Context app = mActivity.getApplicationContext();
        new Thread(() -> {
            String message;
            boolean started = false;
            // "wt": over an older and longer backup, "w" alone leaves the end of the older one since Android 10.
            try (OutputStream out = mActivity.getContentResolver().openOutputStream(uri, "wt")) {
                if (out == null) throw new IOException("No stream");
                started = true;
                OutputStream target = new BufferedOutputStream(out);
                if (password != null) target = ClaudedroidVault.close(target, ClaudedroidVault.newKey(password));
                ClaudedroidBackup.Saved saved = ClaudedroidBackup.write(app, target, projects);
                message = mActivity.getString(R.string.claudedroid_backup_done,
                    mActivity.getResources().getQuantityString(R.plurals.claudedroid_count_chats, saved.chats, saved.chats),
                    Formatter.formatShortFileSize(app, saved.bytes));
            } catch (Exception e) {
                Logger.logStackTraceWithMessage(LOG_TAG, "Backup failed", e);
                message = null;
            }
            if (message == null && started) deleteDocument(uri);
            String result = message != null ? message : mActivity.getString(R.string.claudedroid_backup_failed);
            mActivity.runOnUiThread(() -> {
                if (!mActivity.isDestroyed()) progress.dismiss();
                Toast.makeText(app, result, Toast.LENGTH_LONG).show();
            });
        }).start();
    }

    /** Where a backup is read from: twice, to say what it has and to restore it. */
    private interface BackupSource {
        InputStream open() throws Exception;
    }

    /** One with a password is copied here to be read: it has to be checked to its end first. */
    private File closedBackup() {
        return new File(mActivity.getCacheDir(), "restoring.cdvault");
    }

    private void checkBackup(Uri uri) {
        BackupSource source = () -> {
            InputStream in = mActivity.getContentResolver().openInputStream(uri);
            if (in == null) throw new IOException("No stream");
            return new BufferedInputStream(in);
        };
        AlertDialog progress = mActivity.progressDialog(R.string.claudedroid_drive_checking);
        new Thread(() -> {
            boolean closed = false;
            byte[] header = new byte[ClaudedroidVault.HEADER];
            try (InputStream in = source.open()) {
                new DataInputStream(in).readFully(header);
                closed = ClaudedroidVault.isClosed(header);
                if (closed) try (OutputStream copy = new FileOutputStream(closedBackup())) {
                    copy.write(header);
                    byte[] buffer = new byte[64 * 1024];
                    int read;
                    while ((read = in.read(buffer)) != -1) copy.write(buffer, 0, read);
                }
            } catch (Exception e) { // too short, or it cannot be read: it is not one
                Logger.logStackTraceWithMessage(LOG_TAG, "Could not read the backup", e);
                closed = false;
                deleteClosedBackup();
            }
            boolean locked = closed;
            ClaudedroidBackup.Summary found = closed ? null : summary(source);
            mActivity.runOnUiThread(() -> {
                if (mActivity.isFinishing() || mActivity.isDestroyed()) {
                    deleteClosedBackup();
                    return;
                }
                progress.dismiss();
                if (locked) askBackupPassword(header, false);
                else confirmRestore(source, found);
            });
        }).start();
    }

    @Nullable
    private static ClaudedroidBackup.Summary summary(BackupSource source) {
        try (InputStream in = source.open()) {
            return ClaudedroidBackup.read(in);
        } catch (Exception e) {
            return null;
        }
    }

    private void deleteClosedBackup() {
        //noinspection ResultOfMethodCallIgnored
        closedBackup().delete();
    }

    private void askBackupPassword(byte[] header, boolean wrong) {
        EditText field = mActivity.passwordField(R.string.claudedroid_drive_password_hint);
        FrameLayout box = new FrameLayout(mActivity);
        box.setPadding(mActivity.dp(20), mActivity.dp(8), mActivity.dp(20), 0);
        box.addView(field);
        if (wrong) field.setError(mActivity.getString(R.string.claudedroid_drive_password_wrong));
        new AlertDialog.Builder(mActivity)
            .setTitle(R.string.claudedroid_drive_password_ask)
            .setView(box)
            .setPositiveButton(R.string.claudedroid_drive_continue, (d, w) -> openClosedBackup(header, field.getText().toString()))
            .setNegativeButton(android.R.string.cancel, (d, w) -> deleteClosedBackup())
            .setOnCancelListener(d -> deleteClosedBackup())
            .show();
        field.requestFocus();
    }

    private void openClosedBackup(byte[] header, String password) {
        if (password.isEmpty()) {
            askBackupPassword(header, true);
            return;
        }
        AlertDialog progress = mActivity.progressDialog(R.string.claudedroid_drive_checking);
        File file = closedBackup();
        new Thread(() -> {
            ClaudedroidVault.Key opened = null;
            boolean damaged = false;
            try {
                opened = ClaudedroidVault.open(password, header);
            } catch (GeneralSecurityException e) {
                damaged = true;
            }
            ClaudedroidVault.Key key = opened;
            boolean broken = damaged;
            BackupSource source = () -> ClaudedroidVault.open(file, key);
            ClaudedroidBackup.Summary found = key == null ? null : summary(source);
            mActivity.runOnUiThread(() -> {
                if (mActivity.isFinishing() || mActivity.isDestroyed()) {
                    deleteClosedBackup();
                    return;
                }
                progress.dismiss();
                if (key == null && !broken) askBackupPassword(header, true);
                else confirmRestore(source, found);
            });
        }).start();
    }

    /** Says what the backup has and asks before replacing the chats and settings with it. @param found null: it is not one */
    private void confirmRestore(BackupSource source, @Nullable ClaudedroidBackup.Summary found) {
        if (found == null) {
            deleteClosedBackup();
            Toast.makeText(mActivity, R.string.claudedroid_restore_not_backup, Toast.LENGTH_LONG).show();
            return;
        }
        String date = DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT)
            .format(new Date(found.date));
        new AlertDialog.Builder(mActivity)
            .setTitle(R.string.claudedroid_restore_title)
            .setMessage(mActivity.getString(R.string.claudedroid_restore_confirm, date, found.version,
                mActivity.getResources().getQuantityString(R.plurals.claudedroid_count_chats, found.chats, found.chats),
                mActivity.getResources().getQuantityString(R.plurals.claudedroid_count_projects, found.projects, found.projects))
                + (found.projectFiles ? "\n\n" + mActivity.getString(R.string.claudedroid_restore_with_files) : ""))
            .setPositiveButton(R.string.claudedroid_restore_button,
                (d, w) -> ClaudedroidChatActivity.confirmTasksEnd(mActivity, ClaudedroidChat.hasAnyTasks(), () -> restoreBackup(source)))
            .setNegativeButton(android.R.string.cancel, (d, w) -> deleteClosedBackup())
            .setOnCancelListener(d -> deleteClosedBackup())
            .show();
    }

    private void restoreBackup(BackupSource source) {
        // It ends first, with what it had in the background: it would write over what is restored.
        if (!ClaudedroidChat.stopToRestore(mActivity)) {
            deleteClosedBackup();
            Toast.makeText(mActivity, R.string.claudedroid_history_busy, Toast.LENGTH_LONG).show();
            return;
        }
        AlertDialog progress = mActivity.progressDialog(R.string.claudedroid_restore_working);
        Context app = mActivity.getApplicationContext();
        new Thread(() -> {
            int result;
            boolean broken = false;
            try {
                Thread.sleep(ClaudedroidDrive.sWait); // Claude Code writes its own files when it ends: before they are replaced
            } catch (InterruptedException ignored) {}
            try (InputStream in = source.open()) {
                result = ClaudedroidBackup.restore(app, in);
            } catch (Exception e) {
                Logger.logStackTraceWithMessage(LOG_TAG, "Restore failed", e);
                result = ClaudedroidBackup.NOT_BACKUP;
                broken = true;
            }
            deleteClosedBackup();
            int missing = result;
            boolean halfWay = broken;
            mActivity.runOnUiThread(() -> {
                if (!mActivity.isDestroyed()) progress.dismiss();
                // Half way too: what the app had open would be saved over what did come back.
                if (missing != ClaudedroidBackup.NOT_BACKUP || halfWay) {
                    ClaudedroidChat.reload(app);
                    ClaudedroidSchedule.reschedule(app);
                } else {
                    ClaudedroidChat.restoreCancelled();
                }
                if (missing == ClaudedroidBackup.NOT_BACKUP) {
                    Toast.makeText(app, mActivity.getString(R.string.claudedroid_restore_failed), Toast.LENGTH_LONG).show();
                    return;
                }
                String text = mActivity.getString(R.string.claudedroid_restore_done);
                if (missing > 0) text += "\n" + mActivity.getResources().getQuantityString(R.plurals.claudedroid_drive_missing, missing, missing);
                if (!ClaudedroidSchedule.list().isEmpty()) text += "\n" + mActivity.getString(R.string.claudedroid_restore_tasks_off);
                Toast.makeText(app, text, Toast.LENGTH_LONG).show();
                if (!mActivity.isDestroyed()) mActivity.recreate(); // theme, language and the rows follow the restored settings
            });
        }).start();
    }
}
