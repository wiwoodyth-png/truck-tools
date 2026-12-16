package com.woody.trucktools.remote;

import android.app.job.JobInfo;
import android.app.job.JobParameters;
import android.app.job.JobScheduler;
import android.app.job.JobService;
import android.content.ComponentName;
import android.content.Context;
import android.util.Log;

/**
 * The wifi heartbeat. About every 30 minutes with any network (the phone hotspot counts), plus
 * at boot, after an update and when the app opens:
 *   verify the channel manifest -> adopt a sealed token if offered -> run new commands
 *   -> send queued reports -> install a newer version if offered.
 * Everything is pulled by the truck, so nothing on it is open to the internet.
 */
public final class RemoteJob extends JobService {
    static final String TAG = "TruckTools";
    static final int PERIODIC_ID = 4201;
    static final int SOON_ID = 4202;

    public static void schedule(Context ctx) {
        JobScheduler js = (JobScheduler) ctx.getSystemService(Context.JOB_SCHEDULER_SERVICE);
        if (js == null) return;
        for (JobInfo j : js.getAllPendingJobs()) {
            if (j.getId() == PERIODIC_ID) return; // already scheduled; keep its timing
        }
        js.schedule(new JobInfo.Builder(PERIODIC_ID, new ComponentName(ctx, RemoteJob.class))
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                .setPersisted(true)
                .setPeriodic(Remote.NORMAL_INTERVAL_MS)
                .build());
    }

    /** One run as soon as any network is up. */
    public static void runSoon(Context ctx) {
        JobScheduler js = (JobScheduler) ctx.getSystemService(Context.JOB_SCHEDULER_SERVICE);
        if (js == null) return;
        js.schedule(new JobInfo.Builder(SOON_ID, new ComponentName(ctx, RemoteJob.class))
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                .setMinimumLatency(2_000)
                .setOverrideDeadline(60_000)
                .build());
    }

    @Override
    public boolean onStartJob(final JobParameters params) {
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    cycle(getApplicationContext(), null);
                } catch (Throwable t) {
                    Log.w(TAG, "remote cycle failed", t);
                } finally {
                    jobFinished(params, false);
                }
            }
        }, "remote-cycle").start();
        return true;
    }

    @Override
    public boolean onStopJob(JobParameters params) {
        return true;
    }

    private static final Object LOCK = new Object();

    /**
     * Keeps Truck Tools Rescue's hourly alarm set, even if nobody has opened the rescue app since
     * it was installed (Android holds back alarms and boot events from never-opened apps).
     */
    static void wakeRescue(Context ctx) {
        try {
            android.content.Intent i = new android.content.Intent("com.woody.trucktools.rescue.WAKE")
                    .setPackage("com.woody.trucktools.rescue")
                    .addFlags(android.content.Intent.FLAG_INCLUDE_STOPPED_PACKAGES);
            ctx.sendBroadcast(i);
        } catch (Exception ignored) {
            // rescue not installed (plan B units)
        }
    }

    /** One full check. Runs on a background thread; progress lines go to p if given. */
    public static UpdateManager.Result cycle(Context ctx, UpdateManager.Progress p) {
        synchronized (LOCK) {
            final UpdateManager.Progress say = p != null ? p : new UpdateManager.Progress() {
                @Override public void say(String line) { Log.i(TAG, line); }
            };
            RemoteConfig config = new RemoteConfig(ctx);
            wakeRescue(ctx);
            config.deviceSecret(); // adopt the USB build's secret into private storage early
            UpdateManager um = new UpdateManager(ctx);
            UpdateManager.Result r = um.check(say);
            if (r.error != null) {
                say.say(r.error);
                config.setStatus(r.error);
                return r;
            }
            Manifest m = r.manifest;
            if (m.sealedToken != null && config.token() == null) {
                if (config.adoptSealedToken(m.sealedToken)) say.say("Remote reports switched on.");
            }
            // First time this version reaches the channel: say hello, so Claude can see it is online.
            int code = um.installedVersionCode();
            android.content.SharedPreferences sp = ctx.getSharedPreferences("remote", Context.MODE_PRIVATE);
            if (sp.getInt("helloVersion", 0) != code) {
                Reporter rep = new Reporter(ctx);
                rep.queue("online-v" + code + "-" + Reporter.stamp() + ".txt",
                        "Truck Tools is online.\n\n" + rep.snapshot());
                sp.edit().putInt("helloVersion", code).apply();
            }
            new CommandRunner(ctx).runAll(m);
            new Reporter(ctx).flush();
            um.clearPendingIfStale(m);
            if (!r.newer) {
                config.setStatus("Up to date (version code " + um.installedVersionCode() + ").");
                return r;
            }
            boolean system = android.os.Process.myUid() == android.os.Process.SYSTEM_UID;
            if (!m.force && system) {
                // From 0.3.0: download and check quietly, then wait for Woody to tap Install now.
                UpdateManager.Result prep = um.prepare(say, m);
                if (prep.error != null) {
                    config.setStatus(prep.error);
                    return prep;
                }
                config.setStatus("Version " + m.appVersionName + " is ready to install. Tap Install now "
                        + "when the truck can stay on for about a minute.");
                UpdateNotice.show(ctx, m.appVersionName);
                return prep;
            }
            UpdateManager.Result ins = um.checkAndInstall(say);
            if (ins.error != null) say.say(ins.error);
            config.setStatus(ins.error != null ? ins.error
                    : "Installing version " + m.appVersionName + ". It restarts by itself.");
            return ins;
        }
    }
}
