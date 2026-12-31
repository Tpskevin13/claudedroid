package com.termux.app;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/**
 * Claudedroid: the scheduled tasks' alarm (runs the ones that are due), and after a restart or an
 * update of the app, when Android forgets alarms, sets it again.
 */
public final class ClaudedroidScheduleReceiver extends BroadcastReceiver {

    @Override
    public void onReceive(Context context, Intent intent) {
        if (ClaudedroidSchedule.ACTION_RUN.equals(intent.getAction())) ClaudedroidSchedule.runDue(context);
        else if (ClaudedroidPlan.ACTION_BACK.equals(intent.getAction())) ClaudedroidPlan.back(context);
        else { ClaudedroidSchedule.reschedule(context); ClaudedroidPlan.scheduleBack(context); }
    }
}
