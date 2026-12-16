package com.woody.trucktools.remote;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInstaller;
import android.util.Log;

/** Records how a self-install went. On success this runs in the new version's process. */
public class InstallResultReceiver extends BroadcastReceiver {
    static final String TAG = "TruckTools";

    @Override
    public void onReceive(Context ctx, Intent intent) {
        int status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE);
        String msg = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE);
        RemoteConfig config = new RemoteConfig(ctx);
        if (status == PackageInstaller.STATUS_PENDING_USER_ACTION) {
            // Only if the unit refused the platform signature. Show Android's own install prompt.
            Intent confirm = intent.getParcelableExtra(Intent.EXTRA_INTENT);
            if (confirm != null) {
                confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                try {
                    ctx.startActivity(confirm);
                } catch (Exception e) {
                    Log.w(TAG, "could not show the install prompt", e);
                }
            }
            config.setStatus("An update is waiting for you to tap Install on the screen.");
            return;
        }
        if (status == PackageInstaller.STATUS_SUCCESS) {
            Log.i(TAG, "self-update installed");
            config.setStatus("Updated. Running the new version.");
            UpdateNotice.clear(ctx);
        } else {
            Log.w(TAG, "self-update failed: " + status + " " + msg);
            config.setStatus("Update failed to install: " + msg);
            new Reporter(ctx).report("install-failed-" + Reporter.stamp() + ".txt",
                    "PackageInstaller status " + status + ": " + msg);
        }
    }
}
