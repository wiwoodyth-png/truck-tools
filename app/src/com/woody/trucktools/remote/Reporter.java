package com.woody.trucktools.remote;

import android.content.Context;
import android.os.Build;
import android.util.Base64;

import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * Sends information out of the truck. The unit sits behind the phone's hotspot, so nothing can
 * connect in; instead it uploads files to the PRIVATE repo truck-tools-reports with a token
 * scoped to that repo only. Every report is also kept on the unit (files/reports/), so nothing is
 * lost while there is no token or no signal; queued reports are sent on the next check.
 */
public final class Reporter {
    private final Context ctx;
    private final RemoteConfig config;

    public Reporter(Context ctx) {
        this.ctx = ctx.getApplicationContext();
        this.config = new RemoteConfig(ctx);
    }

    public boolean canUpload() {
        return token() != null;
    }

    /**
     * Test hook for the emulator only: global setting trucktools_reports_api may point uploads at
     * a stand-in server, and only at the emulator's own host address (http://10.0.2.2:...), which
     * no real unit can reach. Then a made-up token is used, never the real one.
     */
    private String testApi() {
        try {
            String o = android.provider.Settings.Global.getString(ctx.getContentResolver(), "trucktools_reports_api");
            return o != null && o.startsWith("http://10.0.2.2:") ? (o.endsWith("/") ? o : o + "/") : null;
        } catch (Exception e) {
            return null;
        }
    }

    private String token() {
        return testApi() != null ? "emulator-test" : config.token();
    }

    public static String stamp() {
        return new SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(new Date());
    }

    /** What the unit is and how the app is doing. */
    public String snapshot() {
        UpdateManager um = new UpdateManager(ctx);
        return "Truck Tools report " + stamp() + "\n"
                + "app versionCode " + um.installedVersionCode() + "\n"
                + "android " + Build.VERSION.RELEASE + " (sdk " + Build.VERSION.SDK_INT + ")\n"
                + "device " + Build.MANUFACTURER + " " + Build.MODEL + " / " + Build.DEVICE + "\n"
                + "build " + Build.DISPLAY + "\n"
                + "last check " + config.lastStatus() + "\n"
                + "load " + loadAvg() + "\n"
                + com.woody.trucktools.UnitState.line() + "\n"
                + "\ncarplay link changes:\n" + com.woody.trucktools.UnitState.linkHistory()
                + "\nwheel codes heard (main update 133):\n" + com.woody.trucktools.WheelButtons.recent()
                + "\nwheel buttons our reader pressed:\n" + com.woody.trucktools.WheelKeys.events()
                + "\nflash recorder, last 10 minutes:\n" + com.woody.trucktools.FlashLog.tail(120);
    }

    /** Recent log lines from this app, crashes, and the stock FYT services. */
    public String logcat() {
        return Shell.run(new String[]{"logcat", "-d", "-t", "600",
                "TruckTools:V", "AndroidRuntime:E", "*:S"}, 15_000);
    }

    /** Keeps a report on the unit until it can be sent. */
    public void queue(String name, String content) {
        File dir = new File(ctx.getFilesDir(), "reports");
        if (!dir.isDirectory()) dir.mkdirs();
        try (FileOutputStream out = new FileOutputStream(new File(dir, name))) {
            out.write(content.getBytes(StandardCharsets.UTF_8));
        } catch (Exception ignored) {
        }
    }

    /** Queues a report and tries to send everything queued. */
    public void report(String name, String content) {
        queue(name, content);
        flush();
    }

    /** How many reports are waiting on the unit. */
    public int queued() {
        File[] f = new File(ctx.getFilesDir(), "reports").listFiles();
        return f == null ? 0 : f.length;
    }

    /** Uploads queued reports, deleting each one that the repo accepted. */
    public void flush() {
        if (!canUpload()) return;
        File dir = new File(ctx.getFilesDir(), "reports");
        File[] files = dir.listFiles();
        if (files == null) return;
        java.util.Arrays.sort(files); // oldest names first, and the same order every time
        for (File f : files) {
            String err;
            try (InputStream in = new java.io.FileInputStream(f)) {
                byte[] body = Net.readAll(in);
                err = upload(f.getName(), body);
                if (EXISTS.equals(err)) {
                    // The repo already holds a file with this name (an earlier upload whose answer
                    // was lost, or a repeated name). Send it under a new name instead of retrying
                    // the same refused upload at every check for ever.
                    String n = f.getName();
                    int dot = n.lastIndexOf('.');
                    err = upload((dot > 0 ? n.substring(0, dot) : n) + "-again-" + stamp()
                            + (dot > 0 ? n.substring(dot) : ""), body);
                }
            } catch (Exception e) {
                err = UpdateManager.describe(e);
            }
            if (err == null) {
                f.delete();
            } else {
                // Offline, or the token was refused: the rest would fail the same way, and each
                // try can take a minute on a weak signal. Leave them for the next check.
                android.util.Log.i(UpdateManager.TAG, "report " + f.getName() + " not sent: " + err);
                // The repo refused this one file (too big, bad name): skip it, do not block the rest.
                if (err.startsWith("upload answered")) continue;
                break;
            }
        }
    }

    private static final String EXISTS = "already there";

    /** PUTs one file into reports/<device>/ in the private repo. Returns an error or null. */
    String upload(String name, byte[] content) {
        String token = token();
        if (token == null) return "no token";
        try {
            String test = testApi();
            String url = (test != null ? test : "https://api.github.com/") + "repos/" + Remote.OWNER + "/" + Remote.REPORTS_REPO
                    + "/contents/reports/" + Build.SERIAL + "/" + name;
            JSONObject body = new JSONObject();
            body.put("message", "report " + name);
            body.put("branch", Remote.BRANCH);
            body.put("content", Base64.encodeToString(content, Base64.NO_WRAP));
            Net.Response r = Net.send("PUT", url, token, "application/vnd.github+json",
                    body.toString().getBytes(StandardCharsets.UTF_8));
            if (r.code == 401 || r.code == 403) return "token refused (" + r.code + ")";
            if (r.code == 422) return EXISTS;
            return r.code == 200 || r.code == 201 ? null : "upload answered " + r.code;
        } catch (Exception e) {
            return UpdateManager.describe(e);
        }
    }

    /** The unit's load figures (1, 5 and 15 minutes): above 4 on this three-core chip is busy. */
    private static String loadAvg() {
        try (java.io.BufferedReader r = new java.io.BufferedReader(new java.io.FileReader("/proc/loadavg"))) {
            return r.readLine();
        } catch (Throwable t) {
            return "not readable";
        }
    }
}
