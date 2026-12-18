package com.woody.trucktools;

import android.app.ActivityManager;
import android.content.Context;
import android.content.Intent;
import android.graphics.PixelFormat;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.util.Log;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.WindowManager;

import java.util.List;

/**
 * Keeps the Back button from ending CarPlay.
 *
 * Read from the seller's Car Link app (16 Dec 2026) and seen on the truck: Back on the CarPlay
 * screen finishes Car Link's activity, and its onDestroy stops the CarPlay session. Home only
 * pauses it, and the session lives on. So while Car Link is in front AND CarPlay is connected,
 * this turns Back into Home. At any other time nothing is in the way, so Back still leaves Car
 * Link when no phone is connected.
 *
 * How: the unit's Back button is an injected key, which Android never shows to key filters
 * (an accessibility service was tried on the emulator and never saw it). Keys always go to the
 * window that has focus, so while the guard is needed a 1 pixel, see-through window of ours
 * holds the focus. Touches are not affected: they go to whatever is under the finger.
 *
 * Truck, 17 Dec 2026: Back did go Home and CarPlay stayed connected, but the picture went black
 * on every return to CarPlay, so the guard was switched off there. From 0.13.0 it waits (6 s,
 * global trucktools_back_guard_delay_ms) before taking the focus. Whether that cures the black
 * picture is not known until it is tried on the truck; Back in those first seconds is unguarded.
 *
 * Off switch: the button on the Bubbie Truck screen, or global setting
 * trucktools_back_guard = 0 (can be sent as a remote shell command).
 */
final class BackGuard {
    private static final String TAG = "TruckTools.Back";
    static final String SWITCH = "trucktools_back_guard";
    private static final long TICK_MS = 400;

    private static final Handler main = new Handler(Looper.getMainLooper());
    private static Context app;
    private static View guard;
    private static boolean started;
    private static long neededSince;
    /** Global setting, milliseconds Car Link must be in front before the guard takes the focus. */
    static final String DELAY = "trucktools_back_guard_delay_ms";

    private static long delayMs() {
        try {
            return Math.max(0, Settings.Global.getLong(app.getContentResolver(), DELAY, 6000));
        } catch (Throwable t) {
            return 6000;
        }
    }

    private BackGuard() {
    }

    static boolean wanted(Context c) {
        return Settings.Global.getInt(c.getContentResolver(), SWITCH, 1) != 0;
    }

    static void set(Context c, boolean on) {
        try {
            Settings.Global.putInt(c.getContentResolver(), SWITCH, on ? 1 : 0);
        } catch (Throwable t) {
            Log.w(TAG, "could not save the switch: " + t);
        }
    }

    /** Starts watching. Call once from the service; safe to call again. */
    static void start(Context c) {
        app = c.getApplicationContext();
        main.post(() -> {
            if (started) return;
            started = true;
            main.post(tick);
        });
    }

    private static final Runnable tick = new Runnable() {
        @Override public void run() {
            try {
                boolean need = needed();
                long now = android.os.SystemClock.elapsedRealtime();
                if (!need) neededSince = 0;
                else if (neededSince == 0) neededSince = now;
                // Seen on the truck (17 Dec 2026): when the guard took the focus 20 ms after Car
                // Link came to the front, Car Link's picture stayed black for seconds. At the
                // first plug-in, where the picture was already running, taking the focus did no
                // harm. So the guard now waits until Car Link has been in front for a while.
                if (need && guard == null && now - neededSince >= delayMs()) show();
                else if (!need && guard != null) hide("not needed now");
            } catch (Throwable t) {
                Log.w(TAG, "guard check failed", t);
            }
            main.postDelayed(this, TICK_MS);
        }
    };

    /** True when CarPlay is connected and Car Link is the activity in front. */
    private static boolean needed() {
        Boolean up = UnitState.carPlayUp();
        if (up == null || !up) return false;      // only on the core service's own word
        if (!wanted(app)) return false;
        ActivityManager am = (ActivityManager) app.getSystemService(Context.ACTIVITY_SERVICE);
        List<ActivityManager.RunningTaskInfo> t = am.getRunningTasks(1);
        return !t.isEmpty() && t.get(0).topActivity != null
                && CarPlayRecovery.CARLINK.equals(t.get(0).topActivity.getPackageName());
    }

    private static void show() {
        View v = new View(app);
        v.setFocusable(true);
        v.setFocusableInTouchMode(true);
        v.setOnKeyListener((view, code, e) -> {
            if (code != KeyEvent.KEYCODE_BACK) return false;
            if (e.getAction() == KeyEvent.ACTION_UP) {
                Log.i(TAG, "Back on CarPlay: going Home instead, so CarPlay stays connected");
                hide("Back pressed");
                try {
                    app.startActivity(new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                } catch (Throwable t) {
                    Log.w(TAG, "could not go Home", t);
                }
            }
            return true;
        });
        WindowManager.LayoutParams lp = new WindowManager.LayoutParams(1, 1,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                        | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                        | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT);
        lp.gravity = Gravity.TOP | Gravity.START;
        lp.setTitle("BubbieBackGuard");
        try {
            ((WindowManager) app.getSystemService(Context.WINDOW_SERVICE)).addView(v, lp);
            v.requestFocus();
            guard = v;
            Log.i(TAG, "guard on (CarPlay is in front)");
        } catch (Throwable t) {
            // Plan B without the "draw over other apps" permission ends here: Back stays stock.
            Log.w(TAG, "guard window refused: " + t);
            started = true;
        }
    }

    private static void hide(String why) {
        View v = guard;
        guard = null;
        if (v == null) return;
        try {
            ((WindowManager) app.getSystemService(Context.WINDOW_SERVICE)).removeView(v);
        } catch (Throwable ignored) {
        }
        Log.i(TAG, "guard off (" + why + ")");
    }
}
