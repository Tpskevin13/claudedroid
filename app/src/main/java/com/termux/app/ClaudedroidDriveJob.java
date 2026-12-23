package com.termux.app;

import android.app.job.JobParameters;
import android.app.job.JobService;

/** Claudedroid: the automatic copy in Google Drive (Settings › Google Drive), once a day. The service makes it. */
public class ClaudedroidDriveJob extends JobService {

    @Override
    public boolean onStartJob(JobParameters params) {
        if (ClaudedroidDrive.isDue(this)) ClaudedroidDriveService.save(this, true);
        return false; // nothing left to do here
    }

    @Override
    public boolean onStopJob(JobParameters params) {
        return false;
    }
}
