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
 * The unit's Back button is an injected key, which Android never shows to key filters, and the
 * seller's core service is not where it comes from, so the key itself cannot be caught. Two ways
 * to stop its effect, chosen by the global setting trucktools_back_guard:
 *
 *   1 (default)  Android is asked not to finish Car Link. Before the system finishes any
 *                activity it asks a registered "activity controller" whether the screen below
 *                may come forward; answering no keeps Car Link alive ("Not finishing activity
 *                because controller resumed" in the log). Car Link keeps the focus and its
 *                picture the whole time. Needs the system build.
 *   2            The first method (0.6.3 to 0.12.0): a 1 pixel window of ours holds the key
 *                focus. On the truck (17 Dec 2026) Back did go Home with CarPlay alive, but the
 *                picture stayed black on every return: Car Link starts its picture 200 ms after
 *                its surface appears and cancels that start when it loses the focus, and the
 *                window took the focus 20 ms after resume. So this mode now waits (6 s, global
 *                trucktools_back_guard_delay_ms) before taking the focus; Back in those first
 *                seconds is unguarded. Kept as a fallback only.
 *   0            Off: Back behaves as the seller made it.
 *
 * Neither method can stop "clear all" on the recent apps screen: that removes Car Link's task
 * without asking anyone.
 *
 * Switch: Settings, CarPlay helpers, or the global setting trucktools_back_guard (can be sent
 * as a remote shell command).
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
        return mode(c) != 0;
    }

    /** 0 off, 1 ask Android not to finish Car Link, 2 the focus window. */
    static int mode(Context c) {
        return Settings.Global.getInt(c.getContentResolver(), SWITCH, 2);
    }

    static void set(Context c, boolean on) {
        try {
            Settings.Global.putInt(c.getContentResolver(), SWITCH, on ? 2 : 0);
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
            // The guard was switched off on the truck on 17 Dec 2026 because the old method
            // blacked out CarPlay's picture. 0.13.0 has a method that takes no focus, so it is
            // switched on once here; the What is new page says so, and the switch in Settings,
            // CarPlay helpers turns it off again for good.
            try {
                android.content.SharedPreferences p = app.getSharedPreferences("backguard", Context.MODE_PRIVATE);
                if (!p.getBoolean("on013", false)) {
                    p.edit().putBoolean("on013", true).commit();
                    if (mode(app) == 0) {
                        set(app, true);
                        Log.i(TAG, "guard switched on once for the new method (0.13.0)");
                    }
                }
            } catch (Throwable t) {
                Log.w(TAG, "one-time switch-on skipped: " + t);
            }
            // 18 Dec 2026, on the truck: method 1 (asking Android not to finish Car Link) kept the
            // link but left the picture black until Car Link was closed and the iPhone replugged,
            // because Car Link's own Back handling had already run. Method 2 (this window, taking
            // the focus only after 6 s) passed twice. So a unit still on 1 is moved to 2 once.
            try {
                android.content.SharedPreferences p = app.getSharedPreferences("backguard", Context.MODE_PRIVATE);
                if (!p.getBoolean("to2", false)) {
                    p.edit().putBoolean("to2", true).commit();
                    if (mode(app) == 1) {
                        Settings.Global.putInt(app.getContentResolver(), SWITCH, 2);
                        Log.i(TAG, "guard moved from method 1 to method 2 (0.15.0)");
                    }
                }
            } catch (Throwable t) {
                Log.w(TAG, "move to method 2 skipped: " + t);
            }
            main.post(tick);
        });
    }

    private static final Runnable tick = new Runnable() {
        @Override public void run() {
            try {
                boolean need = needed();
                int mode = mode(app);
                if (mode == 1 && !BackVeto.usable()) mode = 2;   // plan B, or the unit refused
                BackVeto.arm(app, need && mode == 1);
                boolean stayOn = stayWanted(app) && BackVeto.usable();
                BackVeto.keep(app, mode == 1 || stayOn, mode == 1);
                // Stay-put: CarPlay connected for a while and Car Link not in front.
                Boolean up = UnitState.carPlayUp();
                long t = android.os.SystemClock.elapsedRealtime();
                if (up == null || !up) upSince = 0;
                else if (upSince == 0) upSince = t;
                BackVeto.stay(stayOn && upSince != 0 && t - upSince > 10_000 && !carLinkInFront());
                boolean window = need && mode == 2;
                long now = android.os.SystemClock.elapsedRealtime();
                if (!window) neededSince = 0;
                else if (neededSince == 0) neededSince = now;
                // Mode 2 only: wait until Car Link has been in front for a while, so its
                // picture has started before the focus moves (see the class comment).
                if (window && guard == null && now - neededSince >= delayMs()) show();
                else if (!window && guard != null) hide("not needed now");
            } catch (Throwable t) {
                Log.w(TAG, "guard check failed", t);
            }
            main.postDelayed(this, TICK_MS);
        }
    };

    /** Global setting: 1 (default) keeps Car Link from jumping to the front by itself. */
    static final String STAY = "trucktools_carplay_stay";
    private static long upSince;

    static boolean stayWanted(Context c) {
        return Settings.Global.getInt(c.getContentResolver(), STAY, 1) == 1;
    }

    private static boolean carLinkInFront() {
        ActivityManager am = (ActivityManager) app.getSystemService(Context.ACTIVITY_SERVICE);
        List<ActivityManager.RunningTaskInfo> t = am.getRunningTasks(1);
        return !t.isEmpty() && t.get(0).topActivity != null
                && CarPlayRecovery.CARLINK.equals(t.get(0).topActivity.getPackageName());
    }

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
