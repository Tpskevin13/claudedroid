package com.termux.app;

import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProvider;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.widget.RemoteViews;

import androidx.annotation.Nullable;

import com.termux.R;

import java.util.ArrayList;
import java.util.List;

/**
 * Claudedroid: home screen widget. It follows the chat: suggestions that change by themselves
 * while it is ready, a turning ring and what Claude is doing while it works, Allow / Deny when
 * Claude asks for permission, and the last reply. Asking opens {@link ClaudedroidQuickAskActivity},
 * a panel over the home screen, not the whole app.
 *
 * The body and the buttons are ViewFlippers with one child per state. The launcher applies a new
 * RemoteViews to the views it already has (same layout), so changing the shown child plays the
 * flippers' animations.
 */
public final class ClaudedroidWidget extends AppWidgetProvider {

    /** States, in the order of the flippers' children. */
    static final int READY = 0, WORKING = 1, PERMISSION = 2, REPLY = 3;

    /** Below this height (dp) the one-row layout is used. */
    private static final int SMALL_HEIGHT_DP = 100;
    /** Chat changes come fast while Claude writes: at most one update in this time. */
    private static final long UPDATE_DELAY_MS = 450;
    private static final int MAX_PHRASES = 3;

    private static final Handler sHandler = new Handler(Looper.getMainLooper());
    /** Null until known; false when no widget is on the home screen (nothing to update). */
    @Nullable private static Boolean sHasWidgets;
    private static boolean sScheduled;

    // ---------------------------------------------------------------- AppWidgetProvider

    @Override
    public void onUpdate(Context context, AppWidgetManager manager, int[] ids) {
        if (ids.length > 0) sHasWidgets = true;
        for (int id : ids) manager.updateAppWidget(id, build(context, manager, id));
    }

    @Override
    public void onAppWidgetOptionsChanged(Context context, AppWidgetManager manager, int id, Bundle options) {
        manager.updateAppWidget(id, build(context, manager, id)); // resized: maybe the other layout
    }

    @Override
    public void onEnabled(Context context) {
        sHasWidgets = true;
    }

    @Override
    public void onDisabled(Context context) {
        sHasWidgets = false;
    }

    @Override
    public void onDeleted(Context context, int[] ids) {
        sHasWidgets = null; // counted again next time
    }

    // ---------------------------------------------------------------- updates from the chat

    /** The chat changed: updates the widgets soon (several changes become one update). */
    static void changed(Context context) {
        if (Boolean.FALSE.equals(sHasWidgets) || sScheduled) return;
        sScheduled = true;
        final Context app = context.getApplicationContext();
        sHandler.postDelayed(() -> {
            sScheduled = false;
            updateAll(app);
        }, UPDATE_DELAY_MS);
    }

    static void updateAll(Context context) {
        try {
            AppWidgetManager manager = AppWidgetManager.getInstance(context);
            int[] ids = manager.getAppWidgetIds(new ComponentName(context, ClaudedroidWidget.class));
            sHasWidgets = ids.length > 0;
            for (int id : ids) manager.updateAppWidget(id, build(context, manager, id));
        } catch (RuntimeException e) {
            // The widget service can be unavailable for a moment (boot, launcher restart).
        }
    }

    // ---------------------------------------------------------------- building the views

    private static RemoteViews build(Context context, AppWidgetManager manager, int id) {
        context = ClaudedroidLocale.wrap(context); // texts in the app's language, not the launcher's
        Bundle options = manager.getAppWidgetOptions(id);
        int height = options == null ? 0 : options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, 0);
        boolean small = height > 0 && height < SMALL_HEIGHT_DP;
        RemoteViews views = new RemoteViews(context.getPackageName(),
            small ? R.layout.claudedroid_widget_small : R.layout.claudedroid_widget);

        ClaudedroidChat chat = ClaudedroidChat.get(context);
        boolean ready = isChatReady(context);
        boolean hide = ClaudedroidSecurity.isLockOn(context) || ClaudedroidSecurity.arePrivateNotifications(context);
        List<ClaudedroidChat.Item> items = chat.getItems();
        ClaudedroidChat.Item permission = ready ? pendingPermission(items) : null;
        ClaudedroidChat.Item reply = ready ? lastReply(items) : null;
        int state = permission != null ? PERMISSION : ready && chat.isBusy() ? WORKING : reply != null ? REPLY : READY;
        String project = chat.getProject().name;

        // Header: the ring turns while Claude works; the dots replace the green "ready" dot.
        boolean working = state == WORKING || state == PERMISSION;
        views.setViewVisibility(R.id.claudedroid_widget_spinner, working ? View.VISIBLE : View.GONE);
        views.setViewVisibility(R.id.claudedroid_widget_dots, state == WORKING && !small ? View.VISIBLE : View.GONE);
        views.setViewVisibility(R.id.claudedroid_widget_status_dot, working ? View.GONE : View.VISIBLE);
        views.setTextViewText(R.id.claudedroid_widget_title, s(context, R.string.claudedroid_widget_label));
        int status = state == WORKING ? R.string.claudedroid_widget_status_working
            : state == PERMISSION ? R.string.claudedroid_widget_status_permission
            : state == REPLY ? R.string.claudedroid_widget_status_reply : R.string.claudedroid_widget_status_ready;
        views.setTextViewText(R.id.claudedroid_widget_status, small && state == WORKING ? s(context, status)
            : s(context, status) + "  ·  " + project);

