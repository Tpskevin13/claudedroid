package com.termux.app;

import android.app.Activity;
import android.app.AlarmManager;
import android.app.AlertDialog;
import android.app.PendingIntent;
import android.app.TimePickerDialog;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.text.InputType;
import android.text.format.DateFormat;
import android.util.TypedValue;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;

import com.termux.R;
import com.termux.shared.termux.TermuxConstants;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.List;
import java.util.UUID;

/**
 * Claudedroid: scheduled tasks ("every day at 9, summarize my notes"). Kept in
 * ~/.claudedroid/schedules.json. One exact alarm waits for the next one; then
 * {@link ClaudedroidScheduleService} runs Claude in the task's project, keeps the answer as a chat
 * of that project and notifies it. Alarms are set again after a restart or an update
 * ({@link ClaudedroidScheduleReceiver}) and when the app opens.
 */
final class ClaudedroidSchedule {

    static final String ACTION_RUN = "com.claudedroid.SCHEDULE_RUN";

    static final class Entry {
        String id = UUID.randomUUID().toString();
        String prompt = "";
        String projectId = "";
        int hour = 9, minute = 0;
        /** Every day; otherwise once. */
        boolean daily = true;
        boolean enabled = true;
        /** When it was made, and when it last ran: the next time comes after both. */
        long created = System.currentTimeMillis(), last;

        JSONObject toJson() throws Exception {
            return new JSONObject().put("id", id).put("prompt", prompt).put("project", projectId).put("hour", hour)
                .put("minute", minute).put("daily", daily).put("enabled", enabled).put("created", created).put("last", last);
        }

        static Entry fromJson(JSONObject json) {
            Entry entry = new Entry();
            entry.id = json.optString("id", entry.id);
            entry.prompt = json.optString("prompt");
            entry.projectId = json.optString("project");
            entry.hour = json.optInt("hour", 9);
            entry.minute = json.optInt("minute");
            entry.daily = json.optBoolean("daily", true);
            entry.enabled = json.optBoolean("enabled", true);
            entry.created = json.optLong("created", System.currentTimeMillis());
            entry.last = json.optLong("last");
            return entry;
        }

        /** The first time at hour:minute after both its creation and its last run. */
        long next() {
            Calendar calendar = Calendar.getInstance();
            calendar.setTimeInMillis(Math.max(created, last));
            calendar.set(Calendar.SECOND, 0);
            calendar.set(Calendar.MILLISECOND, 0);
            long base = Math.max(created, last);
            calendar.set(Calendar.HOUR_OF_DAY, hour);
            calendar.set(Calendar.MINUTE, minute);
            if (calendar.getTimeInMillis() <= base) calendar.add(Calendar.DAY_OF_YEAR, 1);
            return calendar.getTimeInMillis();
        }

        /**
         * It runs now. That can be up to a minute early (together with another task): its own time
         * counts as done, or it would run again when that minute comes.
         */
        void ran(long now) {
            last = Math.max(now, next());
        }

        String title() {
            String text = prompt.trim().replaceAll("\\s+", " ");
            return text.length() > 60 ? text.substring(0, 60) + "…" : text;
        }
    }

    private ClaudedroidSchedule() {}

    private static File file() {
        return new File(TermuxConstants.TERMUX_HOME_DIR_PATH, ".claudedroid/schedules.json");
    }

    static synchronized List<Entry> list() {
        List<Entry> entries = new ArrayList<>();
        try {
            JSONArray array = new JSONArray(ClaudedroidTheme.readFile(file()));
            for (int i = 0; i < array.length(); i++) {
                JSONObject json = array.optJSONObject(i);
                if (json != null) entries.add(Entry.fromJson(json));
            }
        } catch (Exception ignored) {}
        return entries;
    }

    @Nullable
    static Entry find(String id) {
        for (Entry entry : list()) if (entry.id.equals(id)) return entry;
        return null;
    }

    static synchronized void save(Context context, List<Entry> entries) {
        try {
            JSONArray array = new JSONArray();
            for (Entry entry : entries) array.put(entry.toJson());
            ClaudedroidTheme.writeFile(file(), array.toString());
        } catch (Exception ignored) {}
        reschedule(context);
    }

