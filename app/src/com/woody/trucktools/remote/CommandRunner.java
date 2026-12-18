package com.woody.trucktools.remote;

import android.content.Context;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

import com.woody.trucktools.Prefs;

/**
 * Runs the commands in a verified manifest, each at most once (by id). The manifest is signed
 * with the update key, which already has the power to replace the whole app, so these commands
 * add no new trust: they are a faster way to do things that an update could do anyway.
 *
 * Ops (output of each goes to the private reports repo, and stays queued on the unit until sent):
 *   report     snapshot of versions and status, plus recent logs
 *   logs       recent logs only
 *   shell      args.cmd (string) run with sh -c as the app (system user), 60 s limit;
 *              this is the "remote in" path: look at files, settings, processes, the stock apps
 *   settings   args.day / args.night (0-100), args.auto (true/false); applied once
 *   swc_table  learned steering wheel values, headlight state, brightness level (no detect mode)
 *   toolkit    args.module, optional args.cmd with args.ints / args.strs, args.listen (update
 *              codes), args.seconds (max 30): sends one command to the stock core service and
 *              reports every update heard on the listened codes before and after it
 *   module_dump args.modules (default [0, 4, 10]), args.maxCode (default 120), args.seconds:
 *              the current value of every update code of those modules (read-only)
 *   install_app   (0.6.0) args.url, args.sha256, args.package, optional args.splits and
 *              args.allowInstalls: download, check and silently install another app (see AppInstaller)
 *   uninstall_app (0.6.0) args.package: remove an app installed that way
 *   noop       nothing, used to test the pipe
 */
public final class CommandRunner {
    static final String TAG = "TruckTools";

    private final Context ctx;
    private final RemoteConfig config;
    private final Reporter reporter;

    public CommandRunner(Context ctx) {
        this.ctx = ctx.getApplicationContext();
        this.config = new RemoteConfig(ctx);
        this.reporter = new Reporter(ctx);
    }

    public void runAll(Manifest m) {
        for (Manifest.Command c : m.commands) {
            if (c.id == null || !config.firstTime(c.id)) continue;
            String out;
            try {
                out = run(c);
            } catch (Exception e) {
                Log.w(TAG, "command " + c.id + " failed", e);
                out = "FAILED: " + e;
            }
            reporter.report(c.id + "-" + c.op + ".txt",
                    "command " + c.id + " (" + c.op + ") at " + Reporter.stamp() + "\n\n" + out);
        }
    }

    private String run(Manifest.Command c) {
        JSONObject a = c.args;
        switch (c.op) {
            case "report":
                return reporter.snapshot() + "\n--- logs ---\n" + reporter.logcat();
            case "logs":
                return reporter.logcat();
            case "shell": {
                String cmd = a.optString("cmd", "");
                if (cmd.isEmpty()) return "no cmd given";
                long limit = Math.min(Math.max(a.optLong("seconds", 60), 1), 300) * 1000;
                return "$ " + cmd + "\n" + Shell.run(new String[]{"sh", "-c", cmd}, limit);
            }
            case "settings": {
                Prefs p = new Prefs(ctx);
                if (a.has("day")) p.setDayLevel(clamp(a.optInt("day")));
                if (a.has("night")) p.setNightLevel(clamp(a.optInt("night")));
                if (a.has("auto")) p.setAutoOn(a.optBoolean("auto"));
                return "applied " + a;
            }
            case "swc_table":
                return swcTable(a.optLong("seconds", 4));
            case "swc_record":
                return swcRecord(a.optLong("seconds", 60), a.optBoolean("detect", false));
            case "toolkit":
                return toolkitOp(a);
            case "module_dump":
                return moduleDump(a);
            case "install_app":
                try {
                    return new AppInstaller(ctx).install(a, Remote.channelBase(ctx));
                } catch (Exception e) {
                    return "FAILED: " + e;
                }
            case "uninstall_app":
                try {
                    return new AppInstaller(ctx).uninstall(a);
                } catch (Exception e) {
                    return "FAILED: " + e;
                }
            case "pull":
                try {
                    return new FilePull(ctx).pull(c.id, a);
                } catch (Throwable e) {
                    return "FAILED: " + e;
                }
            case "push":
                try {
                    return FilePull.push(ctx, a, Remote.channelBase(ctx));
                } catch (Throwable e) {
                    return "FAILED: " + e;
                }
            case "session": {
                // Lengthens a running Remote session, or ends it (minutes 0). Never starts one:
                // only the button on the unit does that.
                int min = Math.min(Math.max(a.optInt("minutes", 0), 0), 240);
                if (UpdateManager.sessionUntil == 0) return "no session is running";
                UpdateManager.sessionUntil = min == 0 ? 1 : System.currentTimeMillis() + min * 60_000L;
                return min == 0 ? "session ended" : "session runs " + min + " more minutes";
            }
            case "say": {
                final String text = a.optString("text", "");
                if (text.isEmpty()) return "no text";
                UpdateManager.lastSay = text;
                new android.os.Handler(android.os.Looper.getMainLooper()).post(() -> {
                    try {
                        for (int i = 0; i < 2; i++) android.widget.Toast.makeText(ctx, "Claude: " + text, android.widget.Toast.LENGTH_LONG).show();
                    } catch (Throwable ignored) {
                    }
                });
                return "shown: " + text;
            }
            case "noop":
                return "ok";
            default:
                return "unknown op " + c.op;
        }
    }

