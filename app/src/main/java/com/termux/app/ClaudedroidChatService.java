package com.termux.app;

import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.os.IBinder;
import android.os.PowerManager;

import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;

/**
 * Claudedroid: foreground service that keeps the app alive while Claude answers, so a long task
 * keeps going when the user leaves the app or turns the screen off. It shows the silent
 * "Claude is working" notification and holds a partial wake lock. {@link ClaudedroidChat} starts
 * it when a message is sent and stops it when the answer ends.
 */
public class ClaudedroidChatService extends Service {

    /** Safety limit for the wake lock in case an answer never ends. */
    private static final long WAKE_LOCK_TIMEOUT_MS = 60 * 60 * 1000L;

    private PowerManager.WakeLock mWakeLock;

    static void start(Context context) {
        ContextCompat.startForegroundService(context, new Intent(context, ClaudedroidChatService.class));
    }

    static void stop(Context context) {
        context.stopService(new Intent(context, ClaudedroidChatService.class));
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        startForeground(ClaudedroidNotifications.WORKING_ID, ClaudedroidNotifications.working(this));
        if (mWakeLock == null) {
            PowerManager powerManager = (PowerManager) getSystemService(POWER_SERVICE);
            mWakeLock = powerManager.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "claudedroid:chat");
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
