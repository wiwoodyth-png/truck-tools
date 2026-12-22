package com.woody.trucktools;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import com.woody.trucktools.remote.Reporter;
import com.woody.trucktools.remote.ShellAccess;

import java.text.SimpleDateFormat;
import java.util.ArrayDeque;
import java.util.Date;
import java.util.Locale;

/**
 * What the core service says about the unit right now: CarPlay link, phone call, ignition.
 *
 * These come straight from com.syu.ms, the same signals the stock apps use (read out of the
 * vendor code on 16 Dec 2026; not yet seen live on the truck):
 *
 *   main update 182  [linkMode, linkState]  mode 0 wired, 1 wireless;
 *                    state 3 idle or disconnected, 4 linking, 5 connected, 6 and 7 handshake
 *   bt update 9      [state]  0 no phone, 1 linking, 2 idle, 3 dialing, 4 ringing, 5 talking,
 *                    6 pairing, 7 multi-party
 *   main update 50   [0 or 1]  ignition (ACC) off or on
 *   main update 43   [0 or 1]  0 going to sleep, 1 awake again
 *
 * Every value is -1 until the core service has sent it once, so callers can tell "no" from
 * "not known" and fall back to their older checks.
 *
 * It also keeps a short history of CarPlay link changes and, when the link has been stuck part
 * way for 30 seconds, queues a report with that history and the CarPlay log lines. It only
 * records: nothing here tries to fix CarPlay. Nothing here may crash the service it lives in.
 */
public final class UnitState {
    private UnitState() {}

    static final String TAG = "TruckTools";
    public static final int LINK_IDLE = 3, LINK_UP = 5;
    public static final int BT_RINGING = 4;

    public static volatile int linkMode = -1, linkState = -1, btPhone = -1, acc = -1;
    static volatile long linkChangedAt;

    private static final int KEEP = 40;
    private static final long STUCK_MS = 30_000;
    private static final int REPORTS_PER_DAY = 3;
    private static final ArrayDeque<String> history = new ArrayDeque<>();
    private static final Handler main = new Handler(Looper.getMainLooper());
    private static Runnable stuckCheck;
    private static volatile boolean fromFlag;

    /**
     * A state that was read from the unit's flag (see onLink) gets no update when the phone is
     * unplugged, so it stayed "connected" for minutes (truck, 22 Dec 2026). Called every few
     * seconds: when the flag has dropped, the link is idle.
     */
    static void recheck() {
        if (!fromFlag || linkState != LINK_UP || carlinkFlagUp()) return;
        linkState = LINK_IDLE;
        linkChangedAt = System.currentTimeMillis();
        String t = new SimpleDateFormat("HH:mm:ss", Locale.US).format(new Date());
        synchronized (history) {
            history.addLast(t + " the unit's flag dropped (read as " + LINK_IDLE + ")");
            while (history.size() > KEEP) history.removeFirst();
        }
        Log.i(TAG, "carplay link: flag dropped, read as idle");
    }

    /** True, false, or null when the core service has not said yet. */
    public static Boolean carPlayUp() {
        int s = linkState;
        return s < 0 ? null : s == LINK_UP;
    }

    public static boolean ringing() { return btPhone == BT_RINGING; }

    public static boolean inCall() {
        int b = btPhone;
        return b == 3 || b == 5 || b == 7;
    }

    /** One line for reports. */
    public static String line() {
        return "carplay link mode=" + linkMode + " state=" + linkState + ", bt phone=" + btPhone + ", acc=" + acc
                + " (-1 = not heard from the core service yet)";
    }

    public static String linkHistory() {
        synchronized (history) {
            if (history.isEmpty()) return "(no CarPlay link changes heard since the app started)\n";
            StringBuilder b = new StringBuilder();
            for (String s : history) b.append(s).append('\n');
            return b.toString();
        }
    }

    /** The seller's own flag: sys.carlink.type is 1 while a CarPlay session is connected. */
    private static boolean carlinkFlagUp() {
        try {
            Object v = Class.forName("android.os.SystemProperties")
                    .getMethod("get", String.class, String.class).invoke(null, "sys.carlink.type", "0");
            return "1".equals(v);
        } catch (Throwable t) {
            return false;
        }
    }

    /** Called on the main thread for every main update 182. */
    static void onLink(final Context ctx, int[] ints) {
        if (ints == null || ints.length < 2) return;
        if (ints[0] == linkMode && ints[1] == linkState) return;
        linkMode = ints[0];
        // State 0 is what the core service answers when we register while a session already runs
        // (seen on the truck 21 Dec 2026, right after an update: CarPlay was up, the watchdog read 0
        // as "down" and reconnected it). It says nothing, so ask the unit's own flag instead.
        boolean like0160 = FlashLog.compat(ctx);
        fromFlag = ints[1] == 0 && !like0160;
        linkState = ints[1] != 0 || like0160 ? ints[1] : (carlinkFlagUp() ? LINK_UP : -1);
        linkChangedAt = System.currentTimeMillis();
        String t = new SimpleDateFormat("HH:mm:ss", Locale.US).format(new Date());
        synchronized (history) {
            history.addLast(t + " mode=" + linkMode + " state=" + ints[1] + (ints[1] == 0 ? " (read as " + linkState + ")" : ""));
            while (history.size() > KEEP) history.removeFirst();
        }
        Log.i(TAG, "carplay link mode=" + linkMode + " state=" + linkState);
        if (stuckCheck != null) main.removeCallbacks(stuckCheck);
        stuckCheck = null;
        if (linkState == LINK_UP || linkState == LINK_IDLE || linkState < 0) return;
        // Part way (linking or handshake). If it is still part way in 30 seconds, record it.
        final Context app = ctx.getApplicationContext();
        final int at = linkState;
        stuckCheck = new Runnable() {
            @Override public void run() {
                if (linkState == LINK_UP || linkState == LINK_IDLE) return;
                new Thread(new Runnable() {
                    @Override public void run() { recordStuck(app, at); }
                }, "carplay-stuck").start();
            }
        };
        main.postDelayed(stuckCheck, STUCK_MS);
    }

    private static void recordStuck(Context ctx, int at) {
        try {
            SharedPreferences p = ctx.getSharedPreferences("carplay", Context.MODE_PRIVATE);
            String day = new SimpleDateFormat("yyyyMMdd", Locale.US).format(new Date());
            int n = day.equals(p.getString("day", "")) ? p.getInt("n", 0) : 0;
            if (n >= REPORTS_PER_DAY) return;
            p.edit().putString("day", day).putInt("n", n + 1).apply();
            String body = "CarPlay link stuck part way for 30 seconds (entered state " + at + ").\n"
                    + line() + "\n\n== link changes, oldest first\n" + linkHistory()
                    + "\n== CarPlay log lines\n"
                    + ShellAccess.run("logcat -d -v time -t 500 -s CarplayService:I HDL:V Usb:E", 10_000);
            new Reporter(ctx).queue("carplay-stuck-" + Reporter.stamp() + ".txt", body);
            Log.i(TAG, "carplay stuck: report queued");
        } catch (Throwable t) {
            Log.w(TAG, "carplay stuck report failed", t);
        }
    }
}
