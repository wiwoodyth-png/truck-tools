package com.woody.trucktools;

import android.app.Application;

import com.woody.trucktools.remote.Reporter;

import java.io.PrintWriter;
import java.io.StringWriter;

/**
 * Catches any crash in any part of the app and queues it as an error report, which goes out on
 * the next wifi check. Then lets Android handle the crash as normal.
 */
public class TruckToolsApp extends Application {
    @Override
    public void onCreate() {
        super.onCreate();
        final Thread.UncaughtExceptionHandler previous = Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler((thread, ex) -> {
            try {
                StringWriter sw = new StringWriter();
                ex.printStackTrace(new PrintWriter(sw));
                Reporter r = new Reporter(this);
                // Write only; uploading from a dying process is not reliable.
                r.queue("crash-" + Reporter.stamp() + ".txt",
                        r.snapshot() + "\nthread " + thread.getName() + "\n\n" + sw);
            } catch (Throwable ignored) {
            }
            try {
                // A home screen that keeps crashing would leave the unit with no usable Home key.
                // Two crashes within two minutes while ours is the home screen: put the original back.
                if (HomeSetup.isOn(this)) {
                    android.content.SharedPreferences hp = HomeSetup.prefs(this);
                    long now = System.currentTimeMillis();
                    long last = hp.getLong("lastCrash", 0);
                    hp.edit().putLong("lastCrash", now).commit();
                    if (now - last < 120_000) {
                        HomeSetup.turnOff(this);
                        hp.edit().putBoolean("autoReverted", true).commit();
                    }
                }
            } catch (Throwable ignored) {
            }
            if (previous != null) previous.uncaughtException(thread, ex);
        });
    }
}