        // Body.
        views.setDisplayedChild(R.id.claudedroid_widget_body, state);
        views.setDisplayedChild(R.id.claudedroid_widget_actions, state == REPLY ? READY : state);
        fillTips(context, views, chat, project);
        views.setTextViewText(R.id.claudedroid_widget_ask, small ? s(context, R.string.claudedroid_widget_hint)
            : s(context, R.string.claudedroid_widget_ask_button));
        if (state == WORKING) views.setTextViewText(R.id.claudedroid_widget_work_text,
            hide ? s(context, R.string.claudedroid_widget_working_private) : workText(context, chat));
        if (permission != null) {
            int title = permission.isQuestion() ? R.string.claudedroid_widget_question
                : permission.isPlan() ? R.string.claudedroid_widget_plan : 0;
            views.setTextViewText(R.id.claudedroid_widget_permission_title, title != 0 ? s(context, title)
                : context.getString(R.string.claudedroid_widget_permission, permission.tool));
            views.setTextViewText(R.id.claudedroid_widget_permission_text, hide ? ""
                : permission.isQuestion() || permission.isPlan() ? s(context, R.string.claudedroid_widget_answer_in_app)
                : cut(permission.text.toString(), 300));
        }
        if (reply != null) views.setTextViewText(R.id.claudedroid_widget_reply, hide
            ? s(context, R.string.claudedroid_widget_reply_private)
            : cut(plain(reply.text.toString()), small ? 160 : 600));

        // Buttons: labels in the big layout; in the small one they are icons (setText would fail there).
        if (!small) {
            views.setTextViewText(R.id.claudedroid_widget_watch, s(context, R.string.claudedroid_widget_watch));
            views.setTextViewText(R.id.claudedroid_widget_stop, s(context, R.string.claudedroid_widget_stop));
            views.setTextViewText(R.id.claudedroid_widget_allow, s(context, R.string.claudedroid_widget_allow));
            views.setTextViewText(R.id.claudedroid_widget_deny, s(context, R.string.claudedroid_widget_deny));
        }
        views.setContentDescription(R.id.claudedroid_widget_voice, s(context, R.string.claudedroid_widget_voice));
        views.setContentDescription(R.id.claudedroid_widget_new, s(context, R.string.claudedroid_shortcut_new_chat));

