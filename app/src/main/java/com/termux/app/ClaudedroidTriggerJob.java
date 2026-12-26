package com.termux.app;

import android.app.job.JobParameters;
import android.app.job.JobService;

/** Claudedroid: Android wakes the app up for the tasks that wait for the charger, the Wi-Fi or a new file. */
public class ClaudedroidTriggerJob extends JobService {

    @Override
    public boolean onStartJob(JobParameters params) {
        ClaudedroidTriggers.onJob(this, params.getJobId(), () -> jobFinished(params, false));
        return true; // still looking, on another thread
    }

    @Override
    public boolean onStopJob(JobParameters params) {
        return false;
    }
}
