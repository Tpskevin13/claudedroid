package com.termux.app;

import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.os.IBinder;
import android.os.PowerManager;

import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;

import com.termux.R;

/**
 * Claudedroid: foreground service that keeps the app alive while {@link ClaudedroidInstaller}
 * downloads and installs Claude Code, so the installation continues if the user leaves the app
 * or turns the screen off. It shows the progress notification and holds a partial wake lock.
 */
public class ClaudedroidInstallService extends Service {

    /** Safety limit for the wake lock in case the installation never ends. */
    private static final long WAKE_LOCK_TIMEOUT_MS = 60 * 60 * 1000L;

    private PowerManager.WakeLock mWakeLock;

    /** Asked to start and not in the foreground yet: stopping it then would crash the app (Android 8+). */
    private static boolean sStarting;

    /** Installing tools (git, Python…), after Claude Code: ClaudedroidTools. */
    private static boolean sTools;

    static void setTools(Context context, boolean installing) {
        sTools = installing;
        if (installing) start(context);
        else if (!ClaudedroidInstaller.get().isRunning()) stop(context);
    }

    static void start(Context context) {
        ContextCompat.startForegroundService(context, new Intent(context, ClaudedroidInstallService.class));
        sStarting = true;
    }

    static void stop(Context context) {
        if (sTools) start(context); // they go on, with their notification
        else if (!sStarting) context.stopService(new Intent(context, ClaudedroidInstallService.class));
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        boolean installer = ClaudedroidInstaller.get().isRunning();
        startForeground(ClaudedroidNotifications.PROGRESS_ID, sTools && !installer ? ClaudedroidNotifications.installingTools(this)
            : ClaudedroidNotifications.progress(this, 0, ClaudedroidLocale.getString(this, R.string.claudedroid_step_bootstrap)));
        sStarting = false;
        if (!installer && !sTools) { // ended or cancelled meanwhile
            stopSelf();
            return START_NOT_STICKY;
        }
        if (mWakeLock == null) {
            PowerManager powerManager = (PowerManager) getSystemService(POWER_SERVICE);
            mWakeLock = powerManager.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "claudedroid:install");
            mWakeLock.acquire(WAKE_LOCK_TIMEOUT_MS);
        }
        return START_NOT_STICKY;
    }

    @Override
    public void onDestroy() {
        if (mWakeLock != null && mWakeLock.isHeld()) mWakeLock.release();
        stopForeground(true);
        super.onDestroy();
    }

    @Nullable
    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
