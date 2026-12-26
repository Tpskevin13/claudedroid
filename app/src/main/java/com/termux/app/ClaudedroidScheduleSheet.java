package com.termux.app;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.TimePickerDialog;
import android.content.Context;
import android.text.InputType;
import android.text.format.DateFormat;
import android.util.TypedValue;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.Nullable;

import com.termux.R;
import com.termux.app.ClaudedroidSchedule.Entry;

import java.util.Locale;

/** Claudedroid: the scheduled tasks on the screen (Settings › Work): the list, their options and the dialog to write one. */
final class ClaudedroidScheduleSheet {

    private ClaudedroidScheduleSheet() {}

    /** "Every day at 09:00 · General" / "Off". */
    static String describe(Context context, Entry entry) {
        String when = entry.isTimed() ? context.getString(entry.daily ? R.string.claudedroid_schedule_daily : R.string.claudedroid_schedule_once, time(entry.hour, entry.minute))
            : entry.daily ? condition(context, entry.trigger, entry.folder)
            : context.getString(R.string.claudedroid_schedule_only_once, condition(context, entry.trigger, entry.folder));
        if (!entry.enabled) when = context.getString(R.string.claudedroid_schedule_off);
        return when + " · " + projectName(context, entry.projectId);
    }

    private static String time(int hour, int minute) {
        return String.format(Locale.ROOT, "%02d:%02d", hour, minute);
    }

    /** What a task waits for, when it is not a time. */
    private static String condition(Context context, String trigger, String folder) {
        switch (trigger) {
            case ClaudedroidTriggers.POWER: return context.getString(R.string.claudedroid_schedule_power);
            case ClaudedroidTriggers.WIFI: return context.getString(R.string.claudedroid_schedule_wifi);
            default: return folder.isEmpty() ? context.getString(R.string.claudedroid_schedule_file)
                : context.getString(R.string.claudedroid_schedule_file_in, ClaudedroidToolText.shortenPath(folder));
        }
    }

    private static String projectName(Context context, String id) {
        for (ClaudedroidProjects.Project project : ClaudedroidProjects.list(context))
            if (project.id.equals(id)) return project.isGeneral() ? context.getString(R.string.claudedroid_project_general) : project.name;
        return context.getString(R.string.claudedroid_project_general);
    }

    /** The list of tasks: tap one for its options, or make a new one. */
    static void show(Activity activity, @Nullable Runnable changed) {
        ClaudedroidSheet sheet = new ClaudedroidSheet(activity, activity.getString(R.string.claudedroid_schedule_title));
        sheet.note(activity.getString(R.string.claudedroid_schedule_note));
        // The answer is a notification: say where it goes when the user turned them off.
        if (!androidx.core.app.NotificationManagerCompat.from(activity).areNotificationsEnabled())
            sheet.note(activity.getString(R.string.claudedroid_schedule_muted));
        for (Entry entry : ClaudedroidSchedule.list())
            sheet.option(entry.title(), describe(activity, entry), false, () -> actions(activity, entry, changed))
                .icon(icon(entry.trigger), entry.enabled ? 0 : R.attr.cdTextSecondary);
        sheet.option(activity.getString(R.string.claudedroid_schedule_new), null, false, () -> edit(activity, new Entry(), changed))
            .icon(R.drawable.claudedroid_ic_plus);
        sheet.show();
    }

    private static int icon(String trigger) {
        switch (trigger) {
            case ClaudedroidTriggers.POWER: return R.drawable.claudedroid_ic_plug;
            case ClaudedroidTriggers.WIFI: return R.drawable.claudedroid_ic_globe;
            case ClaudedroidTriggers.FILE: return R.drawable.claudedroid_ic_file;
            default: return R.drawable.claudedroid_ic_calendar;
        }
    }

    private static void actions(Activity activity, Entry entry, @Nullable Runnable changed) {
        new ClaudedroidSheet(activity, entry.title())
            .option(activity.getString(R.string.claudedroid_schedule_run_now), null, false, () -> {
                ClaudedroidSchedule.start(activity, entry, "");
                Toast.makeText(activity, R.string.claudedroid_schedule_started, Toast.LENGTH_SHORT).show();
            }).icon(R.drawable.claudedroid_ic_send)
            .option(activity.getString(R.string.claudedroid_schedule_edit), null, false, () -> edit(activity, entry, changed))
            .icon(R.drawable.claudedroid_ic_edit)
            .option(activity.getString(entry.enabled ? R.string.claudedroid_schedule_turn_off : R.string.claudedroid_schedule_turn_on), null, false, () -> {
                entry.enabled = !entry.enabled;
                if (entry.enabled) fromNow(activity, entry);
                ClaudedroidSchedule.put(activity, entry);
                if (changed != null) changed.run();
            }).icon(R.drawable.claudedroid_ic_timer)
            .option(activity.getString(R.string.claudedroid_schedule_delete), null, false, () -> {
                ClaudedroidSchedule.remove(activity, entry.id);
                if (changed != null) changed.run();
            }).icon(R.drawable.claudedroid_ic_delete, R.attr.cdError)
            .show();
    }

