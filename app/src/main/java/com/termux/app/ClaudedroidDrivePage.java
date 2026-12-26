package com.termux.app;

import android.Manifest;
import android.accounts.AccountManager;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.os.Build;
import android.text.InputType;
import android.text.format.Formatter;
import android.view.View;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.Nullable;
import androidx.core.util.Consumer;

import com.termux.R;

import java.util.List;
import java.util.concurrent.Callable;

/**
 * Claudedroid: Settings › Google Drive (see {@link ClaudedroidDrive}): sign in, save everything,
 * bring it back. The setup opens it too, only to recover a copy: it closes when that is done.
 */
final class ClaudedroidDrivePage {

    private static final int REQUEST_ACCOUNT = 1821;
    private static final int REQUEST_STORAGE = 1822;

    private final ClaudedroidSettingsActivity mActivity;
    private final boolean mSetup;
    /** "Save now": also how it goes. */
    private TextView mSaveTitle, mSaveText;
    /** What waits for the answer about the storage permission. */
    @Nullable private Runnable mAfterStorage;

    ClaudedroidDrivePage(ClaudedroidSettingsActivity activity, boolean setup) {
        mActivity = activity;
        mSetup = setup;
    }

    void build() {
        mSaveTitle = mSaveText = null;
        mActivity.section(0);
        if (!ClaudedroidDrive.isSignedIn(mActivity)) {
            mActivity.row(R.drawable.claudedroid_ic_cloud, text(R.string.claudedroid_drive_sign_in), text(R.string.claudedroid_drive_sign_in_text), v -> chooseAccount());
            mActivity.note(text(R.string.claudedroid_drive_what));
            return;
        }
        boolean again = ClaudedroidDrive.needsSignIn(mActivity);
        mActivity.row(R.drawable.claudedroid_ic_cloud, ClaudedroidDrive.account(mActivity),
            text(again ? R.string.claudedroid_drive_sign_in_again : R.string.claudedroid_drive_signed_in),
            v -> {
                if (again) chooseAccount(); // that one may not be in the phone any more
                else askSignOut();
            });
        View save = mActivity.row(R.drawable.claudedroid_ic_share, "", "", v -> saveOrCancel());
        mSaveTitle = save.findViewWithTag("title");
        mSaveText = save.findViewWithTag("text");
        mActivity.row(R.drawable.claudedroid_ic_update, text(R.string.claudedroid_drive_recover), text(R.string.claudedroid_drive_recover_text), v -> recover());

        mActivity.section(0);
        View auto = mActivity.row(R.drawable.claudedroid_ic_calendar, text(R.string.claudedroid_drive_auto), autoName(ClaudedroidDrive.auto(mActivity)), null);
        mActivity.setClick(auto, v -> chooseAuto(auto.findViewWithTag("text")));
        mActivity.toggle(R.drawable.claudedroid_ic_folder, text(R.string.claudedroid_drive_projects), text(R.string.claudedroid_drive_projects_text),
            ClaudedroidDrive.withProjects(mActivity), on -> {
                ClaudedroidDrive.setWithProjects(mActivity, on);
                return true;
            });
        boolean closed = ClaudedroidDrive.hasPassword(mActivity);
        View password = mActivity.row(R.drawable.claudedroid_ic_lock, text(R.string.claudedroid_drive_password),
            text(closed ? R.string.claudedroid_drive_password_on : R.string.claudedroid_drive_password_off), v -> askPassword());
        if (!closed) ((TextView) password.findViewWithTag("text")).setTextColor(ClaudedroidTheme.accent(mActivity)); // it is worth it
        mActivity.note(text(R.string.claudedroid_drive_what));
        update();
    }

    private String text(int id) {
        return mActivity.getString(id);
    }

    private void toast(CharSequence text) {
        Toast.makeText(mActivity, text, Toast.LENGTH_LONG).show();
    }

    private AlertDialog.Builder dialog(int title) {
        return new AlertDialog.Builder(mActivity).setTitle(title).setNegativeButton(R.string.claudedroid_chat_cancel, null);
    }

    // ---------------------------------------------------------------- with the activity

    void onResume() {
        ClaudedroidDrive.setPage(this::update);
        if (mSaveText != null) update();
    }

