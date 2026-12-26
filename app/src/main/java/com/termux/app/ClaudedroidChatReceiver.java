package com.termux.app;

import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.Build;

/**
 * Claudedroid: Allow / Deny buttons of the permission notification. Answers the request in
 * {@link ClaudedroidChat} without opening the app.
 */
public class ClaudedroidChatReceiver extends BroadcastReceiver {

    private static final String ACTION_ANSWER = "com.claudedroid.ANSWER_PERMISSION";
    private static final String ACTION_STOP_PHONE = "com.claudedroid.STOP_PHONE";
    private static final String ACTION_STOP_REMOTE = "com.claudedroid.STOP_REMOTE";
    private static final String ACTION_STOP_TASKS = "com.claudedroid.STOP_TASKS";
    private static final String ACTION_STOP_WEB = "com.claudedroid.STOP_WEB";
    private static final String ACTION_STOP_PC = "com.claudedroid.STOP_PC";
    private static final String ACTION_REPLY = "com.claudedroid.REPLY";
    private static final String ACTION_WIDGET_STOP = "com.claudedroid.WIDGET_STOP";
    private static final String ACTION_WIDGET_NEW_CHAT = "com.claudedroid.WIDGET_NEW_CHAT";
    private static final String ACTION_CANCEL_INSTALL = "com.claudedroid.CANCEL_INSTALL";
    private static final String ACTION_CANCEL_DRIVE = "com.claudedroid.CANCEL_DRIVE";
    static final String EXTRA_REPLY = "reply";
    private static final String EXTRA_REQUEST_ID = "request_id";
    private static final String EXTRA_ALLOW = "allow";
    /** The chat's {@link ClaudedroidChat#stableId} and its project. */
    private static final String EXTRA_CHAT = "chat";
    private static final String EXTRA_PROJECT = "project";

