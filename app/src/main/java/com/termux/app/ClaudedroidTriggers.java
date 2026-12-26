package com.termux.app;

import android.app.job.JobInfo;
import android.app.job.JobScheduler;
import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.NetworkInfo;
import android.net.NetworkRequest;
import android.os.BatteryManager;
import android.os.Build;
import android.os.SystemClock;

import androidx.annotation.Nullable;

import com.termux.R;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Claudedroid: scheduled tasks that wait for something and not for a time: the charger, the Wi-Fi or
 * a new file in a folder. An app that is closed is not told about any of them, so Android's
 * JobScheduler wakes it up ({@link ClaudedroidTriggerJob}), in its own time: it can be some minutes
 * later. While the app is alive it hears about the charger and the Wi-Fi at once ({@link #listen}).
 */
final class ClaudedroidTriggers {

    static final String TIME = "time", POWER = "power", WIFI = "wifi", FILE = "file";
    static final String[] ALL = {TIME, POWER, WIFI, FILE};

    static final int JOB_POWER = 1805, JOB_WIFI = 1806, JOB_LOOK = 1807;
    /** How often it looks for new files, and whether the charger or the Wi-Fi went away. Android's minimum. */
    private static final long LOOK_MS = 15 * 60_000;
    /** A task does not run again sooner: a Wi-Fi can come and go all the time, and each run has its cost. */
    static final long PAUSE_MS = 15 * 60_000;
    /** A file that changed less than this ago may not be whole yet. */
    static final long UNFINISHED_MS = 10_000;
    private static final int MAX_NAMES = 20_000, MAX_LISTED = 50;

    private static final ExecutorService sWorker = Executors.newSingleThreadExecutor();
    /** The tasks that are running, or waiting for their turn. */
    private static final Set<String> sRunning = Collections.synchronizedSet(new HashSet<>());
    /** Until when (elapsed time) not to ask Android again about the charger and the Wi-Fi. */
    private static volatile long sWait;

    private ClaudedroidTriggers() {}

    /** While the app is alive. Android says now how things are, too. */
    static void listen(Context app) {
        IntentFilter filter = new IntentFilter(Intent.ACTION_POWER_CONNECTED);
        filter.addAction(Intent.ACTION_POWER_DISCONNECTED);
        filter.addAction(ConnectivityManager.CONNECTIVITY_ACTION);
        app.registerReceiver(new BroadcastReceiver() {
            @Override
            public void onReceive(Context context, Intent intent) {
                look(context, null);
            }
        }, filter);
    }

    /** Looks, in the background, for tasks whose moment came. @param then on that thread, with whether there was one */
    static void look(Context context, @Nullable androidx.core.util.Consumer<Boolean> then) {
        Context app = context.getApplicationContext();
        sWorker.execute(() -> {
            boolean found = check(app);
            if (then != null) then.accept(found);
        });
    }

    private static boolean check(Context context) {
        boolean waiting = false;
        for (ClaudedroidSchedule.Entry entry : ClaudedroidSchedule.list()) waiting |= entry.enabled && !entry.isTimed();
        if (!waiting) return false;

        boolean power = isCharging(context), wifi = isOnWifi(context), found = false;
        long now = System.currentTimeMillis();
        synchronized (ClaudedroidSchedule.class) { // nobody changes the list meanwhile
            List<ClaudedroidSchedule.Entry> entries = ClaudedroidSchedule.list();
            for (ClaudedroidSchedule.Entry entry : entries) {
                if (!entry.enabled || entry.isTimed() || sRunning.contains(entry.id)) continue;
                List<String> added = due(entry, POWER.equals(entry.trigger) ? power : wifi,
                    FILE.equals(entry.trigger) ? names(new File(entry.folder), now - UNFINISHED_MS, entry.seen) : null, now);
                if (added == null) continue;
                found = true;
                if (!entry.daily) entry.enabled = false;
                ClaudedroidSchedule.start(context, entry, describe(context, entry.folder, added));
            }
            ClaudedroidSchedule.save(context, entries);
        }
        return found;
    }

    /**
     * Whether it is this task's moment: the first time that its condition is met after not being met.
     *
     * @param on    whether it is charging, or on Wi-Fi
     * @param names the files in the folder, or null when it cannot be read
     * @return null when it is not; the new files when it is (none for the charger and the Wi-Fi)
     */
    @Nullable
    static List<String> due(ClaudedroidSchedule.Entry entry, boolean on, @Nullable List<String> names, long now) {
        boolean paused = now - entry.last < PAUSE_MS && now >= entry.last;
        if (FILE.equals(entry.trigger)) {
            if (names == null || paused) return null;
            List<String> added = new ArrayList<>(names);
            added.removeAll(new HashSet<>(entry.seen));
            entry.seen = names; // the ones that were deleted can come back
            if (added.isEmpty()) return null;
            entry.last = now;
            return added;
        }
        if (!on) entry.armed = true;
        if (!on || !entry.armed || paused) return null;
        entry.armed = false;
        entry.last = now;
        return new ArrayList<>();
    }

    /** From now on: not for the charger that is already connected, or the files that are already there. */
    static void arm(Context context, ClaudedroidSchedule.Entry entry) {
        entry.last = 0;
        entry.armed = !(POWER.equals(entry.trigger) ? isCharging(context) : isOnWifi(context));
        List<String> names = FILE.equals(entry.trigger) ? names(new File(entry.folder), Long.MAX_VALUE, Collections.emptyList()) : null;
        entry.seen = names == null ? new ArrayList<>() : names;
    }

    /** What it does in its folder meanwhile does not count. */
    static void started(String id) {
        sRunning.add(id);
    }

    /** The task ended. The files it made in the folder are not new ones, or it would never stop. */
    static void finished(Context context, String id) {
        synchronized (ClaudedroidSchedule.class) {
            List<ClaudedroidSchedule.Entry> entries = ClaudedroidSchedule.list();
            for (ClaudedroidSchedule.Entry entry : entries) {
                if (!entry.id.equals(id) || !FILE.equals(entry.trigger)) continue;
                List<String> names = names(new File(entry.folder), Long.MAX_VALUE, entry.seen);
                if (names != null) entry.seen = names;
                entry.last = System.currentTimeMillis();
                ClaudedroidSchedule.save(context, entries);
            }
        }
        sRunning.remove(id);
    }

    /**
     * The files of a folder that are whole: not the hidden ones, nor a download that has not finished.
     *
     * @param seen the ones that were there already: they still are, even one that is changing now (a log)
     */
    @Nullable
    static List<String> names(File folder, long before, List<String> seen) {
        String[] all = folder.list();
        if (all == null) return null;
        Set<String> known = new HashSet<>(seen);
        List<String> names = new ArrayList<>();
        for (String name : all) {
            if (names.size() >= MAX_NAMES) break;
            if (!known.contains(name)) {
                if (name.startsWith(".") || name.toLowerCase(Locale.ROOT).matches(".*\\.(crdownload|part|partial|tmp|download|opdownload)")) continue;
                File file = new File(folder, name);
                if (!file.isFile() || file.lastModified() >= before) continue;
            }
            names.add(name);
        }
        Collections.sort(names);
        return names;
    }

    /** What Claude is told besides the task: which files are new. */
    private static String describe(Context context, String folder, List<String> added) {
        if (added.isEmpty()) return "";
        StringBuilder text = new StringBuilder(ClaudedroidLocale.getString(context, R.string.claudedroid_schedule_new_files, folder));
        for (int i = 0; i < Math.min(added.size(), MAX_LISTED); i++) text.append("\n- ").append(added.get(i).replaceAll("\\s", " "));
        if (added.size() > MAX_LISTED) text.append("\n- … (+").append(added.size() - MAX_LISTED).append(")");
        return text.toString();
    }

    // ---------------------------------------------------------------- the phone

    private static boolean isCharging(Context context) {
        Intent battery = context.registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
        return battery != null && battery.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0;
    }

    private static boolean isOnWifi(Context context) {
        ConnectivityManager manager = (ConnectivityManager) context.getSystemService(Context.CONNECTIVITY_SERVICE);
        if (manager == null) return false;
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) {
            NetworkInfo info = manager.getActiveNetworkInfo();
            return info != null && info.isConnected() && info.getType() == ConnectivityManager.TYPE_WIFI;
        }
        Network network = manager.getActiveNetwork();
        NetworkCapabilities capabilities = network == null ? null : manager.getNetworkCapabilities(network);
        return capabilities != null && capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI);
    }

    /** Asks Android to wake the app up for the tasks that are on, and for nothing else. */
    static void schedule(Context context, List<ClaudedroidSchedule.Entry> entries) {
        JobScheduler jobs = (JobScheduler) context.getSystemService(Context.JOB_SCHEDULER_SERVICE);
        if (jobs == null) return;
        long now = System.currentTimeMillis(), never = Long.MAX_VALUE, power = never, wifi = never; // in how long
        boolean look = false;
        for (ClaudedroidSchedule.Entry entry : entries) {
            if (!entry.enabled || entry.isTimed()) continue;
            if (FILE.equals(entry.trigger) || !entry.armed) { // not armed: to know when the charger or the Wi-Fi goes away
                look = true;
                continue;
            }
            long wait = Math.max(0, Math.min(PAUSE_MS, entry.last + PAUSE_MS - now));
            if (POWER.equals(entry.trigger)) power = Math.min(power, wait);
            else wifi = Math.min(wifi, wait);
        }
        long refused = Math.max(0, sWait - SystemClock.elapsedRealtime());
        if (power == never) jobs.cancel(JOB_POWER);
        else jobs.schedule(job(context, JOB_POWER).setRequiresCharging(true).setMinimumLatency(Math.max(power, refused)).build());
        if (wifi == never) {
            jobs.cancel(JOB_WIFI);
        } else {
            JobInfo.Builder job = job(context, JOB_WIFI).setMinimumLatency(Math.max(wifi, refused));
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P)
                job.setRequiredNetwork(new NetworkRequest.Builder().addTransportType(NetworkCapabilities.TRANSPORT_WIFI).build());
            else job.setRequiredNetworkType(JobInfo.NETWORK_TYPE_UNMETERED);
            jobs.schedule(job.build());
        }
        if (!look) jobs.cancel(JOB_LOOK);
        else if (!isPending(jobs)) jobs.schedule(job(context, JOB_LOOK).setPeriodic(LOOK_MS).build()); // asked again, it would start over
    }

    private static JobInfo.Builder job(Context context, int id) {
        return new JobInfo.Builder(id, new ComponentName(context, ClaudedroidTriggerJob.class)).setPersisted(true);
    }

    private static boolean isPending(JobScheduler jobs) {
        for (JobInfo job : jobs.getAllPendingJobs()) if (job.getId() == JOB_LOOK) return true;
        return false;
    }

    /** Android woke the app up. @param finished on another thread */
    static void onJob(Context context, int job, Runnable finished) {
        Context app = context.getApplicationContext();
        look(app, found -> {
            if (!found && job != JOB_LOOK) { // Android says that it is charging and the phone says no: it would call again and again
                sWait = SystemClock.elapsedRealtime() + LOOK_MS;
                ClaudedroidSchedule.reschedule(app);
            }
            finished.run();
        });
    }
}