    /**
     * The steering wheel values the MCU has learned, the headlight state and the brightness
     * level, read from the stock core service. Does not use detect mode, so the wheel keeps
     * working while it runs.
     */
    private String swcTable(long seconds) {
        final StringBuilder sb = new StringBuilder();
        final java.util.TreeMap<Integer, Integer> learned = new java.util.TreeMap<>();
        final int[] lamp = {-1}, level = {-1};
        com.woody.trucktools.Toolkit tk = new com.woody.trucktools.Toolkit(ctx);
        if (!tk.bind()) return "com.syu.ms not found on this unit";
        waitConnected(tk);
        tk.register(10, 1, (m, code, ints) -> { if (ints != null && ints.length >= 2) learned.put(ints[0], ints[1]); });
        tk.register(0, 4, (m, code, ints) -> { if (ints != null && ints.length > 0) lamp[0] = ints[0]; });
        tk.register(0, 31, (m, code, ints) -> { if (ints != null && ints.length > 0) level[0] = ints[0]; });
        try {
            Thread.sleep(Math.min(Math.max(seconds, 2), 15) * 1000);
        } catch (InterruptedException ignored) {
        }
        tk.unbind();
        sb.append("connected to com.syu.ms: ").append(tk.isConnected() || !learned.isEmpty()).append('\n');
        sb.append("headlights (ILL): ").append(lamp[0]).append('\n');
        sb.append("brightness level: ").append(level[0]).append('\n');
        sb.append("learned keys (index, value; 50 = not learned):\n");
        for (java.util.Map.Entry<Integer, Integer> e : learned.entrySet()) {
            sb.append("  ").append(e.getKey()).append('\t').append(e.getValue()).append('\n');
        }
        return sb.toString();
    }