    void onPause() {
        ClaudedroidDrive.setPage(null);
        // Not right after signing in: Android can call the first automatic copy at once, and recovering one goes before.
        ClaudedroidDrive.schedule(mActivity);
    }

    void onActivityResult(int request, int result, @Nullable Intent data) {
        String account = data == null ? null : data.getStringExtra(AccountManager.KEY_ACCOUNT_NAME);
        if (request == REQUEST_ACCOUNT && result == Activity.RESULT_OK && account != null) signIn(account);
    }

    void onPermissions(int request) {
        Runnable next = mAfterStorage;
        mAfterStorage = null;
        if (request == REQUEST_STORAGE && next != null) next.run(); // allowed or not: the rest comes back anyway
    }

    /** How the work goes, or how it ended. */
    private void update() {
        if (mActivity.isFinishing() || mActivity.isDestroyed()) return;
        ClaudedroidDrive.Work work = ClaudedroidDrive.work();
        if (work == null && ClaudedroidDrive.takeRestored()) { // theme, language and accounts are the copy's
            mActivity.setResult(Activity.RESULT_OK);
            if (mSetup) mActivity.finish();
            else mActivity.recreate();
            return;
        }
        if (mSaveText == null) return;
        if (work == null) {
            mSaveTitle.setText(R.string.claudedroid_drive_save);
            mSaveText.setText(ClaudedroidDrive.describe(mActivity));
        } else {
            mSaveTitle.setText(mActivity.getString(work.restoring ? R.string.claudedroid_drive_restoring : R.string.claudedroid_drive_saving, work.percent));
            mSaveText.setText(R.string.claudedroid_drive_working);
        }
    }

    // ---------------------------------------------------------------- the account

    private void chooseAccount() {
        try {
            if (!ClaudedroidDrive.isAvailable(mActivity)) throw new android.content.ActivityNotFoundException();
            mActivity.startActivityForResult(ClaudedroidDrive.chooseAccount(), REQUEST_ACCOUNT);
        } catch (android.content.ActivityNotFoundException e) {
            new AlertDialog.Builder(mActivity).setMessage(R.string.claudedroid_drive_no_google)
                .setPositiveButton(android.R.string.ok, null).show();
        }
    }

    private void signIn(String account) {
        AlertDialog progress = mActivity.progressDialog(R.string.claudedroid_drive_signing_in);
        progress.setCancelable(true); // Google's screen may never answer
        ClaudedroidDrive.signIn(mActivity, account, problem -> {
            if (mActivity.isFinishing() || mActivity.isDestroyed()) return;
            progress.dismiss();
            if (problem == null) {
                mActivity.rebuild();
                afterSignIn();
            } else if (!ClaudedroidDrive.isCancel(problem)) {
                new AlertDialog.Builder(mActivity).setTitle(R.string.claudedroid_drive_sign_in)
                    .setMessage(ClaudedroidDrive.message(mActivity, problem)).setPositiveButton(android.R.string.ok, null).show();
            }
        });
    }

    /** With copies of another phone (or in the setup) recovering goes first; without any, the first one is made. */
    private void afterSignIn() {
        if (mSetup) {
            recover();
            return;
        }
        background(R.string.claudedroid_drive_looking, () -> ClaudedroidDrive.copies(mActivity), copies -> {
            if (copies.isEmpty()) {
                askFirst();
                return;
            }
            for (ClaudedroidDrive.Copy copy : copies) if (ClaudedroidDrive.isMine(mActivity, copy)) return;
            new AlertDialog.Builder(mActivity).setMessage(R.string.claudedroid_drive_found)
                .setPositiveButton(R.string.claudedroid_drive_recover, (d, w) -> showCopies(copies))
                .setNegativeButton(R.string.claudedroid_drive_not_now, null).show();
        });
    }

    /** Before anything goes up: what the copies have, and that a password closes them. */
    private void askFirst() {
        if (ClaudedroidDrive.hasPassword(mActivity)) {
            save();
            return;
        }
        new AlertDialog.Builder(mActivity).setTitle(R.string.claudedroid_drive_first_title).setMessage(R.string.claudedroid_drive_first_text)
            .setCancelable(false)
            .setPositiveButton(R.string.claudedroid_drive_first_password, (d, w) -> askPassword())
            .setNegativeButton(R.string.claudedroid_drive_first_without, (d, w) -> save()).show();
    }