    static PendingIntent answer(Context context, ClaudedroidChat chat, String requestId, boolean allow) {
        Intent intent = new Intent(context, ClaudedroidChatReceiver.class)
            .setAction(ACTION_ANSWER)
            .setData(ClaudedroidNotifications.uri(chat.stableId())) // each chat has its own notification
            .putExtra(EXTRA_CHAT, chat.stableId())
            .putExtra(EXTRA_REQUEST_ID, requestId)
            .putExtra(EXTRA_ALLOW, allow);
        int flags = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) flags |= PendingIntent.FLAG_IMMUTABLE;
        // A different request code per button, or the two PendingIntents would be the same one.
        return PendingIntent.getBroadcast(context, allow ? 1 : 0, intent, flags);
    }

    /** Stop of the "Claude can use the phone" notification: turns phone control off. */
    static PendingIntent stopPhone(Context context) {
        Intent intent = new Intent(context, ClaudedroidChatReceiver.class).setAction(ACTION_STOP_PHONE);
        int flags = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) flags |= PendingIntent.FLAG_IMMUTABLE;
        return PendingIntent.getBroadcast(context, 2, intent, flags);
    }

    /** Stop of the Remote Control notification. */
    static PendingIntent stopRemote(Context context) {
        Intent intent = new Intent(context, ClaudedroidChatReceiver.class).setAction(ACTION_STOP_REMOTE);
        int flags = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) flags |= PendingIntent.FLAG_IMMUTABLE;
        return PendingIntent.getBroadcast(context, 3, intent, flags);
    }

    /** Stops the commands left in the background. */
    static PendingIntent stopTasks(Context context) {
        Intent intent = new Intent(context, ClaudedroidChatReceiver.class).setAction(ACTION_STOP_TASKS);
        int flags = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) flags |= PendingIntent.FLAG_IMMUTABLE;
        return PendingIntent.getBroadcast(context, 3, intent, flags);
    }

    /** Stop of the web link notification. */
    static PendingIntent stopWebLink(Context context) {
        Intent intent = new Intent(context, ClaudedroidChatReceiver.class).setAction(ACTION_STOP_WEB);
        int flags = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) flags |= PendingIntent.FLAG_IMMUTABLE;
        return PendingIntent.getBroadcast(context, 5, intent, flags);
    }

    /** Stop of the "Use from computer" notification. */
    static PendingIntent stopPc(Context context) {
        Intent intent = new Intent(context, ClaudedroidChatReceiver.class).setAction(ACTION_STOP_PC);
        int flags = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) flags |= PendingIntent.FLAG_IMMUTABLE;
        return PendingIntent.getBroadcast(context, 6, intent, flags);
    }

    /** Widget: stops Claude's answer. */
    static PendingIntent widgetStop(Context context) {
        return broadcast(context, ACTION_WIDGET_STOP, 7);
    }

    /** Widget: a new chat in the current project, without opening the app. */
    static PendingIntent widgetNewChat(Context context) {
        return broadcast(context, ACTION_WIDGET_NEW_CHAT, 8);
    }

    /** Cancel of the "Installing Claude Code" notification. */
    static PendingIntent cancelInstall(Context context) {
        return broadcast(context, ACTION_CANCEL_INSTALL, 9);
    }

    /** Cancel of the "Saving in Google Drive" notification. */
    static PendingIntent cancelDrive(Context context) {
        return broadcast(context, ACTION_CANCEL_DRIVE, 10);
    }

    private static PendingIntent broadcast(Context context, String action, int requestCode) {
        Intent intent = new Intent(context, ClaudedroidChatReceiver.class).setAction(action);
        int flags = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) flags |= PendingIntent.FLAG_IMMUTABLE;
        return PendingIntent.getBroadcast(context, requestCode, intent, flags);
    }

    /** Reply of the "Claude answered" notification: the text typed there is the next message. */
    static PendingIntent reply(Context context, ClaudedroidChat chat) {
        Intent intent = new Intent(context, ClaudedroidChatReceiver.class).setAction(ACTION_REPLY)
            .setData(ClaudedroidNotifications.uri(chat.stableId()))
            .putExtra(EXTRA_CHAT, chat.stableId())
            .putExtra(EXTRA_PROJECT, chat.getProject().id);
        int flags = PendingIntent.FLAG_UPDATE_CURRENT;
        // The typed text is added to the intent: it must be mutable.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) flags |= PendingIntent.FLAG_MUTABLE;
        return PendingIntent.getBroadcast(context, 4, intent, flags);
    }

    @Override
    public void onReceive(Context context, Intent intent) {
        if (ACTION_CANCEL_INSTALL.equals(intent.getAction())) {
            ClaudedroidInstaller.get().cancel();
            return;
        }
        if (ACTION_CANCEL_DRIVE.equals(intent.getAction())) {
            ClaudedroidDrive.cancel();
            return;
        }
        if (ACTION_WIDGET_STOP.equals(intent.getAction())) {
            ClaudedroidChat.get(context).interrupt();
            return;
        }
        if (ACTION_WIDGET_NEW_CHAT.equals(intent.getAction())) {
            ClaudedroidChat.get(context).clear(); // if Claude is working in it, it goes on by itself
            ClaudedroidWidget.changed(context);
            return;
        }
        if (ACTION_STOP_TASKS.equals(intent.getAction())) {
            ClaudedroidChat.stopAllTasks();
            return;
        }
        if (ACTION_STOP_REMOTE.equals(intent.getAction())) {
            ClaudedroidRemote.stop(context);
            return;
        }
        if (ACTION_STOP_PC.equals(intent.getAction())) {
            ClaudedroidPc.stop(context);
            return;
        }
        if (ACTION_STOP_WEB.equals(intent.getAction())) {
            ClaudedroidWebLink.stop(context);
            return;
        }
        if (ACTION_REPLY.equals(intent.getAction())) {
            android.os.Bundle results = androidx.core.app.RemoteInput.getResultsFromIntent(intent);
            CharSequence text = results == null ? null : results.getCharSequence(EXTRA_REPLY);
            String id = intent.getStringExtra(EXTRA_CHAT);
            ClaudedroidChat chat = text == null || text.toString().trim().isEmpty() || !ClaudedroidSecurity.hasNotificationButtons(context) ? null
                : ClaudedroidChat.find(context, intent.getStringExtra(EXTRA_PROJECT), id);
            if (chat == null) { // nothing to send, or the chat was deleted
                ClaudedroidNotifications.cancelChat(context, id);
                return;
            }
            // Busy with something else: it waits its turn. When it cannot be sent, the chat notifies why.
            if (chat.sendOrQueue(text.toString().trim(), new java.util.ArrayList<>(), new java.util.ArrayList<>()))
                ClaudedroidNotifications.notifyReplySent(context, chat, text.toString().trim());
            return;
        }
        if (ACTION_STOP_PHONE.equals(intent.getAction())) {
            ClaudedroidPhone.setEnabled(context, false);
            ClaudedroidChat.stopPhone(); // whatever it was doing on the phone
            return;
        }
        if (!ACTION_ANSWER.equals(intent.getAction())) return;
        String requestId = intent.getStringExtra(EXTRA_REQUEST_ID);
        boolean allow = intent.getBooleanExtra(EXTRA_ALLOW, false);
        // Turned off in Settings > Security after the notification was shown: only the app answers.
        if (!ClaudedroidSecurity.hasNotificationButtons(context)) return;
        ClaudedroidNotifications.cancelPermission(context, intent.getStringExtra(EXTRA_CHAT));
        if (requestId != null) ClaudedroidChat.answerAny(requestId, allow);
    }
}
