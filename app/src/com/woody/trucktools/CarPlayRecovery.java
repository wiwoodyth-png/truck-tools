package com.woody.trucktools;

import android.content.Context;
import android.content.Intent;
import android.util.Log;

import com.woody.trucktools.remote.Reporter;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Brings a stuck CarPlay back without unplugging the phone. It climbs a ladder of fixes, checks
 * after each one whether CarPlay is up, and stops at the first that works. It never reboots: when
 * every step fails it returns false and the caller offers "Reboot now / Skip" (Woody's rule).
 *
 * CarPlay on the unit is two parts: the vendor app com.syu.carlink (the screen) and a root daemon
 * CarplayService (init service "CarplayServer") built on Apple's CarPlay code.
 *
 * Nothing here is proven on the truck yet (16 Dec 2026). Every run queues a report with what each
 * step did, so the reports tell us which step really works. Every step is safe where the app,
 * property or service does not exist (the emulator): it fails quietly and the ladder goes on.
 */
public final class CarPlayRecovery {
    private static final String TAG = "TruckTools.CarPlay";
    static final String CARLINK = "com.syu.carlink";
    private static final String DAEMON = "CarplayServer";
    private static final AtomicBoolean RUNNING = new AtomicBoolean();

    public interface Callback {
        /** A short line for the driver, for example "Restarting Car Link". Called off the UI thread. */
        void status(String text);

        /** Called once at the end, off the UI thread. up = CarPlay is connected again. */
        void done(boolean up);
    }

    private CarPlayRecovery() {
    }

    static boolean isRunning() { return RUNNING.get(); }

    /** Starts the ladder on its own thread. A second call while one runs only reports "already". */
    public static void run(Context context, Callback cb) {
        final Context ctx = context.getApplicationContext();
        if (!RUNNING.compareAndSet(false, true)) {
            say(cb, "CarPlay fix is already running");
            return;
        }
        new Thread(() -> {
            boolean up = false;
            try {
                up = ladder(ctx, cb);
            } catch (Throwable t) {
                Log.w(TAG, "recovery failed", t);
            } finally {
                RUNNING.set(false);
            }
            try {
                if (cb != null) cb.done(up);
            } catch (Throwable ignored) {
            }
        }, "carplay-recovery").start();
    }

    /**
     * True when a CarPlay session is up right now. Listens to the daemon's log for a few seconds:
     * it prints a heartbeat line every 2 seconds while a phone is connected and nothing while it
     * waits. Takes up to about 5 seconds. Never call on the UI thread.
     */
    public static boolean isCarPlayUp() {
        // The core service reports the link state itself (main update 182; 5 = connected).
        Boolean known = UnitState.carPlayUp();
        if (known != null) return known;
        // Not heard yet: Car Link sets this property to 1 while CarPlay is connected.
        // (The daemon's "lscarplay_wait_disconnect" log line is NOT a sign of a session: it only
        // says a phone is on the USB port, which is also true while CarPlay is stuck.)
        return "1".equals(prop("sys.carlink.type"));
    }

    // ---- the ladder ------------------------------------------------------------------------

    private static boolean ladder(Context ctx, Callback cb) {
        StringBuilder log = new StringBuilder();
        long t0 = System.currentTimeMillis();
        line(log, "CarPlay recovery, Bubbie Truck " + BuildInfo.version(ctx));
        line(log, "before: " + state());
        line(log, "== log before (CarPlay lines, newest last)");
        log.append(carPlayLog()).append('\n');
        line(log, "== usb devices");
        final String usbNow = usbDevices();
        log.append(usbNow);

        line(log, "unit: " + UnitState.line());
        line(log, "== link changes so far");
        log.append(UnitState.linkHistory());
        // Seen on the truck (16 Dec 2026): a USB stick on the one USB port takes the iPhone's
        // place, Car Link treats the stick as the phone, and no step can help. Say so instead.
        lastBlockedByStick = false;
        if (!isCarPlayUp() && usbNow.contains(" storage") && !usbNow.contains(" iphone")) {
            lastBlockedByStick = true;
            say(cb, "A USB stick is plugged in and no iPhone is. Unplug the stick, then plug the iPhone in.");
            line(log, "result: BLOCKED, a USB stick is on the port and no iPhone is; no steps run");
            queue(ctx, log);
            return false;
        }
        String worked = null;
        // Step 1 is Car Link's own clean disconnect (the stock Settings app uses the same call),
        // then opening Car Link so it links again. It runs even if the link claims to be up:
        // Woody tapped Restart, and a frozen picture can sit behind a "connected" state.
        say(cb, "Step 1 of 4: reconnecting CarPlay");
        final boolean wasUp = isCarPlayUp();
        final long mark = UnitState.linkChangedAt;
        try {
            ctx.startService(new Intent("com.syu.carlink.disconnect").setPackage(CARLINK));
            line(log, "clean disconnect: sent");
        } catch (Throwable t) {
            line(log, "clean disconnect: " + t);
        }
        pause(1500);
        try {
            BackVeto.allow();   // a launch asked for by us or the driver
            Intent i = ctx.getPackageManager().getLaunchIntentForPackage(CARLINK);
            if (i != null) ctx.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        } catch (Throwable t) {
            line(log, "launch: " + t);
        }
        // "Up" only counts if the link really went down and came back, or was down before.
        if (back(15, wasUp, mark)) worked = "1 clean reconnect";
        line(log, "after step 1: " + state() + " up=" + (worked != null));
        if (worked == null) {
            say(cb, "Step 2 of 4: restarting Car Link");
            restartApp(ctx, log);
            if (back(20, wasUp, mark)) worked = "2 restart Car Link";
            line(log, "after step 2: " + state() + " up=" + (worked != null));
        }
        if (worked == null) {
            say(cb, "Step 3 of 4: restarting the CarPlay service");
            line(log, "ctl.restart: " + sh(5, "setprop", "ctl.restart", DAEMON));
            pause(3000);
            restartApp(ctx, log);
            if (back(20, wasUp, mark)) worked = "3 restart daemon";
            line(log, "after step 3: " + state() + " up=" + (worked != null));
        }
        if (worked == null) {
            String usb = prop("sys.usb.config");
            if (usb.contains("carplay")) {
                say(cb, "Step 4 of 4: resetting USB");
                line(log, "usb none: " + sh(5, "setprop", "sys.usb.config", "none"));
                pause(2000);
                line(log, "usb back: " + sh(5, "setprop", "sys.usb.config", usb));
                pause(3000);
                // Whatever happened above, never leave the port switched off.
                if (!prop("sys.usb.config").equals(usb)) sh(5, "setprop", "sys.usb.config", usb);
                restartApp(ctx, log);
                if (back(25, wasUp, mark)) worked = "4 usb reset";
            } else {
                line(log, "step 4 skipped: sys.usb.config is '" + usb + "', not carplay");
            }
            line(log, "after step 4: " + state() + " up=" + (worked != null));
        }

        boolean up = worked != null;
        say(cb, up ? "CarPlay is back" : "CarPlay did not come back");
        line(log, "result: " + (up ? "UP by " + worked : "FAILED, all steps tried")
                + " in " + (System.currentTimeMillis() - t0) / 1000 + " s");
        line(log, "== log after");
        log.append(carPlayLog()).append('\n');
        line(log, "== usb devices after");
        log.append(usbDevices());
        queue(ctx, log);
        return up;
    }

    /** True when the last run stopped because a USB stick, not an iPhone, is on the port. */
    public static volatile boolean lastBlockedByStick;

    private static void queue(Context ctx, StringBuilder log) {
        try {
            String stamp = new SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(new Date());
            new Reporter(ctx).queue("carplay-recovery-" + stamp + ".txt", log.toString());
        } catch (Throwable t) {
            Log.w(TAG, "report failed", t);
        }
    }

    /**
     * The newest CarPlay lines of the log. "logcat -t N -s tags" cuts to the last N lines of
     * everything before it filters, which came back empty on the truck, so filter here instead.
     */
    private static String carPlayLog() {
        // Our own lines are left out: they would repeat this report inside itself.
        return sh(12, "sh", "-c", "logcat -d -v time -t 8000 | grep -v TruckTools | grep -E "
                + "'[Cc]ar[Pp]lay|[Cc]ar[Ll]ink|/HDL|/Usb |musb|iAP|iap2' | tail -n 250");
    }

    /**
     * One line per device on the USB bus: "1-1 346d:5678 Disk storage". Marks " iphone" for
     * Apple's vendor id and " storage" for a mass-storage interface. Empty when nothing is there.
     */
    static String usbDevices() {
        StringBuilder b = new StringBuilder();
        try {
            java.io.File[] devs = new java.io.File("/sys/bus/usb/devices").listFiles();
            if (devs == null) return "";
            java.util.Arrays.sort(devs);
            for (java.io.File d : devs) {
                String vid = read(new java.io.File(d, "idVendor"));
                if (vid.isEmpty() || d.getName().startsWith("usb")) continue;   // skip root hubs
                boolean storage = "08".equals(read(new java.io.File(d, "bDeviceClass")));
                java.io.File[] subs = d.listFiles();
                if (subs != null) {
                    for (java.io.File f : subs) {
                        if ("08".equals(read(new java.io.File(f, "bInterfaceClass")))) storage = true;
                    }
                }
                b.append(d.getName()).append(' ').append(vid).append(':')
                        .append(read(new java.io.File(d, "idProduct"))).append(' ')
                        .append(read(new java.io.File(d, "product")));
                if ("05ac".equalsIgnoreCase(vid)) b.append(" iphone");
                if (storage) b.append(" storage");
                b.append('\n');
            }
        } catch (Throwable t) {
            b.append("usb scan failed: ").append(t).append('\n');
        }
        return b.toString();
    }

    private static String read(java.io.File f) {
        try (BufferedReader r = new BufferedReader(new java.io.FileReader(f))) {
            String l = r.readLine();
            return l == null ? "" : l.trim();
        } catch (Throwable t) {
            return "";
        }
    }

    private static void restartApp(Context ctx, StringBuilder log) {
        line(log, "force-stop: " + sh(8, "am", "force-stop", CARLINK));
        pause(1500);
        try {
            BackVeto.allow();   // a launch asked for by us or the driver
            Intent i = ctx.getPackageManager().getLaunchIntentForPackage(CARLINK);
            if (i == null) {
                line(log, "launch: Car Link is not installed");
                return;
            }
            ctx.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            line(log, "launch: ok");
        } catch (Throwable t) {
            line(log, "launch: " + t);
        }
    }

    /**
     * True when CarPlay is up after a step and that means something: it was down before, or the
     * link state moved since the ladder began. A link that says "connected" the whole time proves
     * nothing (a frozen picture can sit behind it), so the ladder keeps climbing. When the core
     * service has never reported the link, there is no change to watch and plain "up" counts.
     */
    private static boolean back(int seconds, boolean wasUp, long mark) {
        long end = System.currentTimeMillis() + seconds * 1000L;
        while (System.currentTimeMillis() < end) {
            if (isCarPlayUp() && (!wasUp || UnitState.carPlayUp() == null
                    || UnitState.linkChangedAt != mark)) return true;
            pause(500);
        }
        return false;
    }

    private static String state() {
        return "daemon=" + prop("init.svc." + DAEMON) + " usb.config=" + prop("sys.usb.config")
                + " usb.state=" + prop("sys.usb.state");
    }

    private static String prop(String name) {
        return sh(3, "getprop", name).trim();
    }

    /** Runs a command with a time limit and returns its output; never throws. */
    private static String sh(int seconds, String... cmd) {
        Process p = null;
        try {
            p = new ProcessBuilder(cmd).redirectErrorStream(true).start();
            final Process proc = p;
            final StringBuilder out = new StringBuilder();
            Thread reader = new Thread(() -> {
                try (BufferedReader r = new BufferedReader(
                        new InputStreamReader(proc.getInputStream(), "UTF-8"))) {
                    String l;
                    while ((l = r.readLine()) != null && out.length() < 400_000) {
                        synchronized (out) {
                            out.append(l).append('\n');
                        }
                    }
                } catch (Throwable ignored) {
                }
            }, "carplay-sh");
            reader.setDaemon(true);
            reader.start();
            boolean ended = p.waitFor(seconds, TimeUnit.SECONDS);
            if (!ended) p.destroy();
            reader.join(1000);
            synchronized (out) {
                return ended ? out.toString() : out + "(timed out)";
            }
        } catch (Throwable t) {
            return "error: " + t;
        } finally {
            if (p != null) p.destroy();
        }
    }

    private static void pause(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException ignored) {
        }
    }

    private static void line(StringBuilder b, String s) {
        b.append(s.trim()).append('\n');
        Log.i(TAG, s.trim());
    }

    private static void say(Callback cb, String text) {
        try {
            if (cb != null) cb.status(text);
        } catch (Throwable ignored) {
        }
    }
}
