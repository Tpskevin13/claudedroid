package com.termux.app;

import android.app.Notification;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.os.Build;

import androidx.annotation.Nullable;
import androidx.core.app.NotificationChannelCompat;
import androidx.core.app.NotificationCompat;
import androidx.core.app.NotificationManagerCompat;

import com.termux.R;

/**
 * Claudedroid notifications.
 * <ul>
 *   <li>Installation progress (silent channel): shown by {@link ClaudedroidInstallService}.</li>
 *   <li>Installation done / failed (status channel): only when the install screen is not visible.</li>
 *   <li>Chat (high importance, heads-up): Claude replied, Claude asks for a permission (with Allow /
 *   Deny buttons), login finished. Only while the app is not on screen.</li>
 *   <li>Claude is working (silent channel): shown by {@link ClaudedroidChatService}.</li>
 * </ul>
 */
final class ClaudedroidNotifications {

    static final int PROGRESS_ID = 1700;
    private static final int STATUS_ID = 1701;
    static final int WORKING_ID = 1702;
    private static final int REPLY_ID = 1703;
    static final int PERMISSION_ID = 1704;
    private static final int LOGIN_ID = 1705;
    private static final int PHONE_ID = 1706;
    private static final String CHANNEL_PROGRESS = "claudedroid_install_progress";
    private static final String CHANNEL_STATUS = "claudedroid_install_status";
    private static final String CHANNEL_CHAT = "claudedroid_chat";
    private static final String CHANNEL_WORKING = "claudedroid_working";
    private static final String CHANNEL_UPDATES = "claudedroid_updates";
    private static final int UPDATE_ID = 1707;
    static final int SCHEDULE_ID = 1708;
    private static final int SCHEDULE_DONE_ID = 1709;
    private static final int TASK_END_ID = 1710;
    static final int DRIVE_ID = 1711;
    private static final int DRIVE_DONE_ID = 1712;
    private static final String CHANNEL_DRIVE = "claudedroid_drive";
    private static final int USAGE_ID = 1713;
    private static final int PLAN_BACK_ID = 1714;
    private static final int MONTH_ID = 1715;
    private static final String CHANNEL_USAGE = "claudedroid_usage";

    private ClaudedroidNotifications() {}

    private static void createChannels(Context context) {
        NotificationManagerCompat manager = NotificationManagerCompat.from(context);
        manager.createNotificationChannel(new NotificationChannelCompat.Builder(CHANNEL_PROGRESS,
            NotificationManagerCompat.IMPORTANCE_LOW)
            .setName(ClaudedroidLocale.getString(context, R.string.claudedroid_channel_progress)).build());
        manager.createNotificationChannel(new NotificationChannelCompat.Builder(CHANNEL_STATUS,
            NotificationManagerCompat.IMPORTANCE_DEFAULT)
            .setName(ClaudedroidLocale.getString(context, R.string.claudedroid_channel_status)).build());
        manager.createNotificationChannel(new NotificationChannelCompat.Builder(CHANNEL_CHAT,
            NotificationManagerCompat.IMPORTANCE_HIGH)
            .setName(ClaudedroidLocale.getString(context, R.string.claudedroid_channel_chat)).build());
        manager.createNotificationChannel(new NotificationChannelCompat.Builder(CHANNEL_WORKING,
            NotificationManagerCompat.IMPORTANCE_LOW)
            .setName(ClaudedroidLocale.getString(context, R.string.claudedroid_channel_working)).build());
        manager.createNotificationChannel(new NotificationChannelCompat.Builder(CHANNEL_UPDATES,
            NotificationManagerCompat.IMPORTANCE_DEFAULT)
            .setName(ClaudedroidLocale.getString(context, R.string.claudedroid_channel_updates)).build());
        manager.createNotificationChannel(new NotificationChannelCompat.Builder(CHANNEL_DRIVE,
            NotificationManagerCompat.IMPORTANCE_DEFAULT)
            .setName(ClaudedroidLocale.getString(context, R.string.claudedroid_page_drive)).build());
        manager.createNotificationChannel(new NotificationChannelCompat.Builder(CHANNEL_USAGE,
            NotificationManagerCompat.IMPORTANCE_DEFAULT)
            .setName(ClaudedroidLocale.getString(context, R.string.claudedroid_usage_day_limit)).build());
    }