    /**
     * Records the six raw wheel inputs every 100 ms for up to two minutes, with the lights
     * state, so presses can be read afterwards from here. Learns and saves nothing.
     *
     * Default (from 0.14.0): detect mode stays off, so the wheel buttons keep working. The values
     * are read with the steer module's get(1, [input]), which returns the last value the MCU
     * sent. Whether the MCU sends new values outside detect mode is not known (18 Dec 2026):
     * the summary at the end says whether anything moved. args.detect true switches detect mode
     * on for the recording, as before (the wheel buttons then do nothing while it runs).
     */
    private String swcRecord(long seconds, boolean detect) {
        final int ch = com.woody.trucktools.Fyt.STEER_CHANNELS;
        final int[] now = new int[ch];
        java.util.Arrays.fill(now, -1);
        final int[] lamp = {-1};
        final int[] learning = {-1};
        final int[] pushed = {0};
        com.woody.trucktools.Toolkit tk = new com.woody.trucktools.Toolkit(ctx);
        if (!tk.bind()) return "com.syu.ms not found on this unit";
        waitConnected(tk);
        tk.register(10, com.woody.trucktools.Fyt.STEER_U_SCAN_ADC, (m, code, ints) -> {
            if (ints != null && ints.length >= 2 && ints[0] >= 0 && ints[0] < ch) { now[ints[0]] = ints[1]; pushed[0]++; }
        });
        tk.register(10, com.woody.trucktools.Fyt.STEER_U_ADC, (m, code, ints) -> {
            if (ints != null && ints.length > 0) learning[0] = ints[0];
        });
        tk.register(0, 4, (m, code, ints) -> { if (ints != null && ints.length > 0) lamp[0] = ints[0]; });
        long secs = Math.min(Math.max(seconds, 5), 120);
        StringBuilder sb = new StringBuilder();
        sb.append("raw wheel inputs every 100 ms for ").append(secs).append(" s (detect mode ")
                .append(detect ? "on: wheel buttons paused" : "off: wheel buttons keep working, values read with get")
                .append("; nothing learned or saved)\n");
        sb.append("ms,lights,held,v0,v1,v2,v3,v4,v5\n");
        int[] lo = new int[ch], hi = new int[ch];
        java.util.Arrays.fill(lo, Integer.MAX_VALUE);
        java.util.Arrays.fill(hi, Integer.MIN_VALUE);
        int rows = 0, answered = 0;
        if (detect) tk.cmd(10, com.woody.trucktools.Fyt.STEER_C_DETECT, 1);
        try {
            long start = android.os.SystemClock.elapsedRealtime();
            String last = "";
            int same = 0;
            while (android.os.SystemClock.elapsedRealtime() - start < secs * 1000) {
                Thread.sleep(100);
                if (!detect) {
                    for (int i = 0; i < ch; i++) {
                        int[] v = tk.get(10, com.woody.trucktools.Fyt.STEER_G_INPUT, i);
                        if (v != null && v.length > 0) { now[i] = v[0]; answered++; }
                    }
                }
                StringBuilder row = new StringBuilder();
                row.append(lamp[0]).append(',').append(learning[0]);
                for (int i = 0; i < ch; i++) {
                    row.append(',').append(now[i]);
                    if (now[i] >= 0) { lo[i] = Math.min(lo[i], now[i]); hi[i] = Math.max(hi[i], now[i]); }
                }
                String r = row.toString();
                // Unchanged rows are counted instead of repeated, so two minutes stay readable.
                if (r.equals(last)) { same++; continue; }
                if (same > 0) sb.append("  (same for ").append(same).append(" more samples)\n");
                same = 0;
                last = r;
                rows++;
                sb.append(android.os.SystemClock.elapsedRealtime() - start).append(',').append(r).append('\n');
            }
            if (same > 0) sb.append("  (same for ").append(same).append(" more samples)\n");
        } catch (InterruptedException ignored) {
        } finally {
            if (detect) {
                tk.cmd(10, com.woody.trucktools.Fyt.STEER_C_DETECT, 0);
                try { Thread.sleep(300); } catch (InterruptedException ignored) { }
            }
            tk.unbind();
        }
        sb.append("summary: lowest..highest per input:");
        boolean moved = false;
        for (int i = 0; i < ch; i++) {
            if (hi[i] < lo[i]) { sb.append(" v").append(i).append("=none"); continue; }
            sb.append(" v").append(i).append('=').append(lo[i]).append("..").append(hi[i]);
            if (hi[i] != lo[i]) moved = true;
        }
        sb.append("\nvalues pushed by the core service: ").append(pushed[0]);
        if (!detect) sb.append(", get answers: ").append(answered);
        sb.append("\n");
        if (!detect && !moved) {
            sb.append("nothing moved with detect mode off. If a wheel button was pressed during this recording, the MCU sends\n"
                    + "input values only in detect mode: record again with args.detect true.\n");
        }
        return sb.toString();
    }

    private static int[] ints(JSONArray a) {
        if (a == null) return null;
        int[] r = new int[a.length()];
        for (int i = 0; i < r.length; i++) r[i] = a.optInt(i);
        return r;
    }

    private static String[] strs(JSONArray a) {
        if (a == null) return null;
        String[] r = new String[a.length()];
        for (int i = 0; i < r.length; i++) r[i] = a.optString(i);
        return r;
    }

    private static String fmt(int[] ints, float[] flts, String[] strs) {
        StringBuilder b = new StringBuilder();
        b.append(java.util.Arrays.toString(ints));
        if (flts != null && flts.length > 0) b.append(" f=").append(java.util.Arrays.toString(flts));
        if (strs != null && strs.length > 0) b.append(" s=").append(java.util.Arrays.toString(strs));
        return b.toString();
    }

    private static boolean waitConnected(com.woody.trucktools.Toolkit tk) {
        for (int i = 0; i < 50 && !tk.isConnected(); i++) {
            try { Thread.sleep(100); } catch (InterruptedException e) { return false; }
        }
        return tk.isConnected();
    }

