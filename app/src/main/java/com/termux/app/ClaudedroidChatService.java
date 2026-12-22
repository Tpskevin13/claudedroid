package com.termux.app;

import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;

import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;

/**
 * Claudedroid: foreground service that keeps the app alive while Claude answers, so a long task
 * keeps going when the user leaves the app or turns the screen off. It shows the silent
 * "Claude is working" notification and holds a partial wake lock. It also runs while Remote Control
 * is on ({@link ClaudedroidRemote}), then with that notification instead.
 */
public class ClaudedroidChatService extends Service {

    /** Safety limit for the wake lock in case an answer never ends. */
    private static final long WAKE_LOCK_TIMEOUT_MS = 60 * 60 * 1000L;

    private PowerManager.WakeLock mWakeLock;

    /** Runs while Claude answers or Remote Control is on; stops when neither is. */
    static void update(Context context) {
        if (isNeeded(context)) {
            ContextCompat.startForegroundService(context, new Intent(context, ClaudedroidChatService.class));
            sStarting = true;
        } else if (!sStarting) {
            context.stopService(new Intent(context, ClaudedroidChatService.class));
        }
    }

    /** Asked to start and not in the foreground yet: stopping it then would crash the app (Android 8+). */
    private static boolean sStarting;

    private static boolean isNeeded(Context context) {
        return ClaudedroidChat.get(context).isBusy() || isLinked();
    }

    /** Used from another device: it has to answer at any time, for as long as it is on. */
    private static boolean isLinked() {
        return ClaudedroidRemote.isRunning() || ClaudedroidWebLink.isRunning() || ClaudedroidPc.isRunning();
    }

    private final Handler mHandler = new Handler(Looper.getMainLooper());
    /** The wake lock ends by itself after a while: renewed before that while a link is on. */
    private final Runnable mRenew = this::holdWakeLock;

    private void holdWakeLock() {
        if (mWakeLock == null) {
            PowerManager powerManager = (PowerManager) getSystemService(POWER_SERVICE);
            mWakeLock = powerManager.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "claudedroid:chat");
            mWakeLock.setReferenceCounted(false);
        }
        mWakeLock.acquire(WAKE_LOCK_TIMEOUT_MS);
        mHandler.removeCallbacks(mRenew);
        if (isLinked()) mHandler.postDelayed(mRenew, WAKE_LOCK_TIMEOUT_MS / 2);
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        // The web link's notification comes first: it is how to stop it from anywhere.
        startForeground(ClaudedroidNotifications.WORKING_ID, ClaudedroidWebLink.isRunning() ? ClaudedroidNotifications.webLink(this)
            : ClaudedroidPc.isRunning() && !ClaudedroidChat.get(this).isBusy() ? ClaudedroidNotifications.pc(this)
            : ClaudedroidChat.get(this).isBusy() || !ClaudedroidRemote.isRunning()
            ? ClaudedroidNotifications.working(this) : ClaudedroidNotifications.remote(this));
        sStarting = false;
        if (!isNeeded(this)) { // ended meanwhile
            stopSelf();
            return START_NOT_STICKY;
        }
        holdWakeLock();
        return START_NOT_STICKY;
    }

    @Override
    public void onDestroy() {
        mHandler.removeCallbacks(mRenew);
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
