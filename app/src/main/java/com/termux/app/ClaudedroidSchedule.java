package com.termux.app;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.os.Build;

import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;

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
 * ({@link ClaudedroidScheduleReceiver}) and when the app opens. Those that wait for something else
 * are in {@link ClaudedroidTriggers}; the list and its dialogs, in {@link ClaudedroidScheduleSheet}.
 */
final class ClaudedroidSchedule {

    static final String ACTION_RUN = "com.claudedroid.SCHEDULE_RUN";

    static final class Entry {
        String id = UUID.randomUUID().toString();
        String prompt = "";
        String projectId = "";
        /** What it waits for: one of {@link ClaudedroidTriggers#ALL}. */
        String trigger = ClaudedroidTriggers.TIME;
        int hour = 9, minute = 0;
        /** Every day, or every time; otherwise once. */
        boolean daily = true;
        boolean enabled = true;
        /** When it was made, and when it last ran: the next time comes after both. */
        long created = System.currentTimeMillis(), last;
        /** FILE: where the files appear, and the ones that were already there. */
        String folder = "";
        List<String> seen = new ArrayList<>();
        /** POWER and WIFI: it was seen without it, so the next time counts. */
        boolean armed = true;

        boolean isTimed() {
            return ClaudedroidTriggers.TIME.equals(trigger);
        }

        JSONObject toJson() throws Exception {
            JSONObject json = new JSONObject().put("id", id).put("prompt", prompt).put("project", projectId).put("hour", hour)
                .put("minute", minute).put("daily", daily).put("enabled", enabled).put("created", created).put("last", last);
            if (!isTimed()) json.put("trigger", trigger).put("folder", folder).put("seen", new JSONArray(seen)).put("armed", armed);
            return json;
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
            entry.trigger = json.optString("trigger", entry.trigger);
            entry.folder = json.optString("folder");
            entry.armed = json.optBoolean("armed", true);
            JSONArray seen = json.optJSONArray("seen");
            for (int i = 0; seen != null && i < seen.length(); i++) entry.seen.add(seen.optString(i));
            return entry;
        }

        /** The first time at hour:minute after both its creation and its last run. Never, if it does not wait for a time. */
        long next() {
            if (!isTimed()) return Long.MAX_VALUE;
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
    static synchronized void put(Context context, Entry changed) {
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

    static synchronized void remove(Context context, String id) {
        List<Entry> entries = list();
        for (int i = entries.size() - 1; i >= 0; i--) if (entries.get(i).id.equals(id)) entries.remove(i);
        save(context, entries);
    }

    static boolean hasTasks(String projectId) {
        for (Entry entry : list()) if (entry.projectId.equals(projectId)) return true;
        return false;
    }

    /** The project is no longer in the list: neither are its tasks. */
    static synchronized void removeProject(Context context, String projectId) {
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

    /** One alarm, for the next task (none if nothing is on), and Android's jobs for those that wait for something else. */
    static void reschedule(Context context) {
        List<Entry> entries = list();
        ClaudedroidTriggers.schedule(context, entries);
        long next = Long.MAX_VALUE;
        for (Entry entry : entries) if (entry.enabled) next = Math.min(next, entry.next());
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
    static synchronized void runDue(Context context) {
        long now = System.currentTimeMillis();
        List<Entry> entries = list();
        for (Entry entry : entries) {
            if (!entry.enabled || entry.next() > now + 60_000) continue;
            entry.ran(now);
            if (!entry.daily) entry.enabled = false;
            start(context, entry, "");
        }
        save(context, entries);
    }

    /** @param more something else to tell Claude (the files that appeared), or "" */
    static void start(Context context, Entry entry, String more) {
        ClaudedroidTriggers.started(entry.id);
        ContextCompat.startForegroundService(context, new Intent(context, ClaudedroidScheduleService.class)
            .putExtra(ClaudedroidScheduleService.EXTRA_ID, entry.id).putExtra(ClaudedroidScheduleService.EXTRA_MORE, more));
    }
}
