package com.woody.trucktools;

import android.app.ActivityManager;
import android.content.Context;
import android.content.Intent;
import android.graphics.PixelFormat;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.util.Log;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.List;

/**
 * Our own "connecting to CarPlay" screen, shown over Car Link's waiting screen.
 *
 * While Car Link is in front and CarPlay is not connected yet, this covers it with a plain status
 * (no phone on the cable, a USB stick in the way, connecting) and two buttons, Retry and Skip.
 * The moment the core service says connected (link state 5) it is gone, so it is never in the way
 * of CarPlay itself.
 *
 * It is a window drawn over Car Link, not a screen of its own, on purpose: Car Link stops linking
 * when its own screen is paused while not connected (read from the seller's code), and a window
 * on top leaves Car Link running exactly as if we were not there. It never takes key focus, so
 * Back still closes Car Link as before.
 *
 * Off switch: global setting trucktools_connect_screen = 0. "Show Car Link's screen" hides it
 * until Car Link is opened again (for the seller's own options, such as wireless).
 */
final class CarPlayConnect {
    private static final String TAG = "TruckTools.Connect";
    static final String SWITCH = "trucktools_connect_screen";
    private static final long TICK_MS = 500;

    private static final Handler main = new Handler(Looper.getMainLooper());
    private static Context app;
    private static boolean started, hiddenThisVisit, retrying;
    private static LinearLayout panel;
    private static TextView headline, detail;
    private static long shownAt;
    private static String retryLine;

    private CarPlayConnect() {
    }

