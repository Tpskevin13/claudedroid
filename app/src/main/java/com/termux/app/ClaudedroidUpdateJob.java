package com.termux.app;

import android.app.job.JobParameters;
import android.app.job.JobService;

/**
 * Claudedroid: the automatic update (Settings › About), run by Android every 12 hours on Wi-Fi.
 * It only downloads and checks the new version; the user installs it from the notification.
 */
public class ClaudedroidUpdateJob extends JobService {

    @Override
    public boolean onStartJob(JobParameters params) {
        new Thread(() -> {
            boolean again = ClaudedroidUpdater.runAuto(getApplicationContext());
            jobFinished(params, again);
        }, "claudedroid-auto-update").start();
        return true; // still working, on the thread
    }

    @Override
    public boolean onStopJob(JobParameters params) {
        return true; // stopped (Wi-Fi lost...): try again later
    }
}
