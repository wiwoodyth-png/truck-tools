package com.woody.trucktools;

import android.content.Context;
import android.content.Intent;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import android.provider.Settings;
import android.util.Log;
import android.widget.Toast;

/**
 * Fixes CarPlay without Woody touching anything. Every few seconds it looks at two facts the
 * truck has already proven reliable: is an iPhone on the USB port, and does the core service say
 * the CarPlay link is up (main update 182, state 5). An iPhone that has been plugged in for
 * 45 seconds with no CarPlay and no progress gets the same recovery steps as the Restart CarPlay
 * button (CarPlayRecovery).
 *
 * Limits, so it can never make things worse than doing nothing:
 *   - it waits while the link is still moving (a change in the last 20 seconds) or a call is on;
 *   - a USB stick on the port is left to CarPlayRecovery, which only explains it;
 *   - at most 2 tries per plug-in, at least 3 minutes apart; the count starts again when CarPlay
 *     comes up or the iPhone is unplugged;
 *   - it never restarts the unit. After a failed try it offers Restart now / Skip once.
 *
 * Off: the button on the Bubbie Truck screen, or global setting trucktools_carplay_auto = 0.
 */
final class CarPlayWatchdog {
    private static final String TAG = "TruckTools.Watchdog";
    static final String SWITCH = "trucktools_carplay_auto";
    private static final long TICK_MS = 5000, WAIT_MS = 45_000, QUIET_MS = 20_000, GAP_MS = 180_000;
    private static final int MAX_TRIES = 2;

    private static Handler bg;
    private static final Handler main = new Handler(Looper.getMainLooper());
    private static Context app;
    private static long downSince;      // when we first saw "iPhone on USB, no CarPlay"
    private static long lastTry;
    private static int tries;
    private static volatile boolean running;

    private CarPlayWatchdog() {}

    static boolean wanted(Context c) {
        return Settings.Global.getInt(c.getContentResolver(), SWITCH, 1) != 0;
    }

    static void set(Context c, boolean on) {
        try { Settings.Global.putInt(c.getContentResolver(), SWITCH, on ? 1 : 0); } catch (Throwable t) { Log.w(TAG, "switch not saved: " + t); }
    }

    static synchronized void start(Context c) {
        if (bg != null) return;
        app = c.getApplicationContext();
        HandlerThread t = new HandlerThread("carplay-watchdog");
        t.start();
        bg = new Handler(t.getLooper());
        bg.postDelayed(tick, 30_000);   // let the unit finish starting first
    }

    private static final Runnable tick = new Runnable() {
        @Override public void run() {
            try { step(); } catch (Throwable t) { Log.w(TAG, "watchdog step failed", t); }
            bg.postDelayed(this, TICK_MS);
        }
    };

    /** The decision, kept free of Android calls so it can be reasoned about and tested. */
    static boolean shouldTry(boolean iphone, int link, long downForMs, long sinceLinkChangeMs,
                             long sinceLastTryMs, int triesSoFar, boolean inCall) {
        return iphone && link >= 0 && link != UnitState.LINK_UP && !inCall
                && downForMs >= WAIT_MS && sinceLinkChangeMs >= QUIET_MS
                && triesSoFar < MAX_TRIES && sinceLastTryMs >= GAP_MS;
    }

    private static void step() {
        if (running || CarPlayRecovery.isRunning() || !wanted(app)) { downSince = 0; return; }
        long now = System.currentTimeMillis();
        int link = UnitState.linkState;
        boolean iphone = CarPlayRecovery.usbDevices().contains(" iphone");
        if (!iphone || link == UnitState.LINK_UP) {
            if (link == UnitState.LINK_UP || !iphone) tries = 0;
            downSince = 0;
            return;
        }
        if (link < 0) return;           // the core service has not said anything yet: do not guess
        if (downSince == 0) downSince = now;
        if (!shouldTry(true, link, now - downSince, now - UnitState.linkChangedAt, now - lastTry, tries, UnitState.inCall())) return;
        tries++;
        lastTry = now;
        running = true;
        Log.i(TAG, "iPhone on USB, CarPlay down for " + (now - downSince) / 1000 + " s (link " + link + "): automatic try " + tries);
        toast("CarPlay did not start. Bubbie Truck is fixing it. Nothing to tap.");
        CarPlayRecovery.run(app, new CarPlayRecovery.Callback() {
            @Override public void status(String text) { toast(text); }
            @Override public void done(boolean up) {
                running = false;
                downSince = 0;
                Log.i(TAG, "automatic try finished, CarPlay " + (up ? "is back" : "still down"));
                if (up) { toast("Done: CarPlay is back."); return; }
                if (CarPlayRecovery.lastBlockedByStick) return;
                if (tries >= MAX_TRIES) {
                    // Woody's rule: never restart by itself. Offer it once, he decides.
                    main.post(() -> {
                        try {
                            app.startActivity(new Intent(app, ControlCenterActivity.class)
                                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                    .putExtra("offerReboot", true));
                        } catch (Throwable ignored) {
                        }
                    });
                } else {
                    toast("CarPlay is still down. One more automatic try in a few minutes.");
                }
            }
        });
    }

    private static void toast(final String s) {
        main.post(() -> {
            try { Toast.makeText(app, s, Toast.LENGTH_LONG).show(); } catch (Throwable ignored) { }
        });
    }
}
