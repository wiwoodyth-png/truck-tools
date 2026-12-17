package com.woody.trucktools;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ResolveInfo;
import android.util.Log;

/**
 * Makes Truck Tools the home screen, or puts the original one back. Uses "pm set-home-activity",
 * ("cmd package set-home-activity" on Android 8.1), which a system-user app may run. The original home is remembered so Off always restores it,
 * and a home screen that keeps crashing restores it by itself (see TruckToolsApp).
 */
public final class HomeSetup {
    private HomeSetup() {}

    static final String TAG = "TruckTools";
    static final String OURS = "com.woody.trucktools/com.woody.trucktools.HomeActivity";
    static final String FALLBACK = "com.android.launcher74/com.android.launcher74.Launcher";

    static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences("home", Context.MODE_PRIVATE);
    }

    /** The home activity Android would open right now, as "package/class". */
    static String currentHome(Context c) {
        Intent i = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME);
        ResolveInfo r = c.getPackageManager().resolveActivity(i, 0);
        if (r == null || r.activityInfo == null) return null;
        return r.activityInfo.packageName + "/" + r.activityInfo.name;
    }

    static boolean isOn(Context c) {
        return OURS.equals(currentHome(c));
    }

    /** The original home screen, as remembered when ours was switched on. */
    static String original(Context c) {
        String o = prefs(c).getString("original", null);
        if (o != null && !o.startsWith("com.woody.trucktools")) return o;
        // Not remembered (installing a second home screen clears Android's choice, so at switch-on
        // time the answer was only the chooser): take the stock launcher if present, else any other.
        String other = null;
        Intent i = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME);
        for (ResolveInfo r : c.getPackageManager().queryIntentActivities(i, 0)) {
            String cn = r.activityInfo.packageName + "/" + r.activityInfo.name;
            if (cn.equals(FALLBACK)) return FALLBACK;
            if (other == null && !cn.startsWith("com.woody.trucktools")) other = cn;
        }
        return other != null ? other : FALLBACK;
    }

    static boolean turnOn(Context c) {
        String now = currentHome(c);
        if (now != null && !now.startsWith("com.woody.trucktools") && !now.startsWith("android/")) {
            prefs(c).edit().putString("original", now).commit();
        }
        String out = setHome(OURS);
        Log.i(TAG, "home on: " + out.trim());
        prefs(c).edit().putBoolean("wanted", true).commit();
        boolean on = isOn(c);
        if (on) claim(c, true);
        return on;
    }

    /**
     * Makes the Home key really open ours. Seen on the truck (16 Dec 2026): the stock launcher,
     * started at boot, keeps its task in Android's home stack, and "go home" brings that task
     * forward without asking who the default is. The seller's own launcher chooser force-stops
     * the old launcher for the same reason. The old launcher stays installed and enabled (it is
     * the unit's fallback) and simply starts again when something opens it.
     * show = also bring our home screen up now.
     */
    static void claim(Context c, boolean show) {
        try {
            if (!prefs(c).getBoolean("wanted", false) || !isOn(c)) return;
            String top = null;
            boolean running = false;
            android.app.ActivityManager am =
                    (android.app.ActivityManager) c.getSystemService(Context.ACTIVITY_SERVICE);
            Intent hi = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME);
            java.util.Set<String> others = new java.util.HashSet<>();
            for (ResolveInfo r : c.getPackageManager().queryIntentActivities(hi, 0)) {
                String p = r.activityInfo.packageName;
                if (!p.equals(c.getPackageName()) && !p.equals("com.android.settings")) others.add(p);
            }
            java.util.Set<String> stop = new java.util.HashSet<>();
            for (android.app.ActivityManager.RunningTaskInfo t : am.getRunningTasks(30)) {
                if (t.baseActivity == null) continue;
                String p = t.baseActivity.getPackageName();
                if (top == null) top = p;
                if (others.contains(p)) stop.add(p);
            }
            for (String p : stop) {
                running = true;
                Log.i(TAG, "home: stopping the old home screen " + p + ": "
                        + com.woody.trucktools.remote.ShellAccess.run("am force-stop " + p, 10000).trim());
            }
            if (show || (running && top != null && stop.contains(top))) {
                c.startActivity(hi.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            }
        } catch (Throwable t) {
            Log.w(TAG, "home claim failed", t);
        }
    }

    /**
     * Puts our home screen back as the default when Woody wants it and Android has dropped the
     * choice. Android forgets the default home whenever an app with a home screen is installed or
     * removed, and this unit then falls back to the stock launcher without asking (the framework
     * reads ro.fyt.launcher). Does nothing after Woody switched ours off or a crash loop did.
     */
    static void keep(Context c) {
        try {
            if (!prefs(c).getBoolean("wanted", false)) return;
            if (!isOn(c)) {
                Log.i(TAG, "home default was lost; setting it again: " + setHome(OURS).trim());
            }
            claim(c, false);
        } catch (Throwable t) {
            Log.w(TAG, "home keep failed", t);
        }
    }

    static boolean turnOff(Context c) {
        String target = original(c);
        String out = setHome(target);
        Log.i(TAG, "home off (" + target + "): " + out.trim());
        prefs(c).edit().putBoolean("wanted", false).commit();
        return !isOn(c);
    }

    /** Android 8.1 has "cmd package set-home-activity"; "pm set-home-activity" only arrived later. */
    private static String setHome(String component) {
        String out = com.woody.trucktools.remote.ShellAccess.run("cmd package set-home-activity " + component, 15000);
        if (!out.contains("Success")) {
            out += " | " + com.woody.trucktools.remote.ShellAccess.run("pm set-home-activity " + component, 15000);
        }
        return out;
    }

    /** Opens the original home screen once, without changing the setting. */
    static void openOriginal(Context c) {
        ComponentName cn = ComponentName.unflattenFromString(original(c));
        if (cn == null) return;
        try {
            c.startActivity(new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
                    .setComponent(cn).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        } catch (Exception e) {
            Log.w(TAG, "could not open the original home", e);
        }
    }
}
