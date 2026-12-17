package com.woody.trucktools;

import android.content.Context;
import android.content.Intent;
import android.graphics.PixelFormat;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.util.Log;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;

/**
 * A thin, see-through strip along the very top edge of the screen. A swipe down that starts on
 * it opens the Bubbie Truck control center from any app, in place of the seller's pull-down.
 *
 * It is only a few pixels tall and sits above the status bar, so the bar's own buttons (Home,
 * Back, recents) lie below it and keep working. A swipe that starts lower still opens the
 * seller's panel, which stays available as the fallback.
 *
 * Off switch: the button on the Bubbie Truck screen, or global setting
 * trucktools_edge_strip = 0 (can be sent as a remote shell command).
 */
final class EdgeStrip {
    private static final String TAG = "TruckTools.Edge";
    static final String SWITCH = "trucktools_edge_strip";
    private static final Handler main = new Handler(Looper.getMainLooper());
    private static Context app;
    private static View strip;
    private static boolean started, refused;

    private EdgeStrip() {}

    static boolean wanted(Context c) {
        return Settings.Global.getInt(c.getContentResolver(), SWITCH, 1) != 0;
    }

    static void set(Context c, boolean on) {
        try { Settings.Global.putInt(c.getContentResolver(), SWITCH, on ? 1 : 0); } catch (Throwable t) { Log.w(TAG, "switch not saved: " + t); }
        start(c);
    }

    /** Shows or removes the strip to match the switch. Safe to call again. */
    static void start(Context c) {
        app = c.getApplicationContext();
        main.post(() -> {
            try {
                boolean want = wanted(app);
                if (want && strip == null) show();
                else if (!want && strip != null) hide();
                if (!started) {
                    started = true;
                    main.postDelayed(check, 5000);
                }
            } catch (Throwable t) {
                Log.w(TAG, "strip failed", t);
            }
        });
    }

    /** Follows the switch when it is changed by a remote command. */
    private static final Runnable check = new Runnable() {
        @Override public void run() {
            try {
                boolean want = wanted(app);
                if (want && strip == null) show();
                else if (!want && strip != null) hide();
            } catch (Throwable t) {
                Log.w(TAG, "strip check failed", t);
            }
            main.postDelayed(this, 5000);
        }
    };

    private static void show() {
        if (refused) return;
        final View v = new View(app);
        final float[] downY = new float[1];
        final boolean[] fired = new boolean[1];
        final int need = Ui.dp(app, 70);
        v.setOnTouchListener((view, e) -> {
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    downY[0] = e.getRawY();
                    fired[0] = false;
                    break;
                case MotionEvent.ACTION_MOVE:
                case MotionEvent.ACTION_UP:
                    if (!fired[0] && e.getRawY() - downY[0] > need) {
                        fired[0] = true;
                        open();
                    }
                    break;
                default:
            }
            return true;
        });
        int type = WindowManager.LayoutParams.TYPE_SYSTEM_ERROR;   // above the status bar; platform key only
        WindowManager wm = (WindowManager) app.getSystemService(Context.WINDOW_SERVICE);
        try {
            wm.addView(v, params(type));
            strip = v;
            Log.i(TAG, "top edge strip on");
        } catch (Throwable t) {
            // Plan B has no right to that layer: the control center still opens from the home screen.
            refused = true;
            Log.w(TAG, "strip window refused: " + t);
        }
    }

    private static WindowManager.LayoutParams params(int type) {
        WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT, Ui.dp(app, 9), type,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                        | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT);
        lp.gravity = Gravity.TOP | Gravity.START;
        lp.setTitle("BubbieEdgeStrip");
        return lp;
    }

    private static void hide() {
        View v = strip;
        strip = null;
        if (v == null) return;
        try { ((WindowManager) app.getSystemService(Context.WINDOW_SERVICE)).removeView(v); } catch (Throwable ignored) { }
        Log.i(TAG, "top edge strip off");
    }

    private static void open() {
        try {
            app.startActivity(new Intent(app, ControlCenterActivity.class)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_NO_ANIMATION));
            Log.i(TAG, "edge swipe: control center opened");
        } catch (Throwable t) {
            Log.w(TAG, "could not open the control center", t);
        }
    }
}
