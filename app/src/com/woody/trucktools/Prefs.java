package com.woody.trucktools;

import android.content.Context;
import android.content.SharedPreferences;

/** Everything the app remembers, in one place. */
public final class Prefs {
    // San Francisco until the unit has a GPS fix.
    static final double DEFAULT_LAT = 37.7749;
    static final double DEFAULT_LON = -122.4194;

    private final SharedPreferences p;

    public Prefs(Context c) {
        p = c.getSharedPreferences("trucktools", Context.MODE_PRIVATE);
    }

    public boolean autoOn() { return p.getBoolean("auto", false); }
    public void setAutoOn(boolean v) { p.edit().putBoolean("auto", v).apply(); }

    public int dayLevel() { return p.getInt("day", 100); }
    public void setDayLevel(int v) { p.edit().putInt("day", v).apply(); }

    public int nightLevel() { return p.getInt("night", 25); }
    public void setNightLevel(int v) { p.edit().putInt("night", v).apply(); }

    public double lat() { return Double.longBitsToDouble(p.getLong("lat", Double.doubleToLongBits(DEFAULT_LAT))); }
    public double lon() { return Double.longBitsToDouble(p.getLong("lon", Double.doubleToLongBits(DEFAULT_LON))); }
    public boolean hasFix() { return p.contains("lat"); }
    public long fixTime() { return p.getLong("fixTime", 0); }

    public void setFix(double lat, double lon, long time) {
        p.edit().putLong("lat", Double.doubleToLongBits(lat))
                .putLong("lon", Double.doubleToLongBits(lon))
                .putLong("fixTime", time).apply();
    }
}