    private void askSignOut() {
        CheckBox delete = new CheckBox(mActivity);
        delete.setText(R.string.claudedroid_drive_sign_out_delete);
        delete.setTextColor(ClaudedroidTheme.color(mActivity, R.attr.cdText));
        dialog(R.string.claudedroid_drive_sign_out).setMessage(R.string.claudedroid_drive_sign_out_text).setView(padded(delete))
            .setPositiveButton(R.string.claudedroid_drive_sign_out_button, (d, w) -> {
                if (ClaudedroidDrive.work() != null) {
                    toast(text(R.string.claudedroid_drive_busy));
                    return;
                }
                boolean all = delete.isChecked();
                background(all ? R.string.claudedroid_drive_deleting : R.string.claudedroid_drive_signing_out, () -> {
                    ClaudedroidDrive.signOut(mActivity.getApplicationContext(), all);
                    return true;
                }, done -> mActivity.rebuild());
            }).show();
    }

    // ---------------------------------------------------------------- saving

    private void saveOrCancel() {
        if (ClaudedroidDrive.work() == null) {
            save();
            return;
        }
        new AlertDialog.Builder(mActivity).setMessage(R.string.claudedroid_drive_cancel_ask)
            .setPositiveButton(R.string.claudedroid_drive_cancel_yes, (d, w) -> {
                if (!ClaudedroidDrive.cancel() && ClaudedroidDrive.work() != null) toast(text(R.string.claudedroid_drive_cancel_late));
            })
            .setNegativeButton(R.string.claudedroid_drive_cancel_no, null).show();
    }

    private void save() {
        if (!ClaudedroidDrive.isMetered(mActivity)) {
            ClaudedroidDriveService.save(mActivity, false);
            return;
        }
        dialog(R.string.claudedroid_drive_save).setMessage(R.string.claudedroid_drive_mobile)
            .setPositiveButton(R.string.claudedroid_drive_save, (d, w) -> ClaudedroidDriveService.save(mActivity, false)).show();
    }

    private String autoName(String when) {
        return text(ClaudedroidDrive.OFF.equals(when) ? R.string.claudedroid_drive_auto_off
            : ClaudedroidDrive.ANY.equals(when) ? R.string.claudedroid_drive_auto_any : R.string.claudedroid_drive_auto_wifi);
    }

    private void chooseAuto(TextView status) {
        ClaudedroidSheet sheet = new ClaudedroidSheet(mActivity, text(R.string.claudedroid_drive_auto));
        for (String when : new String[]{ClaudedroidDrive.WIFI, ClaudedroidDrive.ANY, ClaudedroidDrive.OFF})
            sheet.option(autoName(when), null, when.equals(ClaudedroidDrive.auto(mActivity)), () -> {
                ClaudedroidDrive.setAuto(mActivity, when);
                status.setText(autoName(when));
            });
        sheet.show();
    }

    // ---------------------------------------------------------------- the password

