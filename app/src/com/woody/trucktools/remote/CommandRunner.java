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

    private static int clamp(int v) {
        return Math.max(0, Math.min(100, v));
    }
}
