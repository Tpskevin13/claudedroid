package com.termux.app;

import android.app.Notification;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.os.Build;

import androidx.core.app.NotificationChannelCompat;
import androidx.core.app.NotificationCompat;
import androidx.core.app.NotificationManagerCompat;

import com.termux.R;

/**
 * Claudedroid: notifications for the Claude Code installation.
 * <ul>
 *   <li>Progress (silent channel): shown by {@link ClaudedroidInstallService} while installing.</li>
 *   <li>Done / failed (status channel): only when the install screen is not visible.</li>
 * </ul>
 * Tapping any of them opens {@link ClaudedroidInstallActivity}, which goes to the terminal once
 * Claude Code is installed, or retries the installation otherwise.
 */
final class ClaudedroidNotifications {

    static final int PROGRESS_ID = 1700;
    private static final int STATUS_ID = 1701;
    private static final String CHANNEL_PROGRESS = "claudedroid_install_progress";
    private static final String CHANNEL_STATUS = "claudedroid_install_status";

    private ClaudedroidNotifications() {}

    private static void createChannels(Context context) {
        NotificationManagerCompat manager = NotificationManagerCompat.from(context);
        manager.createNotificationChannel(new NotificationChannelCompat.Builder(CHANNEL_PROGRESS,
            NotificationManagerCompat.IMPORTANCE_LOW)
            .setName(context.getString(R.string.claudedroid_channel_progress)).build());
        manager.createNotificationChannel(new NotificationChannelCompat.Builder(CHANNEL_STATUS,
            NotificationManagerCompat.IMPORTANCE_DEFAULT)
            .setName(context.getString(R.string.claudedroid_channel_status)).build());
    }

    private static PendingIntent openApp(Context context) {
        Intent intent = new Intent(context, ClaudedroidInstallActivity.class)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        int flags = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) flags |= PendingIntent.FLAG_IMMUTABLE;
        return PendingIntent.getActivity(context, 0, intent, flags);
    }

    static Notification progress(Context context, int percent, String label) {
        createChannels(context);
        return new NotificationCompat.Builder(context, CHANNEL_PROGRESS)
            .setSmallIcon(R.drawable.ic_service_notification)
            .setContentTitle(context.getString(R.string.claudedroid_notification_installing))
            .setContentText(label)
            .setSubText(percent + "%")
            .setProgress(100, percent, false)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(openApp(context))
            .build();
    }

    /** Updates the progress notification while the foreground service is running. */
    static void updateProgress(Context context, int percent, String label) {
        notify(context, PROGRESS_ID, progress(context, percent, label));
    }

    static void notifyFinished(Context context, boolean success) {
        createChannels(context);
        Notification notification = new NotificationCompat.Builder(context, CHANNEL_STATUS)
            .setSmallIcon(R.drawable.ic_service_notification)
            .setContentTitle(context.getString(success ? R.string.claudedroid_notification_done_title
                : R.string.claudedroid_notification_failed_title))
            .setContentText(context.getString(success ? R.string.claudedroid_notification_done_text
                : R.string.claudedroid_notification_failed_text))
            .setAutoCancel(true)
            .setContentIntent(openApp(context))
            .build();
        notify(context, STATUS_ID, notification);
    }

    static void cancelStatus(Context context) {
        NotificationManagerCompat.from(context).cancel(STATUS_ID);
    }

    @SuppressWarnings("MissingPermission") // Target SDK 28: no POST_NOTIFICATIONS runtime permission.
    private static void notify(Context context, int id, Notification notification) {
        NotificationManagerCompat manager = NotificationManagerCompat.from(context);
        if (manager.areNotificationsEnabled()) manager.notify(id, notification);
    }
}
