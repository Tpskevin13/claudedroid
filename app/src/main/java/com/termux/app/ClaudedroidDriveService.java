package com.termux.app;

import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import android.widget.Toast;

import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;

import com.termux.R;
import com.termux.shared.logger.Logger;

/**
 * Claudedroid: saves everything in Google Drive, or brings it back (see {@link ClaudedroidDrive}).
 * In the foreground, with its notification: it can take some minutes, and Android would stop it
 * when the app is left.
 */
public final class ClaudedroidDriveService extends Service {

    private static final String LOG_TAG = "ClaudedroidDriveService";
    private static final String ACTION_SAVE = "save", ACTION_RESTORE = "restore";
    private static final String EXTRA_AUTOMATIC = "automatic";
    /** Safety limit for the wake lock. */
    private static final long MAX_MS = 3 * 60 * 60 * 1000L;

    /** What to bring back. The key never goes in an intent. */
    @Nullable private static ClaudedroidDrive.Copy sCopy;
    @Nullable private static ClaudedroidVault.Key sKey;

    private final Handler mHandler = new Handler(Looper.getMainLooper());
    @Nullable private PowerManager.WakeLock mWakeLock;
    private int mLastStart;

    /** @param automatic the daily one: it only speaks when the user has to do something */
    static void save(Context context, boolean automatic) {
        start(context, new Intent(context, ClaudedroidDriveService.class).setAction(ACTION_SAVE).putExtra(EXTRA_AUTOMATIC, automatic));
    }

    /** @param key for a copy closed with a password */
    static void restore(Context context, ClaudedroidDrive.Copy copy, @Nullable ClaudedroidVault.Key key) {
        sCopy = copy;
        sKey = key;
        start(context, new Intent(context, ClaudedroidDriveService.class).setAction(ACTION_RESTORE));
    }

    private static void start(Context context, Intent intent) {
        try {
            ContextCompat.startForegroundService(context, intent);
        } catch (RuntimeException e) { // Android does not always let one start with the app closed
            Logger.logError(LOG_TAG, "Could not start: " + e.getMessage());
        }
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        mLastStart = startId;
        String action = intent == null ? null : intent.getAction();
        boolean automatic = intent != null && intent.getBooleanExtra(EXTRA_AUTOMATIC, false);
        // In the foreground first, always: Android closes an app whose service asked for it and is not.
        showProgress(ClaudedroidDrive.work());
        ClaudedroidDrive.Work work = action == null ? null : ClaudedroidDrive.begin(ACTION_RESTORE.equals(action), automatic);
        if (work == null) { // there is another one, and it goes on; or nothing to do
            if (ClaudedroidDrive.work() == null) stopSelf(startId);
            return START_NOT_STICKY;
        }
        showProgress(work);
        ClaudedroidDrive.setService(() -> {
            if (ClaudedroidDrive.work() == work) showProgress(work);
        });
        if (mWakeLock == null) {
            mWakeLock = ((PowerManager) getSystemService(POWER_SERVICE)).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "claudedroid:drive");
            mWakeLock.setReferenceCounted(false);
        }
        mWakeLock.acquire(MAX_MS);
        ClaudedroidDrive.Copy copy = sCopy;
        ClaudedroidVault.Key key = sKey;
        sCopy = null;
        sKey = null;
        new Thread(() -> run(work, copy, key), "claudedroid-drive").start();
        return START_NOT_STICKY;
    }

    private void showProgress(@Nullable ClaudedroidDrive.Work work) {
        startForeground(ClaudedroidNotifications.DRIVE_ID, ClaudedroidNotifications.drive(this, work != null && work.restoring, work == null ? 0 : work.percent));
    }

    private void run(ClaudedroidDrive.Work work, @Nullable ClaudedroidDrive.Copy copy, @Nullable ClaudedroidVault.Key key) {
        Throwable problem = null;
        int failed = 0;
        try {
            if (!work.restoring) ClaudedroidDrive.save(getApplicationContext(), work.automatic);
            else if (copy != null) failed = ClaudedroidDrive.restore(getApplicationContext(), copy, key);
        } catch (Throwable e) { // whatever it is, the app and its notification go on
            Logger.logStackTraceWithMessage(LOG_TAG, "Could not " + (work.restoring ? "restore" : "save"), e);
            problem = e;
        }
        Throwable result = problem;
        int missing = failed;
        mHandler.post(() -> {
            try {
                ended(work, result, missing);
            } finally {
                ClaudedroidDrive.setService(null);
                if (mWakeLock != null) mWakeLock.release();
                stopForeground(true);
                stopSelf(mLastStart); // not if it was asked for something else meanwhile
            }
        });
    }

    private void ended(ClaudedroidDrive.Work work, @Nullable Throwable problem, int missing) {
        Context app = getApplicationContext();
        boolean cancelled = problem != null && ClaudedroidDrive.isCancel(problem);
        if (work.restoring) {
            if (problem == null) ClaudedroidDrive.restored(app);
            // Left half way: what the app had open would be saved over what did come back.
            else if (ClaudedroidDrive.isReplacing(work)) ClaudedroidChat.reload(app);
            else ClaudedroidChat.get(app).restoreCancelled();
            ClaudedroidDrive.end();
            if (cancelled) return;
            Context context = ClaudedroidLocale.wrap(app); // after restoring: it can have changed the language
            if (problem != null) {
                say(context.getString(R.string.claudedroid_drive_restore_failed), ClaudedroidDrive.message(context, problem));
                return;
            }
            String text = missing == 0 ? "" : context.getResources().getQuantityString(R.plurals.claudedroid_drive_missing, missing, missing);
            if (!ClaudedroidSchedule.list().isEmpty()) text += (text.isEmpty() ? "" : "\n") + context.getString(R.string.claudedroid_restore_tasks_off);
            say(context.getString(R.string.claudedroid_drive_restored), text);
            return;
        }
        boolean news = ClaudedroidDrive.setProblem(app, cancelled ? null : problem);
        ClaudedroidDrive.end();
        Context context = ClaudedroidLocale.wrap(app);
        if (problem == null) {
            if (!work.automatic) say(context.getString(R.string.claudedroid_drive_saved), "");
        } else if (!cancelled) {
            if (work.automatic && ClaudedroidDrive.isWorthRetrying(problem)) ClaudedroidDrive.again(app);
            if (!work.automatic || news && ClaudedroidDrive.isForUser(problem))
                say(context.getString(R.string.claudedroid_drive_save_failed), ClaudedroidDrive.message(context, problem));
        }
    }

    /** On the page, or with a notification when the user is somewhere else. */
    private void say(String title, String text) {
        if (ClaudedroidDrive.isPageOnView()) Toast.makeText(getApplicationContext(), text.isEmpty() ? title : title + "\n" + text, Toast.LENGTH_LONG).show();
        else ClaudedroidNotifications.notifyDrive(this, title, text);
    }

    @Override
    public void onDestroy() {
        if (mWakeLock != null && mWakeLock.isHeld()) mWakeLock.release();
        super.onDestroy();
    }

    @Nullable
    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