        PendingIntent app = open(context, Intent.ACTION_MAIN, 0);
        PendingIntent ask = ready ? ClaudedroidQuickAskActivity.intent(context, false, null, 20) : app;
        PendingIntent voice = ready ? ClaudedroidQuickAskActivity.intent(context, true, null, 21)
            : open(context, ClaudedroidInstallActivity.ACTION_VOICE, 1);
        views.setOnClickPendingIntent(R.id.claudedroid_widget_header, app);
        views.setOnClickPendingIntent(R.id.claudedroid_widget_open, app);
        views.setOnClickPendingIntent(R.id.claudedroid_widget_ask, ask);
        views.setOnClickPendingIntent(R.id.claudedroid_widget_reply, ask);
        views.setOnClickPendingIntent(R.id.claudedroid_widget_voice, voice);
        // With commands running in the background the app asks first: a new chat ends them.
        views.setOnClickPendingIntent(R.id.claudedroid_widget_new, ready && !chat.hasTasks()
            ? ClaudedroidChatReceiver.widgetNewChat(context) : open(context, ClaudedroidInstallActivity.ACTION_NEW_CHAT, 2));
        views.setOnClickPendingIntent(R.id.claudedroid_widget_watch, ask);
        views.setOnClickPendingIntent(R.id.claudedroid_widget_work, ask);
        views.setOnClickPendingIntent(R.id.claudedroid_widget_stop, ClaudedroidChatReceiver.widgetStop(context));
        views.setOnClickPendingIntent(R.id.claudedroid_widget_permission, ask);
        views.setOnClickPendingIntent(R.id.claudedroid_widget_permission_title, ask);
        if (permission != null) {
            // Questions and plans are answered in the app; the buttons answer only when allowed.
            boolean onlyInApp = permission.isQuestion() || permission.isPlan() || permission.isPower();
            boolean answerHere = !onlyInApp && permission.requestId != null
                && ClaudedroidSecurity.hasNotificationButtons(context) && !ClaudedroidSecurity.isLockOn(context);
            PendingIntent inApp = open(context, Intent.ACTION_MAIN, 0);
            views.setOnClickPendingIntent(R.id.claudedroid_widget_allow, answerHere
                ? ClaudedroidChatReceiver.answer(context, permission.requestId, true) : onlyInApp ? inApp : ask);
            views.setOnClickPendingIntent(R.id.claudedroid_widget_deny, answerHere
                ? ClaudedroidChatReceiver.answer(context, permission.requestId, false) : onlyInApp ? inApp : ask);
        }
        return views;
    }

    /** The suggestions of the "ready" card: a general one, the user's saved phrases, then tips. */
    private static void fillTips(Context context, RemoteViews views, ClaudedroidChat chat, String project) {
        views.removeAllViews(R.id.claudedroid_widget_tips);
        List<String[]> tips = new ArrayList<>();
        tips.add(new String[]{project, s(context, R.string.claudedroid_widget_hint), null});
        List<String> phrases = ClaudedroidSnippets.list(context);
        for (int i = 0; i < phrases.size() && i < MAX_PHRASES; i++)
            tips.add(new String[]{s(context, R.string.claudedroid_widget_tip_phrase), phrases.get(i), phrases.get(i)});
        for (String tip : context.getResources().getStringArray(R.array.claudedroid_widget_tips))
            tips.add(new String[]{s(context, R.string.claudedroid_widget_tip_try), tip, tip});
        boolean ready = isChatReady(context);
        for (int i = 0; i < tips.size(); i++) {
            RemoteViews tip = new RemoteViews(context.getPackageName(), R.layout.claudedroid_widget_tip);
            tip.setTextViewText(R.id.claudedroid_widget_tip_label, tips.get(i)[0]);
            tip.setTextViewText(R.id.claudedroid_widget_tip_text, tips.get(i)[1]);
            tip.setOnClickPendingIntent(R.id.claudedroid_widget_tip, ready
                ? ClaudedroidQuickAskActivity.intent(context, false, tips.get(i)[2], 100 + i)
                : open(context, Intent.ACTION_MAIN, 0));
            views.addView(R.id.claudedroid_widget_tips, tip);
        }
    }

    /** The chat can be used (Claude Code installed and signed in): else the buttons open the app. */
    static boolean isChatReady(Context context) {
        Intent next = ClaudedroidSetupActivity.nextScreen(context);
        return next != null && next.getComponent() != null
            && ClaudedroidChatActivity.class.getName().equals(next.getComponent().getClassName());
    }

    @Nullable
    private static ClaudedroidChat.Item pendingPermission(List<ClaudedroidChat.Item> items) {
        for (int i = items.size() - 1; i >= 0; i--) {
            ClaudedroidChat.Item item = items.get(i);
            if (item.type == ClaudedroidChat.Type.PERMISSION && item.permission == ClaudedroidChat.PENDING) return item;
            if (item.type == ClaudedroidChat.Type.USER) return null; // only the current turn
        }
        return null;
    }

    @Nullable
    private static ClaudedroidChat.Item lastReply(List<ClaudedroidChat.Item> items) {
        for (int i = items.size() - 1; i >= 0; i--) {
            ClaudedroidChat.Item item = items.get(i);
            if (item.type == ClaudedroidChat.Type.ERROR) return item;
            if (item.type == ClaudedroidChat.Type.ASSISTANT && item.text.toString().trim().length() > 0) return item;
            if (item.type == ClaudedroidChat.Type.USER) return null;
        }
        return null;
    }

    /** What Claude is doing: the tool it uses, or the end of what it is writing. */
    private static String workText(Context context, ClaudedroidChat chat) {
        String activity = chat.getActivity(); // "No connection. Trying again…"
        if (activity != null) return activity;
        List<ClaudedroidChat.Item> items = chat.getItems();
        for (int i = items.size() - 1; i >= 0; i--) {
            ClaudedroidChat.Item item = items.get(i);
            if (item.type == ClaudedroidChat.Type.USER) break;
            if (item.type == ClaudedroidChat.Type.TOOL) {
                String detail = item.text.toString().trim();
                return "▸ " + item.tool + (detail.isEmpty() ? "" : "\n" + cut(detail, 160));
            }
            if (item.type == ClaudedroidChat.Type.ASSISTANT && item.text.toString().trim().length() > 0) {
                String text = plain(item.text.toString().trim());
                return text.length() > 220 ? "…" + text.substring(text.length() - 220) : text;
            }
        }
        return s(context, R.string.claudedroid_widget_thinking);
    }

    /** Markdown marks removed, for a plain TextView. */
    static String plain(String markdown) {
        return markdown
            .replaceAll("(?m)^```.*$", "")
            .replaceAll("(?m)^#{1,6}\\s*", "")
            .replaceAll("\\*\\*(.+?)\\*\\*", "$1")
            .replaceAll("`([^`]+)`", "$1")
            .replaceAll("\\[([^\\]]+)\\]\\([^)]+\\)", "$1")
            .replaceAll("\n{3,}", "\n\n")
            .trim();
    }

    private static String cut(String text, int max) {
        return text.length() > max ? text.substring(0, max) + "…" : text;
    }

    /** A text; the context is already in the app's language ({@link ClaudedroidLocale#wrap}). */
    private static String s(Context context, int res) {
        return context.getString(res);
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