    /** Puts one entry in place of the one with its id (or adds it). */
    static void put(Context context, Entry changed) {
        List<Entry> entries = list();
        boolean found = false;
        for (int i = 0; i < entries.size(); i++)
            if (entries.get(i).id.equals(changed.id)) {
                entries.set(i, changed);
                found = true;
            }
        if (!found) entries.add(changed);
        save(context, entries);
    }

    static boolean hasTasks(String projectId) {
        for (Entry entry : list()) if (entry.projectId.equals(projectId)) return true;
        return false;
    }

    /** The project is no longer in the list: neither are its tasks. */
    static void removeProject(Context context, String projectId) {
        if (!hasTasks(projectId)) return;
        List<Entry> entries = list();
        for (int i = entries.size() - 1; i >= 0; i--) if (entries.get(i).projectId.equals(projectId)) entries.remove(i);
        save(context, entries);
    }

    /** The same tasks, turned off (a restored backup): the user turns on the ones to run on this phone. */
    static String turnedOff(String json) throws Exception {
        JSONArray array = new JSONArray(json);
        for (int i = 0; i < array.length(); i++)
            if (array.optJSONObject(i) != null) array.getJSONObject(i).put("enabled", false);
        return array.toString();
    }

    /** One alarm, for the next task (none if nothing is on). */
    static void reschedule(Context context) {
        long next = Long.MAX_VALUE;
        for (Entry entry : list()) if (entry.enabled) next = Math.min(next, entry.next());
        AlarmManager alarms = (AlarmManager) context.getSystemService(Context.ALARM_SERVICE);
        if (alarms == null) return;
        PendingIntent alarm = alarmIntent(context);
        if (next == Long.MAX_VALUE) {
            alarms.cancel(alarm);
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            alarms.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, next, alarm);
        } else {
            alarms.setExact(AlarmManager.RTC_WAKEUP, next, alarm);
        }
    }

    private static PendingIntent alarmIntent(Context context) {
        Intent intent = new Intent(context, ClaudedroidScheduleReceiver.class).setAction(ACTION_RUN);
        int flags = PendingIntent.FLAG_UPDATE_CURRENT | (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M ? PendingIntent.FLAG_IMMUTABLE : 0);
        return PendingIntent.getBroadcast(context, 18, intent, flags);
    }

    /** The alarm went off: runs every task that is due, then waits for the next one. */
    static void runDue(Context context) {
        long now = System.currentTimeMillis();
        List<Entry> entries = list();
        for (Entry entry : entries) {
            if (!entry.enabled || entry.next() > now + 60_000) continue;
            entry.ran(now);
            if (!entry.daily) entry.enabled = false;
            start(context, entry);
        }
        save(context, entries);
    }

    static void start(Context context, Entry entry) {
        ContextCompat.startForegroundService(context, new Intent(context, ClaudedroidScheduleService.class)
            .putExtra(ClaudedroidScheduleService.EXTRA_ID, entry.id));
    }

    // ---------------------------------------------------------------- Settings

    /** "Every day at 09:00 · General" / "Off". */
    static String describe(Context context, Entry entry) {
        String time = String.format(java.util.Locale.ROOT, "%02d:%02d", entry.hour, entry.minute);
        String when = context.getString(entry.daily ? R.string.claudedroid_schedule_daily : R.string.claudedroid_schedule_once, time);
        if (!entry.enabled) when = context.getString(R.string.claudedroid_schedule_off);
        return when + " · " + projectName(context, entry.projectId);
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
        for (Entry entry : list())
            sheet.option(entry.title(), describe(activity, entry), false, () -> actions(activity, entry, changed))
                .icon(R.drawable.claudedroid_ic_calendar, entry.enabled ? 0 : R.attr.cdTextSecondary);
        sheet.option(activity.getString(R.string.claudedroid_schedule_new), null, false, () -> edit(activity, new Entry(), changed))
            .icon(R.drawable.claudedroid_ic_plus);
        sheet.show();
    }

    private static void actions(Activity activity, Entry entry, @Nullable Runnable changed) {
        new ClaudedroidSheet(activity, entry.title())
            .option(activity.getString(R.string.claudedroid_schedule_run_now), null, false, () -> {
                start(activity, entry);
                Toast.makeText(activity, R.string.claudedroid_schedule_started, Toast.LENGTH_SHORT).show();
            }).icon(R.drawable.claudedroid_ic_send)
            .option(activity.getString(R.string.claudedroid_schedule_edit), null, false, () -> edit(activity, entry, changed))
            .icon(R.drawable.claudedroid_ic_edit)
            .option(activity.getString(entry.enabled ? R.string.claudedroid_schedule_turn_off : R.string.claudedroid_schedule_turn_on), null, false, () -> {
                entry.enabled = !entry.enabled;
                if (entry.enabled) entry.created = System.currentTimeMillis(); // from now on, not a missed time
                put(activity, entry);
                if (changed != null) changed.run();
            }).icon(R.drawable.claudedroid_ic_timer)
            .option(activity.getString(R.string.claudedroid_schedule_delete), null, false, () -> {
                List<Entry> entries = list();
                for (int i = entries.size() - 1; i >= 0; i--) if (entries.get(i).id.equals(entry.id)) entries.remove(i);
                save(activity, entries);
                if (changed != null) changed.run();
            }).icon(R.drawable.claudedroid_ic_delete, R.attr.cdError)
            .show();
    }

    /** What to ask, at what time, every day or once; in the current project (new tasks). */
    private static void edit(Activity activity, Entry entry, @Nullable Runnable changed) {
        float density = activity.getResources().getDisplayMetrics().density;
        int pad = Math.round(20 * density);
        LinearLayout content = new LinearLayout(activity);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(pad, pad / 2, pad, 0);

        EditText prompt = new EditText(activity);
        prompt.setHint(R.string.claudedroid_schedule_prompt_hint);
        prompt.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        prompt.setMinLines(3);
        prompt.setText(entry.prompt);
        content.addView(prompt);

        final int[] time = {entry.hour, entry.minute};
        Button when = new Button(activity, null, android.R.attr.borderlessButtonStyle);
        when.setAllCaps(false);
        when.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        Runnable showTime = () -> when.setText(activity.getString(R.string.claudedroid_schedule_at,
            String.format(java.util.Locale.ROOT, "%02d:%02d", time[0], time[1])));
        showTime.run();
        when.setOnClickListener(v -> new TimePickerDialog(activity, (picker, hour, minute) -> {
            time[0] = hour;
            time[1] = minute;
            showTime.run();
        }, time[0], time[1], DateFormat.is24HourFormat(activity)).show());
        content.addView(when);

        CheckBox daily = new CheckBox(activity);
        daily.setText(R.string.claudedroid_schedule_every_day);
        daily.setChecked(entry.daily);
        content.addView(daily);

        boolean isNew = entry.projectId.isEmpty();
        ClaudedroidProjects.Project current = ClaudedroidProjects.current(activity);
        TextView project = new TextView(activity);
        project.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        project.setTextColor(ClaudedroidTheme.color(activity, R.attr.cdTextSecondary));
        project.setText(activity.getString(R.string.claudedroid_schedule_project,
            isNew ? projectName(activity, current.id) : projectName(activity, entry.projectId)));
        project.setPadding(0, Math.round(6 * density), 0, 0);
        content.addView(project);

        AlertDialog dialog = new AlertDialog.Builder(activity)
            .setTitle(isNew ? R.string.claudedroid_schedule_new : R.string.claudedroid_schedule_edit)
            .setView(content)
            .setPositiveButton(R.string.claudedroid_style_save, (d, which) -> {
                entry.prompt = prompt.getText().toString().trim();
                entry.hour = time[0];
                entry.minute = time[1];
                entry.daily = daily.isChecked();
                entry.enabled = true;
                entry.created = System.currentTimeMillis();
                if (isNew) entry.projectId = current.id;
                put(activity, entry);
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
}
