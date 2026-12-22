package com.woody.trucktools;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.Settings;
import android.util.Log;

/**
 * Our own reader for the four steering wheel buttons (volume up, volume down, next, previous).
 *
 * Why (truck, 18 Dec 2026): the unit's chip matches the wheel buttons against its learned table
 * only while the headlights are off. With the lights on, three of the six inputs (1, 3, 5) fill
 * with noise and the chip stops recognising presses, although the three main inputs (0, 2, 4)
 * still show the same clean level for each button. A learn made with the lights on broke the
 * buttons in both states, and the table holds one entry per button.
 *
 * What this does while it is switched on: it keeps the chip in its "show me the inputs" mode
 * (steer cmd 2 [1], the mode the seller's learning screen uses; the chip then sends the six raw
 * values and stops acting on the buttons itself), decides from inputs 0, 2 and 4 which button is
 * held, and presses the key the seller's way (main cmd 133 with 24 volume up, 25 volume down,
 * 87 next, 88 previous; sent from here on the truck on 18 Dec 2026). The learned table is not
 * read or written. Switched off, it puts the chip back (cmd 2 [0]) and the learned table rules.
 *
 * On by default (Woody, 18 Dec 2026: the four buttons should work lights on or off with no
 * setup). If the chip sends no inputs although asked five times in a row, the reader lets go
 * (cmd 2 [0]) so the unit's own learned buttons work, and tries again a minute later.
 * Switch: global setting trucktools_wheel_reader (1 on, 0 off). Levels measured on the
 * truck; trucktools_wheel_levels may hold other ones as "up0,up2,up4;down...;next...;prev...".
 */
public final class WheelKeys {
    private static final String TAG = "TruckTools.Wheel";
    static final String SWITCH = "trucktools_wheel_reader";
    static final String LEVELS = "trucktools_wheel_levels";
    static final int UP = 0, DOWN = 1, NEXT = 2, PREV = 3, NONE = -1;
    static final String[] NAMES = {"Volume up", "Volume down", "Next", "Previous"};
    private static final int[] KEY = {24, 25, 87, 88};
    /** Inputs 0, 2, 4 for each button, lights off; lights on they move by 3 at most. */
    static final int[][] TRUCK = {{14, 33, 127}, {31, 73, 190}, {5, 7, 13}, {7, 15, 66}};
    private static final int TOLERANCE = 14;
    private static final int REST_MIN = 120;          // input 0 rests at 195; every button is under 35

    private static final Handler main = new Handler(Looper.getMainLooper());
    private static Context app;
    private static Toolkit tk;
    private static boolean started, detectOurs;
    private static final int[] v = {-1, -1, -1, -1, -1, -1};
    private static long lastFrame;
    private static int candidate = NONE, candidateCount, held = NONE;
    private static long heldSince, lastSent, restUntil;
    private static int asks;
    /** True while a learning screen of ours runs: keep reading, press nothing. */
    static volatile boolean paused;
    static volatile int presses;
    static volatile String lastPress = "none yet";

    private WheelKeys() {
    }

    static boolean on(Context c) {
        return Settings.Global.getInt(c.getContentResolver(), SWITCH, 1) == 1;
    }

    static void set(Context c, boolean on) {
        try {
            Settings.Global.putInt(c.getContentResolver(), SWITCH, on ? 1 : 0);
        } catch (Throwable t) {
            Log.w(TAG, "could not save the switch: " + t);
        }
    }

    /** Starts the watcher. Call once from the service; safe to call again. */
    static void start(Context c) {
        app = c.getApplicationContext();
        main.post(() -> {
            if (started) return;
            started = true;
            main.post(tick);
        });
    }

    /** Which button the three main inputs show, or NONE. Pure, so the test can call it. */
    static int classify(int v0, int v2, int v4, int[][] levels) {
        if (v0 < 0 || v2 < 0 || v4 < 0 || v0 >= REST_MIN) return NONE;
        int best = NONE, bestD = Integer.MAX_VALUE;
        for (int i = 0; i < levels.length; i++) {
            int d = Math.max(Math.abs(v0 - levels[i][0]),
                    Math.max(Math.abs(v2 - levels[i][1]), Math.abs(v4 - levels[i][2])));
            if (d < bestD) { bestD = d; best = i; }
        }
        return bestD <= TOLERANCE ? best : NONE;
    }

    static int[][] levels(Context c) {
        try {
            String s = Settings.Global.getString(c.getContentResolver(), LEVELS);
            if (s == null || s.trim().isEmpty()) return TRUCK;
            String[] rows = s.trim().split(";");
            if (rows.length != 4) return TRUCK;
            int[][] out = new int[4][3];
            for (int i = 0; i < 4; i++) {
                String[] p = rows[i].split(",");
                if (p.length != 3) return TRUCK;
                for (int k = 0; k < 3; k++) out[i][k] = Integer.parseInt(p[k].trim());
            }
            return out;
        } catch (Throwable t) {
            return TRUCK;
        }
    }

    private static boolean asleep() {
        return "1".equals(Equalizer.getProp("sys.fyt.sleeping"));
    }

