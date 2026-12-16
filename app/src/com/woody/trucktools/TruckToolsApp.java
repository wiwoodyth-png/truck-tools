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
            if (previous != null) previous.uncaughtException(thread, ex);
        });
    }
}
