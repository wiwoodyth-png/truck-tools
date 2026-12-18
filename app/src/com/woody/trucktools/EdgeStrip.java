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
 * Back, recents) lie below it and keep working. While the strip is up the seller's own pull-down
 * is held back (global trucktools_keep_seller_panel = 1 keeps it).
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
        final int need = Ui.dp(app, 32);   // was 70: on the truck only a fast swipe got that far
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
            sellerPanel(false);
        } catch (Throwable t) {
            // Plan B has no right to that layer: the control center still opens from the home screen.
            refused = true;
            Log.w(TAG, "strip window refused: " + t);
        }
    }

    private static WindowManager.LayoutParams params(int type) {
        WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT, Ui.dp(app, 12), type,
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
        sellerPanel(true);
    }

    /** Global setting: 1 keeps the seller's pull-down panel working next to ours. Default 0. */
    static final String KEEP_SELLER = "trucktools_keep_seller_panel";
    private static final android.os.IBinder token = new android.os.Binder();
    private static final int DISABLE_EXPAND = 0x00010000, DISABLE_NONE = 0;

    /**
     * On the truck (17 Dec 2026) a pull from the top edge woke the seller's panel as well as ours.
     * While our strip is up, the status bar is told not to expand (the standard Android switch,
     * which only the system user may use). It ends by itself if this app stops, and when the strip
     * is switched off. The bar's Home and Back buttons are not affected.
     */
    private static void sellerPanel(boolean allow) {
        try {
            if (!allow && Settings.Global.getInt(app.getContentResolver(), KEEP_SELLER, 0) != 0) allow = true;
            Object sb = app.getSystemService("statusbar");
            if (sb == null) return;
            sb.getClass().getMethod("disable", int.class).invoke(sb, allow ? DISABLE_NONE : DISABLE_EXPAND);
            Log.i(TAG, allow ? "seller pull-down allowed" : "seller pull-down held back while our strip is on");
        } catch (Throwable t) {
            Log.w(TAG, "could not change the seller pull-down: " + t);
        }
    }

    private static void open() {
        try {
            app.startActivity(new Intent(app, ControlCenterActivity.class)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_NO_ANIMATION));
            Log.i(TAG, "edge swipe: control center opened");
            snapshot();
        } catch (Throwable t) {
            Log.w(TAG, "could not open the control center", t);
        }
    }

    /**
     * On the truck (18 Dec 2026) the seller's gray panel still comes down with ours although
     * Android's own pull-down is blocked, so it is some other window. The first three swipes
     * after an update send a list of the windows on screen one second later, so it can be found
     * without anyone holding the panel open. Read-only.
     */
    private static void snapshot() {
        try {
            final android.content.SharedPreferences p = app.getSharedPreferences("edge", Context.MODE_PRIVATE);
            final int n = p.getInt("snaps016", 0);
            if (n >= 3) return;
            p.edit().putInt("snaps016", n + 1).apply();
            new Thread(() -> {
                try {
                    Thread.sleep(1000);
                    StringBuilder b = new StringBuilder("Windows one second after a top swipe (" + (n + 1) + " of 3)\n\n");
                    b.append(run("dumpsys window windows | grep -E 'Window #|mHasSurface|mAttrs=|mFrame=|isReadyForDisplay' | cut -c1-220"));
                    b.append("\n--- status bar\n").append(run("dumpsys statusbar | head -30"));
                    b.append("\n--- policy\n").append(run("dumpsys window policy | grep -iE 'statusbar|transient|mLastSystemUiFlags|immersive|mTopFullscreen' | head -20"));
                    new com.woody.trucktools.remote.Reporter(app).queue("topswipe-" + com.woody.trucktools.remote.Reporter.stamp() + ".txt", b.toString());
                } catch (Throwable t) {
                    Log.w(TAG, "top swipe snapshot failed: " + t);
                }
            }, "edge-snapshot").start();
        } catch (Throwable t) {
            Log.w(TAG, "top swipe snapshot skipped: " + t);
        }
    }

    private static String run(String cmd) {
        try {
            Process pr = new ProcessBuilder("sh", "-c", cmd).redirectErrorStream(true).start();
            java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
            java.io.InputStream in = pr.getInputStream();
            byte[] buf = new byte[8192];
            int k;
            while ((k = in.read(buf)) > 0 && out.size() < 60_000) out.write(buf, 0, k);
            pr.destroy();
            return out.toString("UTF-8");
        } catch (Throwable t) {
            return "failed: " + t + "\n";
        }
    }
}