    private static final Runnable tick = new Runnable() {
        @Override public void run() {
            try {
                boolean want = on(app) && !asleep();
                if (want && tk == null) {
                    Toolkit t = new Toolkit(app);
                    if (t.bind()) {
                        tk = t;
                        t.register(Toolkit.MODULE_STEER, Fyt.STEER_U_SCAN_ADC, (m, code, ints) -> {
                            if (ints == null || ints.length < 2 || ints[0] < 0 || ints[0] >= v.length) return;
                            final int ch = ints[0], val = ints[1];
                            main.post(() -> sample(ch, val));
                        });
                        Log.i(TAG, "wheel reader on");
                    }
                }
                if (tk != null && !deciding) {
                    deciding = true;
                    main.postDelayed(decide, 100);
                }
                long now = SystemClock.elapsedRealtime();
                if (want && tk != null && tk.isConnected() && now - lastFrame > 2000 && now >= restUntil) {
                    // Nothing coming: the chip is not in input mode (start, or a learning screen
                    // switched it off when it closed). Ask again; after five asks in a row with
                    // no answer, hand the buttons back to the chip's own table for a minute.
                    asks = frames == framesAtAsk ? asks + 1 : 1;   // count only asks that got nothing at all
                    framesAtAsk = frames;
                    if (asks > 5) {
                        asks = 0;
                        restUntil = now + 60_000;
                        tk.cmd(Toolkit.MODULE_STEER, Fyt.STEER_C_DETECT, 0);
                        detectOurs = false;
                        held = candidate = NONE;
                        Log.w(TAG, "no inputs from the chip: its own table rules for a minute");
                    } else {
                        tk.cmd(Toolkit.MODULE_STEER, Fyt.STEER_C_DETECT, 1);
                        detectOurs = true;
                    }
                } else if (now - lastFrame <= 2000) {
                    asks = 0;
                }
                if (!want && tk != null) {
                    if (detectOurs && !asleep()) tk.cmd(Toolkit.MODULE_STEER, Fyt.STEER_C_DETECT, 0);
                    detectOurs = false;
                    final Toolkit old = tk;
                    tk = null;
                    held = candidate = NONE;
                    main.postDelayed(old::unbind, 500);
                    Log.i(TAG, "wheel reader off, the chip's own table rules again");
                }
            } catch (Throwable t) {
                Log.w(TAG, "wheel reader check failed", t);
            }
            main.postDelayed(this, 3000);
        }
    };

    private static void sample(int ch, int val) {
        v[ch] = val;
        lastFrame = SystemClock.elapsedRealtime();
        frames++;
    }

    /**
     * Decides twenty times a second from the latest values. It does not wait for a particular input
     * to arrive, because the core service may pass on only values that changed, and a firmly
     * held button changes nothing.
     */
    private static final Runnable decide = new Runnable() {
        @Override public void run() {
            final boolean like0160 = FlashLog.compatNow;
            try {
                if (tk != null && !paused) {
                    long t = SystemClock.elapsedRealtime();
                    if (t - lastFrame > 2500) {
                        // No word from the chip: never go on pressing from old values.
                        if (held != NONE) Log.i(TAG, "inputs went quiet: button let go");
                        held = candidate = NONE;
                        candidateCount = 0;
                        v[0] = v[2] = v[4] = -1;
                    } else {
                        int now = classify(v[0], v[2], v[4], levels(app));
                        if (now == candidate) candidateCount++;
                        else { candidate = now; candidateCount = 1; }
                        // A new press needs the same answer twice (0.1 s). Letting go, or a jump
                        // to another button while one is held, needs it three times (0.15 s), so
                        // a noisy reading in the middle of a hold is not a second press.
                        int need = held == NONE ? 2 : 3;
                        if (like0160) {                         // exactly the 0.16.0 decision
                            if (candidateCount >= 2) {
                                if (now != held) {
                                    held = now;
                                    heldSince = t;
                                    if (now != NONE) press(now, t);
                                } else if ((now == UP || now == DOWN) && t - heldSince > 500
                                        && t - heldSince < 8000 && t - lastSent >= 180) {
                                    press(now, t);
                                }
                            }
                        } else if (now != held && candidateCount >= need) {
                            if (held != NONE) note("let go of " + NAMES[held] + " after " + (t - heldSince) + " ms");
                            held = now;
                            heldSince = t;
                            if (now != NONE) press(now, t);
                        } else if (now == held && (now == UP || now == DOWN) && t - heldSince > 600
                                && t - heldSince < 8000 && t - lastSent >= 200) {
                            press(now, t);                      // volume repeats while held
                        }
                    }
                }
            } catch (Throwable e) {
                Log.w(TAG, "wheel decision failed", e);
            }
            if (tk != null) main.postDelayed(this, like0160 ? 100 : TICK_MS);
            else deciding = false;
        }
    };
    private static boolean deciding;
    private static int frames, framesAtAsk;

    private static void press(int which, long t) {
        lastSent = t;
        presses++;
        lastPress = NAMES[which];
        try {
            tk.cmd(Toolkit.MODULE_MAIN, Fyt.MAIN_C_KEY, KEY[which]);
        } catch (Throwable e) {
            Log.w(TAG, "key not sent: " + e);
        }
        if (t - heldSince < 50) {
            Log.i(TAG, "wheel: " + NAMES[which] + "  inputs " + v[0] + "/" + v[2] + "/" + v[4]);
            note("press " + NAMES[which] + "  inputs " + v[0] + "/" + v[2] + "/" + v[4]);
        }
    }

    private static final int TICK_MS = 50;
    private static final java.util.ArrayDeque<String> events = new java.util.ArrayDeque<>();

    private static void note(String what) {
        String t = new java.text.SimpleDateFormat("HH:mm:ss.SSS", java.util.Locale.US).format(new java.util.Date());
        synchronized (events) {
            events.addLast(t + " " + what);
            while (events.size() > 60) events.removeFirst();
        }
    }

    /** The last presses and releases our reader saw, oldest first, for the report. */
    public static String events() {
        StringBuilder b = new StringBuilder();
        synchronized (events) {
            for (String e : events) b.append(e).append('\n');
        }
        return b.length() == 0 ? "(none since Bubbie Truck started)\n" : b.toString();
    }
}
