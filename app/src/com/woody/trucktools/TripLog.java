package com.woody.trucktools;

import android.content.Context;
import android.content.SharedPreferences;
import android.location.Location;
import android.location.LocationListener;
import android.location.LocationManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import com.woody.trucktools.remote.Reporter;

import java.io.File;
import java.io.FileWriter;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * Trip log (0.5.0): GPS trips with miles, times and speeds.
 *
 * A trip starts the first time the truck moves faster than about 7 mph and ends after 5 minutes
 * standing still, or when the screen goes off (the truck is switched off). While a trip runs a
 * point is written every 15 seconds or 100 metres to files/trips/trip-<start>.csv. At the end a
 * summary plus the points goes into the report queue, which uploads at the next online check.
 * Odometer totals are kept in preferences so the Truck Tools screen can show them.
 *
 * Fixes with poor accuracy (over 50 m) or impossible jumps (over 90 mph between points) are not
 * counted toward miles. Nothing here may crash the service it lives in.
 */
final class TripLog {
    static final String TAG = "TruckTools";
    private static final float START_MPS = 3.0f;           // about 7 mph
    private static final long STOP_AFTER_MS = 5 * 60_000;
    private static final long POINT_EVERY_MS = 15_000;
    private static final float POINT_EVERY_M = 100f;
    private static final float MAX_ACCURACY_M = 50f;
    private static final float MAX_JUMP_MPS = 40f;          // about 90 mph
    static final double M_PER_MILE = 1609.344;

    private final Context ctx;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private LocationManager lm;

    private boolean inTrip;
    private long startAt, lastMoveAt, lastPointAt;
    private double meters;
    private float maxMps;
    private Location last, lastPoint, startFix;
    private File csv;

    TripLog(Context ctx) {
        this.ctx = ctx.getApplicationContext();
    }

