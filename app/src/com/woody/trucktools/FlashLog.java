package com.woody.trucktools;

import android.content.Context;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.SystemClock;
import android.provider.Settings;
import android.util.Log;

import com.woody.trucktools.remote.Reporter;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileReader;
import java.text.SimpleDateFormat;
import java.util.ArrayDeque;
import java.util.Date;
import java.util.Locale;

/**
 * Recorder for the screen flashing hunt (22 Dec 2026). It only reads and writes nothing to the
 * unit: every 5 seconds (every second while a mark is open) it notes supply voltage, unit and
 * processor temperature, GPS speed, time since ignition on, the backlight value and the CarPlay
 * state. The home screen's "It's flashing" button puts a mark in that list and, half a minute
 * later, queues the list as flash-<stamp>.txt. The last lines also go into every report.
 * Off: settings put global trucktools_flash_log 0.
 */
public final class FlashLog {
    private FlashLog() {}

    private static final String TAG = "TruckTools.Flash";
    private static final int KEEP = 1800;                       // 2.5 hours at 5 s
    private static final ArrayDeque<String> lines = new ArrayDeque<>();
    private static volatile int volts = -1, volts2 = -1, temp = -1;
    public static volatile float speedMph = -1f;
    private static volatile long accOnAt = SystemClock.elapsedRealtime();
    static volatile boolean compatNow;
    private static volatile boolean marked;
    private static volatile long markedAt;
    private static Handler h;
    private static Context app;
    private static boolean started;

    static boolean on(Context c) {
        return Settings.Global.getInt(c.getContentResolver(), "trucktools_flash_log", 1) == 1;
    }

    public static boolean marked() { return marked; }

    static synchronized void start(Context c, Toolkit tk) {
        if (started || tk == null) return;
        started = true;
        app = c.getApplicationContext();
        try {
            Toolkit.Listener l = new Toolkit.Listener() {
                @Override public void onUpdate(int m, int code, int[] ints) {
                    if (ints == null || ints.length == 0) return;
                    if (code == 114) volts = ints[0];
                    else if (code == 115) volts2 = ints[0];
                    else if (code == 146) temp = ints[0];
                }
            };
            tk.register(Toolkit.MODULE_MAIN, 114, l);
            tk.register(Toolkit.MODULE_MAIN, 115, l);
            tk.register(Toolkit.MODULE_MAIN, 146, l);
            HandlerThread t = new HandlerThread("flash-log");
            t.start();
            h = new Handler(t.getLooper());
            h.post(sample);
        } catch (Throwable e) {
            Log.w(TAG, "flash log not started", e);
        }
    }

    static void ignition(boolean on) {
        if (on) accOnAt = SystemClock.elapsedRealtime();
        add("-- ignition " + (on ? "on" : "off"));
    }

    private static final Runnable sample = new Runnable() {
        @Override public void run() {
            long wait = 5000;
            try {
                if (marked && SystemClock.elapsedRealtime() - markedAt > 15 * 60_000L) marked = false;
                if (on(app) && (UnitState.acc != 0 || marked)) {
                    add(String.format(Locale.US, "V=%s V2=%s unit=%sC cpu=%sC mph=%s on=%ds bl=%s link=%d%s",
                            tenth(volts), tenth(volts2), temp < 0 ? "?" : String.valueOf(temp), cpu(),
                            speedMph < 0 ? "?" : String.valueOf(Math.round(speedMph)),
                            (SystemClock.elapsedRealtime() - accOnAt) / 1000, backlight(), UnitState.linkState,
                            marked ? " FLASHING" : ""));
                    if (marked) wait = 1000;
                }
                compatNow = compat(app);
                if (!compatNow) UnitState.recheck();
            } catch (Throwable e) {
                Log.w(TAG, "sample failed", e);
            }
            h.postDelayed(this, wait);
        }
    };

    /** True while the unit is asked to behave like 0.16.0 (comparison drive). */
    public static boolean compat(Context c) {
        try {
            return Settings.Global.getInt(c.getContentResolver(), "trucktools_like_0160", 0) == 1;
        } catch (Throwable t) {
            return false;
        }
    }

    /** The home screen button: first tap "it is flashing now", second tap "it stopped". */
    public static boolean mark(final Context c) {
        marked = !marked;
        markedAt = SystemClock.elapsedRealtime();
        add(marked ? "== MARK: flashing now" : "== MARK: flashing stopped");
        if (h != null) {
            h.removeCallbacks(sample);
            h.post(sample);
            final String name = "flash-" + Reporter.stamp() + (marked ? "" : "-stopped") + ".txt";
            h.postDelayed(new Runnable() {
                @Override public void run() {
                    try {
                        new Reporter(c.getApplicationContext()).queue(name,
                                "Flash recorder, oldest first. V = supply volts, unit = the unit's own "
                                + "temperature, cpu = processor, on = seconds since ignition on, bl = backlight value.\n"
                                + UnitState.line() + "\n\n" + tail(KEEP));
                        com.woody.trucktools.remote.RemoteJob.runSoon(c.getApplicationContext());
                    } catch (Throwable e) {
                        Log.w(TAG, "flash report failed", e);
                    }
                }
            }, 30_000);
        }
        return marked;
    }

    public static String tail(int n) {
        StringBuilder b = new StringBuilder();
        synchronized (lines) {
            int skip = Math.max(0, lines.size() - n), i = 0;
            for (String s : lines) if (i++ >= skip) b.append(s).append('\n');
        }
        return b.length() == 0 ? "(nothing recorded yet)\n" : b.toString();
    }

    private static void add(String what) {
        String t = new SimpleDateFormat("HH:mm:ss", Locale.US).format(new Date());
        synchronized (lines) {
            lines.addLast(t + " " + what);
            while (lines.size() > KEEP) lines.removeFirst();
        }
    }

    private static String tenth(int v) {
        return v < 0 ? "?" : String.format(Locale.US, "%.1f", v / 10f);
    }

    private static String cpu() {
        String s = first("/sys/class/thermal/thermal_zone0/temp");
        try { return String.valueOf(Math.round(Integer.parseInt(s) / 1000f)); } catch (Exception e) { return "?"; }
    }

    private static File blFile;

    private static String backlight() {
        try {
            if (blFile == null) {
                File[] d = new File("/sys/class/backlight").listFiles();
                if (d == null || d.length == 0) return "?";
                blFile = new File(d[0], "brightness");
            }
            return first(blFile.getPath());
        } catch (Throwable t) {
            return "?";
        }
    }

    private static String first(String path) {
        try (BufferedReader r = new BufferedReader(new FileReader(path))) {
            String s = r.readLine();
            return s == null ? "?" : s.trim();
        } catch (Throwable t) {
            return "?";
        }
    }
}