    /** Today went over the limit that the user chose. */
    static void notifyUsage(Context context, String text) {
        notifyUsage(context, R.string.claudedroid_usage_passed_title, text);
    }

    /** The month is near its limit, or over it. Apart from the one of the day: both can be there. */
    static void notifyMonth(Context context, int title, String text) {
        notifyUsage(context, MONTH_ID, title, text);
    }

    /** Little is left of the plan's 5 hours or week. */
    static void notifyPlan(Context context, String text) {
        notifyUsage(context, R.string.claudedroid_plan_title, text);
    }

    /** A used-up plan limit has come back: the user can go on. */
    static void notifyPlanBack(Context context) {
        createChannels(context);
        Intent intent = new Intent(context, ClaudedroidChatActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        notify(context, PLAN_BACK_ID, new NotificationCompat.Builder(context, CHANNEL_USAGE)
            .setSmallIcon(R.drawable.ic_service_notification)
            .setContentTitle(ClaudedroidLocale.getString(context, R.string.claudedroid_plan_back_title))
            .setContentText(ClaudedroidLocale.getString(context, R.string.claudedroid_plan_back_text))
            .setContentIntent(PendingIntent.getActivity(context, 10, intent, immutable(PendingIntent.FLAG_UPDATE_CURRENT)))
            .setAutoCancel(true)
            .build());
    }

    private static void notifyUsage(Context context, int title, String text) {
        notifyUsage(context, USAGE_ID, title, text);
    }

    private static void notifyUsage(Context context, int id, int title, String text) {
        createChannels(context);
        Intent intent = new Intent(context, ClaudedroidUsageActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        notify(context, id, new NotificationCompat.Builder(context, CHANNEL_USAGE)
            .setSmallIcon(R.drawable.ic_service_notification)
            .setContentTitle(ClaudedroidLocale.getString(context, title))
            .setContentText(text)
            .setContentIntent(PendingIntent.getActivity(context, 9, intent, immutable(PendingIntent.FLAG_UPDATE_CURRENT)))
            .setAutoCancel(true)
            .build());
    }

    /** Saving everything in Google Drive, or bringing it back. */
    static Notification drive(Context context, boolean restoring, int percent) {
        createChannels(context);
        return new NotificationCompat.Builder(context, CHANNEL_DRIVE)
            .setSmallIcon(R.drawable.ic_service_notification)
            .setContentTitle(ClaudedroidLocale.getString(context, restoring ? R.string.claudedroid_drive_restoring : R.string.claudedroid_drive_saving, percent))
            .setContentText(ClaudedroidLocale.getString(context, R.string.claudedroid_page_drive))
            .setProgress(100, percent, percent == 0)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setContentIntent(openDrive(context))
            .addAction(0, ClaudedroidLocale.getString(context, R.string.claudedroid_chat_cancel), ClaudedroidChatReceiver.cancelDrive(context))
            .build();
    }

    static void notifyDrive(Context context, String title, String text) {
        createChannels(context);
        notify(context, DRIVE_DONE_ID, new NotificationCompat.Builder(context, CHANNEL_DRIVE)
            .setSmallIcon(R.drawable.ic_service_notification)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(new NotificationCompat.BigTextStyle().bigText(text))
            .setContentIntent(openDrive(context))
            .setAutoCancel(true)
            .build());
    }

    private static PendingIntent openDrive(Context context) {
        Intent intent = new Intent(context, ClaudedroidSettingsActivity.class)
            .putExtra(ClaudedroidSettingsActivity.EXTRA_SECTION, ClaudedroidSettingsActivity.SECTION_DRIVE)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        return PendingIntent.getActivity(context, 8, intent, immutable(PendingIntent.FLAG_UPDATE_CURRENT));
    }

    /** The automatic update downloaded a new version: tapping opens Settings, which installs it. */
    static void notifyUpdateReady(Context context, String tag, java.io.File apk) {
        createChannels(context);
        Intent intent = new Intent(context, ClaudedroidSettingsActivity.class)
            .putExtra(ClaudedroidSettingsActivity.EXTRA_INSTALL_UPDATE, true)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        notify(context, UPDATE_ID, new NotificationCompat.Builder(context, CHANNEL_UPDATES)
            .setSmallIcon(R.drawable.ic_service_notification)
            .setContentTitle(ClaudedroidLocale.getString(context, R.string.claudedroid_update_ready_title, tag))
            .setContentText(ClaudedroidLocale.getString(context, R.string.claudedroid_update_ready_text))
            .setContentIntent(PendingIntent.getActivity(context, 7, intent, immutable(PendingIntent.FLAG_UPDATE_CURRENT)))
            .setAutoCancel(true)
            .build());
    }

    /** A scheduled task is running (the foreground service's notification). */
    static Notification scheduleRunning(Context context, String title) {
        createChannels(context);
        return new NotificationCompat.Builder(context, CHANNEL_WORKING)
            .setSmallIcon(R.drawable.ic_service_notification)
            .setContentTitle(ClaudedroidLocale.getString(context, R.string.claudedroid_schedule_running))
            .setContentText(title)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(resumeApp(context))
            .build();
    }

    /** A scheduled task ended: its answer (also kept in the project's chats). */
    static void notifyScheduleDone(Context context, String title, String text, boolean error) {
        String heading = ClaudedroidLocale.getString(context, error ? R.string.claudedroid_schedule_failed : R.string.claudedroid_schedule_done, title);
        NotificationCompat.Builder builder = chat(context, heading, text);
        notify(context, SCHEDULE_DONE_ID, builder.build());
    }

    /** Brings the app back as it was, like tapping its icon. */
    private static PendingIntent resumeApp(Context context) {
        Intent intent = new Intent(context, ClaudedroidInstallActivity.class)
            .setAction(Intent.ACTION_MAIN)
            .addCategory(Intent.CATEGORY_LAUNCHER)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED);
        return PendingIntent.getActivity(context, 1, intent, immutable(PendingIntent.FLAG_UPDATE_CURRENT));
    }

    private static int immutable(int flags) {
        return Build.VERSION.SDK_INT >= Build.VERSION_CODES.M ? flags | PendingIntent.FLAG_IMMUTABLE : flags;
    }

    private static NotificationCompat.Builder chat(Context context, String title, String text) {
        createChannels(context);
        NotificationCompat.Builder builder = new NotificationCompat.Builder(context, CHANNEL_CHAT)
            .setSmallIcon(R.drawable.ic_service_notification)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(new NotificationCompat.BigTextStyle().bigText(text))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setContentIntent(resumeApp(context));
        // Settings > Security: on the lock screen, only the title.
        if (ClaudedroidSecurity.arePrivateNotifications(context))
            builder.setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
                .setPublicVersion(new NotificationCompat.Builder(context, CHANNEL_CHAT)
                    .setSmallIcon(R.drawable.ic_service_notification)
                    .setContentTitle(title)
                    .setContentText(ClaudedroidLocale.getString(context, R.string.claudedroid_notification_hidden))
                    .build());
        return builder;
    }

    // ---------------------------------------------------------------- phone control

    /** While Claude can use the phone: always visible, with Stop. */
    static void notifyPhoneControl(Context context) {
        createChannels(context);
        notify(context, PHONE_ID, new NotificationCompat.Builder(context, CHANNEL_WORKING)
            .setSmallIcon(R.drawable.ic_service_notification)
            .setContentTitle(ClaudedroidLocale.getString(context, R.string.claudedroid_phone_notification))
            .setContentText(ClaudedroidLocale.getString(context, R.string.claudedroid_phone_notification_text))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(resumeApp(context))
            .addAction(0, ClaudedroidLocale.getString(context, R.string.claudedroid_phone_stop), ClaudedroidChatReceiver.stopPhone(context))
            .build());
    }

    static void cancelPhoneControl(Context context) {
        NotificationManagerCompat.from(context).cancel(PHONE_ID);
    }

    // ---------------------------------------------------------------- chat

    /**
     * What opens a chat from its notification. If it is on screen already, the app comes back as it was
     * ({@link ClaudedroidInstallActivity}).
     */
    private static PendingIntent open(Context context, ClaudedroidChat chat) {
        Intent intent = ClaudedroidShortcuts.open(context, chat.getProject().id, chat.stableId())
            .setData(uri(chat.stableId())) // or every chat would have the same one
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        return PendingIntent.getActivity(context, 31, intent, immutable(PendingIntent.FLAG_UPDATE_CURRENT));
    }

    /** Tells apart what is for each chat: Android takes two intents that only differ in their extras as the same one. */
    static android.net.Uri uri(String chat) {
        return android.net.Uri.fromParts("claudedroid-chat", chat, null);
    }

    /** A chat's notification says which one it is, when it has a name. */
    private static NotificationCompat.Builder chat(Context context, ClaudedroidChat chat, String title, String text) {
        NotificationCompat.Builder builder = chat(context, title, text).setContentIntent(open(context, chat));
        String name = chat.getTitle();
        // On the lock screen the public version replaces all this.
        if (!name.isEmpty()) builder.setSubText(name.length() > 40 ? name.substring(0, 40) + "…" : name);
        return builder;
    }

    /** Ongoing notification of {@link ClaudedroidChatService} while Claude answers. */
    static Notification working(Context context) {
        createChannels(context);
        int chats = ClaudedroidChat.countBusy();
        return new NotificationCompat.Builder(context, CHANNEL_WORKING)
            .setSmallIcon(R.drawable.ic_service_notification)
            .setContentTitle(chats > 1 ? ClaudedroidLocale.getString(context, R.string.claudedroid_notification_working_many, chats)
                : ClaudedroidLocale.getString(context, R.string.claudedroid_notification_working))
            .setContentText(ClaudedroidLocale.getString(context, R.string.claudedroid_notification_working_text))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(resumeApp(context))
            .build();
    }

    /** Claude answered, but commands it started are still running. */
    static Notification tasks(Context context, java.util.List<ClaudedroidChat.Task> tasks) {
        createChannels(context);
        StringBuilder names = new StringBuilder();
        for (ClaudedroidChat.Task task : tasks)
            names.append(names.length() > 0 ? " · " : "").append(task.description.isEmpty() ? task.type : task.description);
        return new NotificationCompat.Builder(context, CHANNEL_WORKING)
            .setSmallIcon(R.drawable.ic_service_notification)
            .setContentTitle(ClaudedroidLocale.getString(context, R.string.claudedroid_tasks_title))
            .setContentText(names)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(resumeApp(context))
            .addAction(0, ClaudedroidLocale.getString(context, R.string.claudedroid_tasks_stop), ClaudedroidChatReceiver.stopTasks(context))
            .build();
    }

    /** A long command in the background ended, with the end of its output. */
    static void notifyTaskEnd(Context context, ClaudedroidChat chat, boolean failed, String text) {
        notify(context, chat.stableId(), TASK_END_ID, chat(context, chat, ClaudedroidLocale.getString(context,
            failed ? R.string.claudedroid_tasks_failed : R.string.claudedroid_tasks_done), text).build());
    }

    static void notifyReply(Context context, ClaudedroidChat chat, boolean error, String text) {
        String title = ClaudedroidLocale.getString(context, error ? R.string.claudedroid_notification_error : R.string.claudedroid_notification_reply);
        NotificationCompat.Builder builder = chat(context, chat, title, text);
        // Answer without opening the app: same setting as the Allow / Deny buttons (Settings > Security).
        if (ClaudedroidSecurity.hasNotificationButtons(context)) {
            androidx.core.app.RemoteInput input = new androidx.core.app.RemoteInput.Builder(ClaudedroidChatReceiver.EXTRA_REPLY)
                .setLabel(ClaudedroidLocale.getString(context, R.string.claudedroid_notification_reply_hint))
                .build();
            builder.addAction(new NotificationCompat.Action.Builder(0,
                ClaudedroidLocale.getString(context, R.string.claudedroid_notification_reply_action), ClaudedroidChatReceiver.reply(context, chat))
                .addRemoteInput(input)
                .setAllowGeneratedReplies(false)
                .build());
        }
        notify(context, chat.stableId(), REPLY_ID, builder.build());
    }

    /** After a reply from the notification: it went to Claude (sent), or Claude was busy. */
    static void notifyReplySent(Context context, ClaudedroidChat chat, String text) {
        notify(context, chat.stableId(), REPLY_ID, chat(context, chat, ClaudedroidLocale.getString(context, R.string.claudedroid_notification_reply_sent), text)
            .setOnlyAlertOnce(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setTimeoutAfter(4000)
            .build());
    }

    // ---------------------------------------------------------------- Remote Control

    /** Foreground notification while Remote Control is on: its link and Stop. */
    static Notification remote(Context context) {
        createChannels(context);
        String url = ClaudedroidRemote.getUrl();
        NotificationCompat.Builder builder = new NotificationCompat.Builder(context, CHANNEL_WORKING)
            .setSmallIcon(R.drawable.ic_service_notification)
            .setContentTitle(ClaudedroidLocale.getString(context, url != null ? R.string.claudedroid_remote_notification
                : R.string.claudedroid_remote_starting))
            .setContentText(url != null ? ClaudedroidLocale.getString(context, R.string.claudedroid_remote_notification_text) : null)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(resumeApp(context))
            .addAction(0, ClaudedroidLocale.getString(context, R.string.claudedroid_phone_stop), ClaudedroidChatReceiver.stopRemote(context));
        if (url != null) {
            Intent open = new Intent(Intent.ACTION_VIEW, android.net.Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            builder.addAction(0, ClaudedroidLocale.getString(context, R.string.claudedroid_remote_open),
                PendingIntent.getActivity(context, 3, open, immutable(PendingIntent.FLAG_UPDATE_CURRENT)));
        }
        return builder.build();
    }

    /** Foreground notification while the web link is on: anyone with it can use Claude here. */
    static Notification webLink(Context context) {
        createChannels(context);
        boolean on = ClaudedroidWebLink.getState() == ClaudedroidWebLink.State.ON;
        String text = ClaudedroidLocale.getString(context, R.string.claudedroid_web_notification_text);
        if (ClaudedroidChat.isAnyBusy()) text = ClaudedroidLocale.getString(context, R.string.claudedroid_notification_working) + " · " + text;
        return new NotificationCompat.Builder(context, CHANNEL_WORKING)
            .setSmallIcon(R.drawable.ic_service_notification)
            .setContentTitle(ClaudedroidLocale.getString(context, on ? R.string.claudedroid_web_notification : R.string.claudedroid_web_starting))
            .setContentText(on ? text : null)
            .setStyle(on ? new NotificationCompat.BigTextStyle().bigText(text) : null)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(resumeApp(context))
            .addAction(0, ClaudedroidLocale.getString(context, R.string.claudedroid_phone_stop), ClaudedroidChatReceiver.stopWebLink(context))
            .build();
    }

    /** Foreground notification while "Use from computer" is on: the computer can use the phone. */
    static Notification pc(Context context) {
        createChannels(context);
        String text = ClaudedroidLocale.getString(context, R.string.claudedroid_pc_notification_text);
        return new NotificationCompat.Builder(context, CHANNEL_WORKING)
            .setSmallIcon(R.drawable.ic_service_notification)
            .setContentTitle(ClaudedroidLocale.getString(context, R.string.claudedroid_pc_notification))
            .setContentText(text)
            .setStyle(new NotificationCompat.BigTextStyle().bigText(text))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(PendingIntent.getActivity(context, 7, new Intent(context, ClaudedroidPcActivity.class),
                immutable(PendingIntent.FLAG_UPDATE_CURRENT)))
            .addAction(0, ClaudedroidLocale.getString(context, R.string.claudedroid_phone_stop), ClaudedroidChatReceiver.stopPc(context))
            .build();
    }

    /** Permission request with Allow / Deny buttons, answered by {@link ClaudedroidChatReceiver}. */
    static void notifyPermission(Context context, ClaudedroidChat chat, String requestId, String title, String detail, boolean buttons, boolean silent) {
        if (detail.length() > 600) detail = detail.substring(0, 600) + "…";
        NotificationCompat.Builder builder = chat(context, chat, title, detail).setSilent(silent);
        if (buttons && ClaudedroidSecurity.hasNotificationButtons(context))
            builder.addAction(0, ClaudedroidLocale.getString(context, R.string.claudedroid_chat_deny),
                    ClaudedroidChatReceiver.answer(context, chat, requestId, false))
                .addAction(0, ClaudedroidLocale.getString(context, R.string.claudedroid_chat_allow),
                    ClaudedroidChatReceiver.answer(context, chat, requestId, true));
        notify(context, chat.stableId(), PERMISSION_ID, builder.build());
    }

    /** @param chat its {@link ClaudedroidChat#stableId}, or null: nothing was told about it yet. */
    static void cancelPermission(Context context, @Nullable String chat) {
        if (chat != null) NotificationManagerCompat.from(context).cancel(chat, PERMISSION_ID);
    }

    /** Removes a chat's notifications (it is on screen). */
    static void cancelChat(Context context, ClaudedroidChat chat) {
        cancelChat(context, chat.getStableId());
    }

    static void cancelChat(Context context, @Nullable String chat) {
        if (chat == null) return;
        NotificationManagerCompat manager = NotificationManagerCompat.from(context);
        manager.cancel(chat, REPLY_ID);
        manager.cancel(chat, PERMISSION_ID);
        manager.cancel(chat, TASK_END_ID);
    }

    // ---------------------------------------------------------------- login

    /** While the user logs in in the browser: tapping it goes back to the app (which pastes the code). */
    static void notifyLoginWaiting(Context context) {
        notify(context, LOGIN_ID, chat(context,
            ClaudedroidLocale.getString(context, R.string.claudedroid_notification_login_wait),
            ClaudedroidLocale.getString(context, R.string.claudedroid_notification_login_wait_text))
            .setOnlyAlertOnce(true)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .build());
    }

    static void notifyLoginDone(Context context) {
        notify(context, LOGIN_ID, chat(context,
            ClaudedroidLocale.getString(context, R.string.claudedroid_notification_login_done),
            ClaudedroidLocale.getString(context, R.string.claudedroid_notification_login_done_text)).build());
    }

    static void cancelLogin(Context context) {
        NotificationManagerCompat.from(context).cancel(LOGIN_ID);
    }

    // ---------------------------------------------------------------- installation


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
            .setContentTitle(ClaudedroidLocale.getString(context, R.string.claudedroid_notification_installing))
            .setContentText(label)
            .setSubText(percent + "%")
            .setProgress(100, percent, false)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(openApp(context))
            .addAction(0, ClaudedroidLocale.getString(context, R.string.claudedroid_install_cancel), ClaudedroidChatReceiver.cancelInstall(context))
            .build();
    }

    /** Installing tools (git, Python…): Android would stop it in the middle if the app is left. */
    static Notification installingTools(Context context) {
        createChannels(context);
        // As the launcher does it: the screen that is installing comes back, not a new one.
        Intent intent = context.getPackageManager().getLaunchIntentForPackage(context.getPackageName());
        int flags = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) flags |= PendingIntent.FLAG_IMMUTABLE;
        return new NotificationCompat.Builder(context, CHANNEL_PROGRESS)
            .setSmallIcon(R.drawable.ic_service_notification)
            .setContentTitle(ClaudedroidLocale.getString(context, R.string.claudedroid_notification_tools))
            .setProgress(0, 0, true)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(intent == null ? openApp(context) : PendingIntent.getActivity(context, 30, intent, flags))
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
            .setContentTitle(ClaudedroidLocale.getString(context, success ? R.string.claudedroid_notification_done_title
                : R.string.claudedroid_notification_failed_title))
            .setContentText(ClaudedroidLocale.getString(context, success ? R.string.claudedroid_notification_done_text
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

    /** One for each chat. */
    private static void notify(Context context, String chat, int id, Notification notification) {
        NotificationManagerCompat manager = NotificationManagerCompat.from(context);
        if (manager.areNotificationsEnabled()) manager.notify(chat, id, notification);
    }
}
