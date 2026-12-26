package com.termux.app;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.widget.Toast;

import androidx.annotation.Nullable;
import androidx.core.content.pm.ShortcutInfoCompat;
import androidx.core.content.pm.ShortcutManagerCompat;
import androidx.core.graphics.drawable.IconCompat;

import com.termux.R;

/**
 * Claudedroid: icons on the phone's home screen that open a project or a chat (Android 8 or later).
 * They go through the entry screen ({@link ClaudedroidInstallActivity}), as the other shortcuts do.
 */
final class ClaudedroidShortcuts {

    static final String ACTION_OPEN = "com.claudedroid.action.OPEN";
    static final String EXTRA_PROJECT = "project";
    /** The chat's {@link ClaudedroidChats.Saved#shortcut}, or nothing for the project's open one. */
    static final String EXTRA_CHAT = "chat";

    private ClaudedroidShortcuts() {}

    static boolean isAvailable(Context context) {
        return ShortcutManagerCompat.isRequestPinShortcutSupported(context);
    }

    /** The launcher asks the user where to put it. */
    static void add(Activity activity, ClaudedroidProjects.Project project) {
        add(activity, "project:" + project.id, project.name, R.drawable.claudedroid_shortcut_project, project.id, null);
    }

    static void add(Activity activity, ClaudedroidChats.Saved chat) {
        String id = ClaudedroidChat.get(activity).shortcutOf(chat);
        if (id == null) Toast.makeText(activity, R.string.claudedroid_history_unreadable, Toast.LENGTH_LONG).show();
        else add(activity, "chat:" + id, chat.title, R.drawable.claudedroid_shortcut_chat, chat.projectId, id);
    }

    private static void add(Activity activity, String id, String name, int icon, String projectId, @Nullable String chat) {
        ShortcutInfoCompat shortcut = new ShortcutInfoCompat.Builder(activity, id)
            .setShortLabel(name.trim().isEmpty() ? activity.getString(R.string.application_name) : name)
            .setIcon(IconCompat.createWithResource(activity, icon))
            .setIntent(open(activity, projectId, chat))
            .build();
        boolean asked = false;
        try {
            asked = ShortcutManagerCompat.requestPinShortcut(activity, shortcut, null);
        } catch (RuntimeException ignored) {} // some launchers say that they can and they cannot
        if (!asked) Toast.makeText(activity, R.string.claudedroid_shortcut_failed, Toast.LENGTH_LONG).show();
    }

    static Intent open(Context context, String projectId, @Nullable String chat) {
        return new Intent(context, ClaudedroidInstallActivity.class).setAction(ACTION_OPEN)
            .putExtra(EXTRA_PROJECT, projectId).putExtra(EXTRA_CHAT, chat);
    }

    /** One was tapped. */
    static void onOpen(Activity activity, String projectId, @Nullable String chat) {
        ClaudedroidChat current = ClaudedroidChat.get(activity);
        if (current.isShortcut(projectId, chat)) return; // on screen already
        ClaudedroidChatActivity.confirmTasksEnd(activity, () -> {
            String error = current.openShortcut(projectId, chat);
            if (error != null) Toast.makeText(activity, "busy".equals(error) ? R.string.claudedroid_history_busy
                : R.string.claudedroid_shortcut_gone, Toast.LENGTH_LONG).show();
        });
    }
}
