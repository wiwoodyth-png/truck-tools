package com.woody.trucktools;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** Restarts auto brightness after the unit boots or wakes from ACC off. */
public class BootReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        AutoBrightnessService.start(context); // brightness if on, plus the update backup
        com.woody.trucktools.remote.RemoteJob.schedule(context);
    }
}
