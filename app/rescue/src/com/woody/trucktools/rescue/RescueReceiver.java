package com.woody.trucktools.rescue;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInstaller;
import android.util.Log;

/** Boot, the hourly alarm, and install results. */
public class RescueReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(final Context ctx, Intent intent) {
        String action = intent.getAction();
        if (Rescue.ACTION_RESULT.equals(action)) {
            int st = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE);
            String msg = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE);
            String s = st == PackageInstaller.STATUS_SUCCESS ? "Installed the latest Truck Tools."
                    : "Install of Truck Tools failed: " + msg;
            Log.i(Rescue.TAG, s);
            Rescue.setStatus(ctx, s);
            return;
        }
        Rescue.schedule(ctx);
        if (Rescue.ACTION_WAKE.equals(action)) return; // just keep the alarm alive
        final PendingResult pr = goAsync();
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    Rescue.check(ctx, false);
                } catch (Throwable t) {
                    Log.w(Rescue.TAG, "rescue check failed", t);
                } finally {
                    pr.finish();
                }
            }
        }, "rescue-check").start();
    }
}