    static boolean wanted(Context c) {
        return Settings.Global.getInt(c.getContentResolver(), SWITCH, 1) != 0;
    }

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
                step();
            } catch (Throwable t) {
                Log.w(TAG, "connect screen check failed", t);
            }
            main.postDelayed(this, TICK_MS);
        }
    };

    private static void step() {
        Boolean up = UnitState.carPlayUp();
        boolean carLinkOnTop = carLinkOnTop();
        if (!carLinkOnTop) hiddenThisVisit = false;
        // Shown only on the core service's own word that CarPlay is NOT connected.
        boolean need = up != null && !up && carLinkOnTop && !hiddenThisVisit && wanted(app);
        if (!need) {
            if (panel != null) hide(up != null && up ? "connected" : "not needed now");
            return;
        }
        if (panel == null) show();
        if (panel != null) describe();
    }

    private static boolean carLinkOnTop() {
        ActivityManager am = (ActivityManager) app.getSystemService(Context.ACTIVITY_SERVICE);
        List<ActivityManager.RunningTaskInfo> t = am.getRunningTasks(1);
        return !t.isEmpty() && t.get(0).topActivity != null
                && CarPlayRecovery.CARLINK.equals(t.get(0).topActivity.getPackageName());
    }

    /** The two lines of status, from the USB bus and the link state. */
    static String[] status(int linkState, String usb, long waitedMs) {
        boolean phone = usb.contains(" iphone"), stick = usb.contains(" storage");
        if (linkState == 4 || linkState == 6 || linkState == 7) {
            return new String[] {"Connecting to CarPlay…", "The iPhone answered. This takes a few seconds."};
        }
        if (stick && !phone) {
            return new String[] {"A USB stick is plugged in",
                    "The stick is using the port CarPlay needs. Unplug the stick, then plug the iPhone in."};
        }
        if (!phone) {
            return new String[] {"No iPhone on the USB cable",
                    "Plug the iPhone in. If it is plugged in, unplug it and plug it in again."};
        }
        if (waitedMs > 20_000) {
            return new String[] {"CarPlay has not started",
                    "The iPhone is on the cable but CarPlay did not start. Tap Retry, or unlock the iPhone."};
        }
        return new String[] {"iPhone found", "Waiting for CarPlay to start…"};
    }

    private static void describe() {
        if (retrying) {
            headline.setText("Trying to bring CarPlay back");
            detail.setText(retryLine == null ? "" : retryLine);
            return;
        }
        String[] s = status(UnitState.linkState, CarPlayRecovery.usbDevices(),
                System.currentTimeMillis() - shownAt);
        headline.setText(s[0]);
        detail.setText(s[1]);
    }

    private static void show() {
        LinearLayout root = new LinearLayout(app);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setGravity(Gravity.CENTER);
        root.setBackgroundColor(Ui.BG);
        int pad = Ui.dp(app, 32);
        root.setPadding(pad, pad, pad, pad);

        TextView brand = Ui.text(app, "CarPlay", 20, Ui.MUTED, true);
        brand.setGravity(Gravity.CENTER);
        root.addView(brand);
        headline = Ui.text(app, "", 34, Ui.TEXT, true);
        headline.setGravity(Gravity.CENTER);
        headline.setPadding(0, Ui.dp(app, 10), 0, Ui.dp(app, 10));
        root.addView(headline);
        detail = Ui.text(app, "", 20, Ui.MUTED, false);
        detail.setGravity(Gravity.CENTER);
        root.addView(detail);

        LinearLayout row = Ui.row(app);
        row.setGravity(Gravity.CENTER);
        row.setPadding(0, Ui.dp(app, 28), 0, 0);
        row.addView(big("Retry", Ui.ACCENT, 0xFF000000, v -> retry()));
        row.addView(big("Skip", Ui.CARD, Ui.TEXT, v -> skip()));
        root.addView(row);

        TextView seller = Ui.text(app, "Show Car Link's screen", 16, Ui.MUTED, false);
        seller.setGravity(Gravity.CENTER);
        seller.setPadding(pad, Ui.dp(app, 22), pad, Ui.dp(app, 8));
        seller.setOnClickListener(v -> {
            hiddenThisVisit = true;
            hide("Car Link's own screen asked for");
        });
        root.addView(seller);

        WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.OPAQUE);
        lp.setTitle("BubbieCarPlayConnect");
        try {
            ((WindowManager) app.getSystemService(Context.WINDOW_SERVICE)).addView(root, lp);
            panel = root;
            shownAt = System.currentTimeMillis();
            Log.i(TAG, "connecting screen on (link state " + UnitState.linkState + ")");
        } catch (Throwable t) {
            // Plan B without "draw over other apps": Car Link's own screen stays.
            Log.w(TAG, "connecting screen refused: " + t);
            hiddenThisVisit = true;
        }
    }

    private static TextView big(String label, int bgColor, int textColor, View.OnClickListener l) {
        TextView t = Ui.text(app, label, 24, textColor, true);
        t.setGravity(Gravity.CENTER);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(bgColor);
        bg.setCornerRadius(Ui.dp(app, 14));
        t.setBackground(bg);
        t.setMinWidth(Ui.dp(app, 220));
        t.setMinHeight(Ui.dp(app, 76));
        t.setOnClickListener(l);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.leftMargin = lp.rightMargin = Ui.dp(app, 12);
        t.setLayoutParams(lp);
        return t;
    }

    /** Retry runs the same ladder as "Restart CarPlay". It never restarts the unit. */
    private static void retry() {
        if (retrying) return;
        retrying = true;
        retryLine = "Starting…";
        CarPlayRecovery.run(app, new CarPlayRecovery.Callback() {
            @Override public void status(String text) {
                main.post(() -> retryLine = text);
            }
            @Override public void done(boolean up) {
                main.post(() -> {
                    retrying = false;
                    shownAt = System.currentTimeMillis();
                });
            }
        });
    }

    /** Skip leaves CarPlay alone and goes Home. */
    private static void skip() {
        hiddenThisVisit = true;
        hide("skipped");
        try {
            app.startActivity(new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        } catch (Throwable t) {
            Log.w(TAG, "could not go Home", t);
        }
    }

    private static void hide(String why) {
        View v = panel;
        panel = null;
        if (v == null) return;
        try {
            ((WindowManager) app.getSystemService(Context.WINDOW_SERVICE)).removeView(v);
        } catch (Throwable ignored) {
        }
        Log.i(TAG, "connecting screen off (" + why + ")");
    }
}