    /** One command to the core service, with everything heard on the listened codes around it. */
    private String toolkitOp(JSONObject a) {
        final int module = a.optInt("module", -1);
        if (module < 0) return "no module given";
        final long t0 = System.currentTimeMillis();
        final StringBuffer log = new StringBuffer();
        com.woody.trucktools.Toolkit tk = new com.woody.trucktools.Toolkit(ctx);
        if (!tk.bind()) return "com.syu.ms not found on this unit";
        if (!waitConnected(tk)) { tk.unbind(); return "could not connect to com.syu.ms"; }
        int[] listen = ints(a.optJSONArray("listen"));
        if (listen != null) {
            for (int code : listen) {
                tk.register(module, code, new com.woody.trucktools.Toolkit.FullListener() {
                    @Override public void onUpdate(int m, int c, int[] i) { onUpdateFull(m, c, i, null, null); }
                    @Override public void onUpdateFull(int m, int c, int[] i, float[] f, String[] s) {
                        log.append(String.format(java.util.Locale.US, "+%5d ms  update %d/%d %s%n",
                                System.currentTimeMillis() - t0, m, c, fmt(i, f, s)));
                    }
                });
            }
        }
        long seconds = Math.min(Math.max(a.optLong("seconds", 4), 1), 30);
        try { Thread.sleep(1000); } catch (InterruptedException ignored) { }
        String sent = "no command sent (listen only)";
        if (a.has("cmd")) {
            int code = a.optInt("cmd");
            int[] i = ints(a.optJSONArray("ints"));
            String[] s = strs(a.optJSONArray("strs"));
            boolean ok = tk.cmdFull(module, code, i, null, s);
            sent = String.format(java.util.Locale.US, "+%5d ms  sent cmd %d/%d %s: %s",
                    System.currentTimeMillis() - t0, module, code, fmt(i, null, s), ok ? "ok" : "FAILED");
            log.append(sent).append('\n');
        }
        try { Thread.sleep(seconds * 1000); } catch (InterruptedException ignored) { }
        tk.unbind();
        return sent + "\n\n" + log;
    }

    /** The current value of every update code of the given modules. Read-only. */
    private String moduleDump(JSONObject a) {
        int[] mods = ints(a.optJSONArray("modules"));
        if (mods == null) mods = new int[]{0, 4, 10};
        int maxCode = Math.min(Math.max(a.optInt("maxCode", 120), 1), 400);
        long seconds = Math.min(Math.max(a.optLong("seconds", 4), 2), 30);
        final java.util.TreeMap<String, String> last = new java.util.TreeMap<>();
        final java.util.TreeMap<String, Integer> count = new java.util.TreeMap<>();
        com.woody.trucktools.Toolkit tk = new com.woody.trucktools.Toolkit(ctx);
        if (!tk.bind()) return "com.syu.ms not found on this unit";
        if (!waitConnected(tk)) { tk.unbind(); return "could not connect to com.syu.ms"; }
        for (int m : mods) {
            for (int code = 0; code < maxCode; code++) {
                tk.register(m, code, new com.woody.trucktools.Toolkit.FullListener() {
                    @Override public void onUpdate(int mm, int c, int[] i) { onUpdateFull(mm, c, i, null, null); }
                    @Override public void onUpdateFull(int mm, int c, int[] i, float[] f, String[] s) {
                        String k = String.format(java.util.Locale.US, "%02d/%03d", mm, c);
                        synchronized (last) {
                            String v = fmt(i, f, s);
                            if (v.length() > 2000) v = v.substring(0, 2000) + "...";
                            last.put(k, v);
                            Integer n = count.get(k);
                            count.put(k, n == null ? 1 : n + 1);
                        }
                    }
                });
            }
        }
        try { Thread.sleep(seconds * 1000); } catch (InterruptedException ignored) { }
        tk.unbind();
        StringBuilder sb = new StringBuilder("module/code  times heard  last value\n");
        synchronized (last) {
            for (java.util.Map.Entry<String, String> e : last.entrySet()) {
                sb.append(e.getKey()).append("  x").append(count.get(e.getKey())).append("  ").append(e.getValue()).append('\n');
            }
        }
        return sb.toString();
    }

    private static int clamp(int v) {
        return Math.max(0, Math.min(100, v));
    }
}
