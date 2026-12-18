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
    private static final String EXTRA_REQUEST_ID = "request_id";
    private static final String EXTRA_ALLOW = "allow";

    static PendingIntent answer(Context context, String requestId, boolean allow) {
        Intent intent = new Intent(context, ClaudedroidChatReceiver.class)
            .setAction(ACTION_ANSWER)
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

    @Override
    public void onReceive(Context context, Intent intent) {
        if (ACTION_STOP_PHONE.equals(intent.getAction())) {
            ClaudedroidPhone.setEnabled(context, false);
            ClaudedroidChat.get(context).interrupt(); // whatever it was doing on the phone
            return;
        }
        if (!ACTION_ANSWER.equals(intent.getAction())) return;
        String requestId = intent.getStringExtra(EXTRA_REQUEST_ID);
        boolean allow = intent.getBooleanExtra(EXTRA_ALLOW, false);
        // Turned off in Settings > Security after the notification was shown: only the app answers.
        if (!ClaudedroidSecurity.hasNotificationButtons(context)) return;
        ClaudedroidNotifications.cancelPermission(context);
        if (requestId != null) ClaudedroidChat.get(context).answerPermission(requestId, allow);
    }
}