    static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences("trips", Context.MODE_PRIVATE);
    }

    /** Total miles counted by Truck Tools since the trip log started. */
    static double totalMiles(Context c) {
        return Double.longBitsToDouble(prefs(c).getLong("totalMeters", 0)) / M_PER_MILE;
    }

    /** One line about the last finished trip, for the screen. */
    static String lastTripLine(Context c) {
        return prefs(c).getString("lastTrip", "No trips yet");
    }

    void start() {
        try {
            recover();
            ObdLog.recover(ctx);
        } catch (Throwable t) {
            Log.w(TAG, "trip recovery failed", t);
        }
        try {
            lm = (LocationManager) ctx.getSystemService(Context.LOCATION_SERVICE);
            if (lm != null) lm.requestLocationUpdates(LocationManager.GPS_PROVIDER, 2000, 0, gps);
        } catch (SecurityException | IllegalArgumentException e) {
            Log.w(TAG, "trip log has no GPS", e);
        }
    }

    void stop() {
        end("service stopped");
        try {
            if (lm != null) lm.removeUpdates(gps);
        } catch (Exception ignored) {
        }
        handler.removeCallbacksAndMessages(null);
    }

    private final LocationListener gps = new LocationListener() {
        @Override public void onLocationChanged(Location l) {
            try {
                onFix(l);
            } catch (Throwable t) {
                Log.w(TAG, "trip log fix failed", t);
            }
        }
        @Override public void onStatusChanged(String p, int s, Bundle b) {}
        @Override public void onProviderEnabled(String p) {}
        @Override public void onProviderDisabled(String p) {}
    };

    private final Runnable idleCheck = new Runnable() {
        @Override public void run() {
            if (inTrip && System.currentTimeMillis() - lastMoveAt >= STOP_AFTER_MS) {
                end("stopped 5 minutes");
            } else if (inTrip) {
                handler.postDelayed(this, 30_000);
            }
        }
    };

    void onFix(Location l) {
        if (l.hasAccuracy() && l.getAccuracy() > MAX_ACCURACY_M) return;
        long now = System.currentTimeMillis();
        float mps = l.hasSpeed() ? l.getSpeed() : 0f;
        FlashLog.speedMph = l.hasSpeed() ? mps * 2.23694f : -1f;
        if (!inTrip) {
            if (mps < START_MPS) { last = l; return; }
            begin(l, now);
        }
        if (mps >= START_MPS) lastMoveAt = now;
        if (mps > maxMps) maxMps = mps;
        if (last != null) {
            float d = last.distanceTo(l);
            double dt = Math.max((l.getTime() - last.getTime()) / 1000.0, 0.5);
            if (d / dt <= MAX_JUMP_MPS) meters += d;
        }
        last = l;
        if (lastPoint == null || now - lastPointAt >= POINT_EVERY_MS
                || lastPoint.distanceTo(l) >= POINT_EVERY_M) {
            point(l, now);
        }
    }

    private void begin(Location l, long now) {
        inTrip = true;
        startAt = now;
        lastMoveAt = now;
        meters = 0;
        maxMps = 0;
        startFix = last != null ? last : l;
        lastPoint = null;
        File dir = new File(ctx.getFilesDir(), "trips");
        if (!dir.isDirectory()) dir.mkdirs();
        csv = new File(dir, "trip-" + stamp(now) + ".csv");
        append("time,lat,lon,mph,accuracy_m\n");
        if (startFix != l) point(startFix, startFix.getTime());
        handler.postDelayed(idleCheck, 30_000);
        Log.i(TAG, "trip started");
        ObdLog.begin(ctx, stamp(now));
    }

    private void point(Location l, long now) {
        lastPoint = l;
        lastPointAt = now;
        // Remember the trip so far. The unit can lose power the moment the key turns, before any
        // "screen off" arrives; the next start then finishes this trip from what is saved here.
        prefs(ctx).edit().putLong("openStart", startAt).putLong("openEnd", Math.max(lastMoveAt, startAt))
                .putLong("openMeters", Double.doubleToRawLongBits(meters)).putFloat("openMax", maxMps)
                .putString("openCsv", csv != null ? csv.getName() : "").apply();
        append(String.format(Locale.US, "%s,%.6f,%.6f,%.1f,%.0f\n",
                new SimpleDateFormat("HH:mm:ss", Locale.US).format(new Date(l.getTime())),
                l.getLatitude(), l.getLongitude(),
                l.hasSpeed() ? l.getSpeed() * 2.23694f : -1f,
                l.hasAccuracy() ? l.getAccuracy() : -1f));
    }

    /** Ends a running trip (screen off, standing still, service stopping). Safe to call any time. */
    void end(String why) {
        ObdLog.end();
        if (!inTrip) return;
        inTrip = false;
        handler.removeCallbacks(idleCheck);
        finish(ctx, startAt, Math.max(lastMoveAt, startAt), meters, maxMps, csv, why);
    }

    /** Finishes a trip that was still open when the app last stopped (power cut at key-off). */
    private void recover() {
        SharedPreferences p = prefs(ctx);
        long start = p.getLong("openStart", 0);
        if (start == 0) return;
        String name = p.getString("openCsv", "");
        File f = name.isEmpty() ? null : new File(new File(ctx.getFilesDir(), "trips"), name);
        finish(ctx, start, p.getLong("openEnd", start), Double.longBitsToDouble(p.getLong("openMeters", 0)),
                p.getFloat("openMax", 0f), f, "power off (recovered at next start)");
    }

    /** Adds a finished trip to the totals and queues its report. Clears the saved open trip. */
    private static void finish(Context ctx, long startAt, long end, double meters, float maxMps, File csv, String why) {
        try {
            double miles = meters / M_PER_MILE;
            double hours = Math.max((end - startAt) / 3_600_000.0, 1.0 / 3600);
            SharedPreferences p = prefs(ctx);
            double total = Double.longBitsToDouble(p.getLong("totalMeters", 0)) + meters;
            String line = String.format(Locale.US, "%s, %.1f mi in %d min, top %d mph",
                    new SimpleDateFormat("EEE d MMM h:mm a", Locale.US).format(new Date(startAt)),
                    miles, Math.round((end - startAt) / 60_000.0), Math.round(maxMps * 2.23694f));
            // commit, and the open trip cleared in the same write: a trip is counted exactly once.
            p.edit().putLong("totalMeters", Double.doubleToRawLongBits(total))
                    .putInt("trips", p.getInt("trips", 0) + 1)
                    .putString("lastTrip", line)
                    .putString("history", history(p.getString("history", ""), line))
                    .remove("openStart").remove("openEnd").remove("openMeters").remove("openMax").remove("openCsv")
                    .commit();
            StringBuilder b = new StringBuilder();
            b.append("Trip ").append(stamp(startAt)).append('\n')
                    .append("start ").append(new Date(startAt)).append('\n')
                    .append("end   ").append(new Date(end)).append(" (").append(why).append(")\n")
                    .append(String.format(Locale.US, "miles %.2f%nminutes %.1f%naverage mph %.1f%ntop mph %.0f%n",
                            miles, (end - startAt) / 60_000.0, miles / hours, maxMps * 2.23694f))
                    .append(String.format(Locale.US, "odometer (Truck Tools) %.1f mi, trips %d%n%n",
                            total / M_PER_MILE, p.getInt("trips", 0)));
            if (csv != null && csv.isFile() && csv.length() < 2_000_000) {
                b.append(new String(java.nio.file.Files.readAllBytes(csv.toPath()), "UTF-8"));
                csv.delete(); // the report now holds the points
            }
            new Reporter(ctx).queue("trip-" + stamp(startAt) + ".txt", b.toString());
            Log.i(TAG, "trip ended (" + why + "): " + line);
        } catch (Throwable t) {
            Log.w(TAG, "trip end failed", t);
        }
    }
    /** Newest trip first, at most 100 lines. */
    static String history(String old, String line) {
        StringBuilder b = new StringBuilder(line);
        int n = 1;
        for (String l : old.split("\n")) {
            if (l.isEmpty() || n >= 100) continue;
            b.append('\n').append(l);
            n++;
        }
        return b.toString();
    }

    private void append(String s) {
        if (csv == null) return;
        try (FileWriter w = new FileWriter(csv, true)) {
            w.write(s);
        } catch (Exception ignored) {
        }
    }

    private static String stamp(long t) {
        return new SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(new Date(t));
    }
}
