package com.termux.app;

import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProvider;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.widget.RemoteViews;

import com.termux.R;

/**
 * Claudedroid: home screen widget. The left part opens the chat, the microphone opens it
 * listening, and + starts a new chat.
 */
public final class ClaudedroidWidget extends AppWidgetProvider {

    @Override
    public void onUpdate(Context context, AppWidgetManager manager, int[] ids) {
        RemoteViews views = new RemoteViews(context.getPackageName(), R.layout.claudedroid_widget);
        views.setOnClickPendingIntent(R.id.claudedroid_widget_open, open(context, Intent.ACTION_MAIN, 0));
        views.setOnClickPendingIntent(R.id.claudedroid_widget_voice, open(context, ClaudedroidInstallActivity.ACTION_VOICE, 1));
        views.setOnClickPendingIntent(R.id.claudedroid_widget_new, open(context, ClaudedroidInstallActivity.ACTION_NEW_CHAT, 2));
        for (int id : ids) manager.updateAppWidget(id, views);
    }

    /** Through the entry screen, as the launcher shortcuts: it sets up Claude Code first if needed. */
    static PendingIntent open(Context context, String action, int requestCode) {
        Intent intent = new Intent(context, ClaudedroidInstallActivity.class)
            .setAction(action)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        int flags = PendingIntent.FLAG_UPDATE_CURRENT | (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M ? PendingIntent.FLAG_IMMUTABLE : 0);
        return PendingIntent.getActivity(context, requestCode, intent, flags);
    }
}