    /** Not for a time that was missed, nor for what is already there. */
    private static void fromNow(Context context, Entry entry) {
        entry.created = System.currentTimeMillis();
        if (!entry.isTimed()) ClaudedroidTriggers.arm(context, entry);
    }

    /** What to ask, when, every time or once; in the current project (new tasks). */
    private static void edit(Activity activity, Entry entry, @Nullable Runnable changed) {
        int pad = ClaudedroidViews.dp(activity, 20);
        LinearLayout content = new LinearLayout(activity);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(pad, pad / 2, pad, 0);

        EditText prompt = new EditText(activity);
        prompt.setHint(R.string.claudedroid_schedule_prompt_hint);
        prompt.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        prompt.setMinLines(3);
        prompt.setMaxLines(8);
        prompt.setText(entry.prompt);
        content.addView(prompt);

        // What it says goes to the entry only when it is saved.
        Entry draft = new Entry();
        draft.trigger = entry.trigger;
        draft.folder = entry.folder;
        draft.hour = entry.hour;
        draft.minute = entry.minute;
        Button when = new Button(activity, null, android.R.attr.borderlessButtonStyle);
        when.setAllCaps(false);
        when.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        content.addView(when);
        CheckBox daily = new CheckBox(activity);
        daily.setChecked(entry.daily);
        content.addView(daily);
        TextView note = ClaudedroidViews.newText(activity, 13, R.attr.cdTextSecondary);
        note.setPadding(0, ClaudedroidViews.dp(activity, 6), 0, 0);
        content.addView(note);

        boolean isNew = entry.projectId.isEmpty();
        ClaudedroidProjects.Project current = ClaudedroidProjects.current(activity);
        String project = activity.getString(R.string.claudedroid_schedule_project, projectName(activity, isNew ? current.id : entry.projectId));
        Runnable show = () -> {
            when.setText(draft.isTimed() ? activity.getString(R.string.claudedroid_schedule_at, time(draft.hour, draft.minute))
                : condition(activity, draft.trigger, draft.folder));
            daily.setText(draft.isTimed() ? R.string.claudedroid_schedule_every_day : R.string.claudedroid_schedule_every_time);
            note.setText(draft.isTimed() ? project : project + "\n\n" + activity.getString(R.string.claudedroid_schedule_late));
        };
        show.run();
        when.setOnClickListener(v -> chooseWhen(activity, draft, show));

        ScrollView scroll = new ScrollView(activity); // the keyboard leaves little room
        scroll.addView(content);
        AlertDialog dialog = new AlertDialog.Builder(activity)
            .setTitle(isNew ? R.string.claudedroid_schedule_new : R.string.claudedroid_schedule_edit)
            .setView(scroll)
            .setPositiveButton(R.string.claudedroid_style_save, (d, which) -> {
                entry.prompt = prompt.getText().toString().trim();
                entry.trigger = draft.trigger;
                entry.folder = draft.folder;
                entry.hour = draft.hour;
                entry.minute = draft.minute;
                entry.daily = daily.isChecked();
                entry.enabled = true;
                fromNow(activity, entry);
                if (isNew) entry.projectId = current.id;
                ClaudedroidSchedule.put(activity, entry);
                Toast.makeText(activity, activity.getString(R.string.claudedroid_schedule_saved, describe(activity, entry)), Toast.LENGTH_LONG).show();
                if (changed != null) changed.run();
            })
            .setNegativeButton(R.string.claudedroid_chat_cancel, null)
            .show();
        // Nothing to save until there is something to ask.
        Button save = dialog.getButton(AlertDialog.BUTTON_POSITIVE);
        save.setEnabled(!entry.prompt.trim().isEmpty());
        prompt.addTextChangedListener(new android.text.TextWatcher() {
            @Override public void beforeTextChanged(CharSequence text, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence text, int start, int before, int count) {}
            @Override public void afterTextChanged(android.text.Editable text) { save.setEnabled(!text.toString().trim().isEmpty()); }
        });
    }

    private static void chooseWhen(Activity activity, Entry draft, Runnable changed) {
        ClaudedroidSheet sheet = new ClaudedroidSheet(activity, activity.getString(R.string.claudedroid_schedule_when));
        for (String trigger : ClaudedroidTriggers.ALL) {
            String name = ClaudedroidTriggers.TIME.equals(trigger) ? activity.getString(R.string.claudedroid_schedule_time) : condition(activity, trigger, "");
            sheet.option(name, null, trigger.equals(draft.trigger), () -> {
                if (ClaudedroidTriggers.TIME.equals(trigger)) {
                    new TimePickerDialog(activity, (picker, hour, minute) -> {
                        draft.trigger = trigger;
                        draft.hour = hour;
                        draft.minute = minute;
                        changed.run();
                    }, draft.hour, draft.minute, DateFormat.is24HourFormat(activity)).show();
                } else if (ClaudedroidTriggers.FILE.equals(trigger)) {
                    ClaudedroidFiles.chooseFolder(activity, null, folder -> {
                        draft.trigger = trigger;
                        draft.folder = folder.getAbsolutePath();
                        changed.run();
                    });
                } else {
                    draft.trigger = trigger;
                    changed.run();
                }
            }).icon(icon(trigger));
        }
        sheet.show();
    }
}
