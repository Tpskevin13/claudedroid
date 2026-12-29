package com.termux.app;

import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.net.wifi.WifiManager;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;

import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;

/**
 * Claudedroid: foreground service that keeps the app alive while Claude answers or a command it
 * left in the background runs, so they keep going when the user leaves the app or turns the screen off. It shows the silent
 * "Claude is working" notification and holds a partial wake lock. It also runs while Remote Control
 * is on ({@link ClaudedroidRemote}), then with that notification instead.
 */
public class ClaudedroidChatService extends Service {

    /** The wake lock ends by itself after this, in case the app dies: renewed while it is needed. */
    private static final long WAKE_LOCK_TIMEOUT_MS = 60 * 60 * 1000L;

    private PowerManager.WakeLock mWakeLock;
    /** Without it, some phones turn the Wi-Fi off with the screen: Claude would lose its connection. */
    @Nullable private WifiManager.WifiLock mWifiLock;

    /** Runs while Claude works or a link is on; stops when neither is. */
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
        return ClaudedroidChat.isAnyWorking() || isLinked();
    }

    /** Used from another device: it has to answer at any time, for as long as it is on. */
    private static boolean isLinked() {
        return ClaudedroidRemote.isRunning() || ClaudedroidWebLink.isRunning() || ClaudedroidPc.isRunning();
    }

    private final Handler mHandler = new Handler(Looper.getMainLooper());
    private final Runnable mRenew = this::holdWakeLock;

    private void holdWakeLock() {
        if (mWakeLock == null) {
            PowerManager powerManager = (PowerManager) getSystemService(POWER_SERVICE);
            mWakeLock = powerManager.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "claudedroid:chat");
            mWakeLock.setReferenceCounted(false);
        }
        mWakeLock.acquire(WAKE_LOCK_TIMEOUT_MS);
        if (mWifiLock == null) {
            WifiManager wifi = (WifiManager) getApplicationContext().getSystemService(WIFI_SERVICE);
            if (wifi != null) {
                mWifiLock = wifi.createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "claudedroid:chat");
                mWifiLock.setReferenceCounted(false);
            }
        }
        if (mWifiLock != null) mWifiLock.acquire();
        mHandler.removeCallbacks(mRenew);
        mHandler.postDelayed(mRenew, WAKE_LOCK_TIMEOUT_MS / 2);
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        // The web link's notification comes first: it is how to stop it from anywhere.
        ClaudedroidChat chat = ClaudedroidChat.get(this);
        if (intent == null) chat.goOnAfterRestart(); // Android closed the app and starts the service again by itself, before any screen
        startForeground(ClaudedroidNotifications.WORKING_ID, ClaudedroidWebLink.isRunning() ? ClaudedroidNotifications.webLink(this)
            : ClaudedroidChat.isAnyBusy() ? ClaudedroidNotifications.working(this)
            : ClaudedroidPc.isRunning() ? ClaudedroidNotifications.pc(this)
            : ClaudedroidRemote.isRunning() ? ClaudedroidNotifications.remote(this)
            : ClaudedroidChat.hasAnyTasks() ? ClaudedroidNotifications.tasks(this, ClaudedroidChat.getAllTasks())
            : ClaudedroidNotifications.working(this));
        sStarting = false;
        if (!isNeeded(this)) { // ended meanwhile
            stopSelf();
            return START_NOT_STICKY;
        }
        holdWakeLock();
        return ClaudedroidOptions.isGoOn(this) ? START_STICKY : START_NOT_STICKY;
    }

    @Override
    public void onDestroy() {
        mHandler.removeCallbacks(mRenew);
        if (mWakeLock != null && mWakeLock.isHeld()) mWakeLock.release();
        if (mWifiLock != null && mWifiLock.isHeld()) mWifiLock.release();
        ClaudedroidPhone.letScreenSleep();
        stopForeground(true);
        super.onDestroy();
    }

    @Nullable
    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