    private void askPassword() {
        if (ClaudedroidDrive.work() != null) {
            toast(text(R.string.claudedroid_drive_busy));
            return;
        }
        EditText first = passwordField(R.string.claudedroid_drive_password_hint), second = passwordField(R.string.claudedroid_drive_password_repeat);
        AlertDialog.Builder builder = dialog(R.string.claudedroid_drive_password).setMessage(R.string.claudedroid_drive_password_text)
            .setView(padded(first, second)).setPositiveButton(R.string.claudedroid_drive_password_use, null);
        if (ClaudedroidDrive.hasPassword(mActivity))
            builder.setNeutralButton(R.string.claudedroid_drive_password_remove, (d, w) -> setPassword(null));
        AlertDialog dialog = builder.show();
        // Set apart from the builder: the dialog stays when the passwords are not right.
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            String password = first.getText().toString();
            if (password.length() < ClaudedroidDrive.MIN_PASSWORD) first.setError(text(R.string.claudedroid_drive_password_short));
            else if (!password.equals(second.getText().toString())) second.setError(text(R.string.claudedroid_drive_password_different));
            else {
                dialog.dismiss();
                setPassword(password);
            }
        });
    }

    /** And a copy with it at once, which takes the place of the ones without it. */
    private void setPassword(@Nullable String password) {
        background(R.string.claudedroid_drive_checking, () -> {
            ClaudedroidDrive.setPassword(mActivity, password);
            return true;
        }, done -> {
            mActivity.rebuild();
            save();
        });
    }

    private EditText passwordField(int hint) {
        EditText field = new EditText(mActivity);
        field.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        field.setHint(hint);
        field.setTextColor(ClaudedroidTheme.color(mActivity, R.attr.cdText));
        field.setHintTextColor(ClaudedroidTheme.color(mActivity, R.attr.cdTextSecondary));
        return field;
    }

    private View padded(View... views) {
        LinearLayout box = new LinearLayout(mActivity);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(mActivity.dp(20), mActivity.dp(8), mActivity.dp(20), 0);
        for (View view : views) box.addView(view, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        return box;
    }

    // ---------------------------------------------------------------- recovering

    private void recover() {
        if (ClaudedroidDrive.work() != null) toast(text(R.string.claudedroid_drive_busy));
        else background(R.string.claudedroid_drive_looking, () -> ClaudedroidDrive.copies(mActivity), this::showCopies);
    }

    private void showCopies(List<ClaudedroidDrive.Copy> copies) {
        if (copies.isEmpty()) {
            new AlertDialog.Builder(mActivity).setMessage(text(R.string.claudedroid_drive_none)
                + (mSetup ? "\n\n" + text(R.string.claudedroid_drive_none_password) : "")).setPositiveButton(android.R.string.ok, null).show();
            return;
        }
        ClaudedroidSheet sheet = new ClaudedroidSheet(mActivity, text(R.string.claudedroid_drive_recover));
        String mine = ClaudedroidDrive.phone(mActivity);
        for (ClaudedroidDrive.Copy copy : copies)
            sheet.option(copy.phone.equals(mine) ? mActivity.getString(R.string.claudedroid_drive_this_phone, copy.model) : copy.model,
                ClaudedroidDrive.when(mActivity, copy.date) + " · " + count(R.plurals.claudedroid_count_chats, copy.chats) + " · "
                    + Formatter.formatShortFileSize(mActivity, copy.entry.bytes) + (copy.isClosed() ? " · " + text(R.string.claudedroid_drive_locked) : ""),
                false, () -> askRestore(copy)).icon(R.drawable.claudedroid_ic_cloud);
        sheet.show();
    }

    private String count(int plural, int count) {
        return mActivity.getResources().getQuantityString(plural, count, count);
    }

    private void askRestore(ClaudedroidDrive.Copy copy) {
        String message = mActivity.getString(R.string.claudedroid_drive_restore_ask, copy.model, ClaudedroidDrive.when(mActivity, copy.date), copy.version,
            count(R.plurals.claudedroid_count_chats, copy.chats), count(R.plurals.claudedroid_count_projects, copy.projects));
        if (!copy.phone.equals(ClaudedroidDrive.phone(mActivity))) message += "\n\n" + text(R.string.claudedroid_drive_restore_two);
        dialog(R.string.claudedroid_drive_recover).setMessage(message)
            .setPositiveButton(R.string.claudedroid_drive_recover_button, (d, w) -> {
                if (ClaudedroidChat.isAnyBusy()) toast(text(R.string.claudedroid_history_busy));
                else ClaudedroidChatActivity.confirmTasksEnd(mActivity, ClaudedroidChat.hasAnyTasks(), () -> askStorage(() -> unlock(copy)));
            })
            .setNeutralButton(R.string.claudedroid_drive_delete, (d, w) -> askDelete(copy)).show();
    }

    private void askDelete(ClaudedroidDrive.Copy copy) {
        dialog(R.string.claudedroid_drive_delete).setMessage(R.string.claudedroid_drive_delete_ask)
            .setPositiveButton(R.string.claudedroid_history_delete, (d, w) -> background(R.string.claudedroid_drive_deleting, () -> {
                ClaudedroidDrive.delete(mActivity, copy);
                return true;
            }, done -> {
                toast(text(R.string.claudedroid_drive_deleted));
                if (mSaveText != null) update();
            })).show();
    }

    /** The projects' files and the attachments are in the phone's storage: without the permission they would not come back. */
    private void askStorage(Runnable next) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M || ClaudedroidStorage.isAvailable()) {
            next.run();
            return;
        }
        new AlertDialog.Builder(mActivity).setMessage(R.string.claudedroid_drive_storage)
            .setPositiveButton(R.string.claudedroid_drive_continue, (d, w) -> {
                mAfterStorage = next;
                mActivity.requestPermissions(new String[]{Manifest.permission.READ_EXTERNAL_STORAGE, Manifest.permission.WRITE_EXTERNAL_STORAGE}, REQUEST_STORAGE);
            })
            .setNegativeButton(R.string.claudedroid_chat_cancel, null).show();
    }

    private void unlock(ClaudedroidDrive.Copy copy) {
        if (!copy.isClosed()) {
            restore(copy, null);
            return;
        }
        background(R.string.claudedroid_drive_checking, () -> Unlocked.with(ClaudedroidDrive.unlock(mActivity, copy, null)), unlocked -> {
            if (unlocked.key != null) restore(copy, unlocked.key); // the password of this phone's copies
            else askCopyPassword(copy, false);
        });
    }

    private void askCopyPassword(ClaudedroidDrive.Copy copy, boolean wrong) {
        EditText field = passwordField(R.string.claudedroid_drive_password_hint);
        if (wrong) field.setError(text(R.string.claudedroid_drive_password_wrong));
        dialog(R.string.claudedroid_drive_password_ask).setView(padded(field))
            .setPositiveButton(R.string.claudedroid_drive_continue, (d, w) -> {
                String password = field.getText().toString();
                if (password.isEmpty()) return;
                background(R.string.claudedroid_drive_checking, () -> Unlocked.with(ClaudedroidDrive.unlock(mActivity, copy, password)), unlocked -> {
                    if (unlocked.key != null) restore(copy, unlocked.key);
                    else askCopyPassword(copy, true);
                });
            }).show();
        field.requestFocus();
    }

    /** A key, or that there is none: "background" takes a null as a failure. */
    private static final class Unlocked {
        @Nullable final ClaudedroidVault.Key key;

        private Unlocked(@Nullable ClaudedroidVault.Key key) {
            this.key = key;
        }

        static Unlocked with(@Nullable ClaudedroidVault.Key key) {
            return new Unlocked(key);
        }
    }

    private void restore(ClaudedroidDrive.Copy copy, @Nullable ClaudedroidVault.Key key) {
        if (ClaudedroidDrive.work() != null) { // the automatic one started meanwhile
            toast(text(R.string.claudedroid_drive_busy));
            return;
        }
        mActivity.scrollUp(); // to see how it goes
        ClaudedroidDriveService.restore(mActivity, copy, key);
    }

    // ---------------------------------------------------------------- helpers

    /** Runs something slow with a "please wait", then goes on with its result; or tells why it could not. */
    private <T> void background(int message, Callable<T> work, Consumer<T> then) {
        AlertDialog progress = mActivity.progressDialog(message);
        progress.setCancelable(true);
        boolean[] left = {false};
        progress.setOnCancelListener(d -> left[0] = true);
        new Thread(() -> {
            T result = null;
            Throwable problem = null;
            try {
                result = work.call();
            } catch (Exception e) {
                com.termux.shared.logger.Logger.logStackTraceWithMessage("ClaudedroidDrivePage", "Failed", e);
                problem = e;
            }
            T value = result;
            Throwable failure = problem;
            mActivity.runOnUiThread(() -> {
                if (mActivity.isFinishing() || mActivity.isDestroyed() || left[0]) return;
                progress.dismiss();
                if (failure == null) then.accept(value);
                else new AlertDialog.Builder(mActivity).setMessage(ClaudedroidDrive.message(mActivity, failure))
                    .setPositiveButton(android.R.string.ok, null).show();
            });
        }, "claudedroid-drive-page").start();
    }
}
