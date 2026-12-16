package com.woody.trucktools.remote;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.os.Build;

/** The "update ready" notification. Tapping it opens the Updates screen with Install now. */
public final class UpdateNotice {
    private UpdateNotice() {}

    static final int ID = 42;
    static final String CHANNEL = "updates";

    public static void show(Context ctx, String versionName) {
        NotificationManager nm = (NotificationManager) ctx.getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm == null) return;
        if (Build.VERSION.SDK_INT >= 26) {
            nm.createNotificationChannel(new NotificationChannel(CHANNEL, "Updates", NotificationManager.IMPORTANCE_DEFAULT));
        }
        Intent open = new Intent().setClassName(ctx, "com.woody.trucktools.UpdatesActivity")
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        int flags = PendingIntent.FLAG_UPDATE_CURRENT | (Build.VERSION.SDK_INT >= 23 ? PendingIntent.FLAG_IMMUTABLE : 0);
        PendingIntent pi = PendingIntent.getActivity(ctx, ID, open, flags);
        Notification.Builder b = Build.VERSION.SDK_INT >= 26 ? new Notification.Builder(ctx, CHANNEL) : new Notification.Builder(ctx);
        b.setSmallIcon(android.R.drawable.stat_sys_download_done)
                .setContentTitle("Bubbie Truck " + versionName + " is ready")
                .setContentText("Tap to install. Keep the truck on for about a minute.")
                .setContentIntent(pi)
                .setAutoCancel(true);
        nm.notify(ID, b.build());
    }

    public static void clear(Context ctx) {
        NotificationManager nm = (NotificationManager) ctx.getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm != null) nm.cancel(ID);
    }
}
