package com.woody.trucktools.remote;

import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageInstaller;
import android.content.pm.PackageManager;
import android.os.Build;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStream;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * Installs and removes other apps for Woody (0.6.0): the streaming apps and app stores that the
 * Play Store will not offer this uncertified unit.
 *
 *   install_app   args.url (https, or a path under the channel), args.sha256, args.package,
 *                 optional args.splits ([{url, sha256}] for split APKs), optional
 *                 args.allowInstalls (true: the app may install other apps without Woody first
 *                 visiting Android's "unknown sources" screen; meant for an app store).
 *   uninstall_app args.package
 *
 * Both refuse Truck Tools itself, its Rescue app, the stock com.syu.* apps and anything that
 * is part of the system image, so they can never touch the updater or the radio. Every file is
 * checked against the SHA-256 in the signed manifest before it is installed.
 */
final class AppInstaller {
    static final String ACTION = "com.woody.trucktools.APP_INSTALL_RESULT";

    private final Context ctx;

    AppInstaller(Context ctx) {
        this.ctx = ctx.getApplicationContext();
    }

    static String protectedReason(Context ctx, String pkg) {
        if (pkg == null || pkg.isEmpty()) return "no package given";
        if (!pkg.matches("[A-Za-z0-9_]+(\\.[A-Za-z0-9_]+)+")) return "bad package name " + pkg;
        if (pkg.startsWith("com.woody.") || pkg.equals(ctx.getPackageName())) return pkg + " is Truck Tools or Rescue";
        if (pkg.startsWith("com.syu.") || pkg.startsWith("com.fyt.")) return pkg + " is a stock head unit app";
        if (pkg.equals("android") || pkg.startsWith("com.android.") || pkg.startsWith("com.google.android.")) {
            return pkg + " is a system package";
        }
        try {
            ApplicationInfo ai = ctx.getPackageManager().getApplicationInfo(pkg, 0);
            if ((ai.flags & (ApplicationInfo.FLAG_SYSTEM | ApplicationInfo.FLAG_UPDATED_SYSTEM_APP)) != 0) {
                return pkg + " is part of the system image";
            }
        } catch (PackageManager.NameNotFoundException ignored) {
        }
        return null;
    }

    String install(JSONObject a, String channelBase) throws Exception {
        String pkg = a.optString("package", "");
        String no = protectedReason(ctx, pkg);
        if (no != null) return "REFUSED: " + no;
        StringBuilder log = new StringBuilder();
        File dir = new File(ctx.getCacheDir(), "appinstall");
        deleteAll(dir);
        dir.mkdirs();
        try {
            java.util.List<File> files = new java.util.ArrayList<>();
            files.add(fetch(resolve(a.optString("url", ""), channelBase), a.optString("sha256", ""),
                    new File(dir, "base.apk"), log));
            JSONArray splits = a.optJSONArray("splits");
            if (splits != null) {
                for (int i = 0; i < splits.length(); i++) {
                    JSONObject s = splits.getJSONObject(i);
                    files.add(fetch(resolve(s.optString("url", ""), channelBase), s.optString("sha256", ""),
                            new File(dir, "split" + i + ".apk"), log));
                }
            }
            @SuppressWarnings("deprecation")
            PackageInfo info = ctx.getPackageManager().getPackageArchiveInfo(files.get(0).getPath(), 0);
            if (info == null) return log + "FAILED: base file is not an APK Android can read";
            if (!pkg.equals(info.packageName)) {
                return log + "REFUSED: file is " + info.packageName + ", manifest said " + pkg;
            }
            log.append("package ").append(info.packageName).append(" version ").append(info.versionName)
                    .append(" (").append(info.versionCode).append(")\n");
            String result = commit(pkg, files);
            log.append("install: ").append(result).append('\n');
            if (result.startsWith("SUCCESS") && a.optBoolean("allowInstalls", false)) {
                log.append("allow installs: ").append(Shell.run(new String[]{"sh", "-c",
                        "appops set " + pkg + " REQUEST_INSTALL_PACKAGES allow; appops get " + pkg
                                + " REQUEST_INSTALL_PACKAGES"}, 20_000));
            }
            return log.toString();
        } finally {
            deleteAll(dir);
        }
    }

    /**
     * Installs one APK file that is already on the unit (the Files screen, after the driver said
     * yes). The same refusals as install_app apply, so a file can never replace Truck Tools,
     * Rescue or a stock app. Blocks until Android answers; call from a worker thread.
     */
    String installLocal(File apk) throws Exception {
        @SuppressWarnings("deprecation")
        PackageInfo info = ctx.getPackageManager().getPackageArchiveInfo(apk.getPath(), 0);
        if (info == null) return "FAILED: this file is not an app Android can read";
        String no = protectedReason(ctx, info.packageName);
        if (no != null) return "REFUSED: " + no;
        if (apk.length() > MAX_APP_BYTES) return "REFUSED: the file is larger than 400 MB";
        File dir = new File(ctx.getCacheDir(), "appinstall-local");
        deleteAll(dir);
        dir.mkdirs();
        try {
            // A private copy first: the stick can be pulled, and the session wants a steady file.
            File copy = new File(dir, "base.apk");
            java.nio.file.Files.copy(apk.toPath(), copy.toPath());
            return commit(info.packageName, java.util.Collections.singletonList(copy));
        } finally {
            deleteAll(dir);
        }
    }

    String uninstall(JSONObject a) throws Exception {
        String pkg = a.optString("package", "");
        String no = protectedReason(ctx, pkg);
        if (no != null) return "REFUSED: " + no;
        try {
            ctx.getPackageManager().getApplicationInfo(pkg, 0);
        } catch (PackageManager.NameNotFoundException e) {
            return pkg + " is not installed";
        }
        Waiter w = new Waiter();
        int id = (int) (System.currentTimeMillis() & 0x3fffffff);
        try {
            ctx.getPackageManager().getPackageInstaller().uninstall(pkg, w.sender(id));
            return "uninstall " + pkg + ": " + w.await();
        } finally {
            w.close();
        }
    }

    private static String resolve(String url, String channelBase) {
        if (url.startsWith("https://")) return url;
        if (url.isEmpty() || url.contains("..") || url.startsWith("/") || url.contains(":")) {
            throw new IllegalArgumentException("bad url " + url);
        }
        return channelBase + url;
    }

    /** Largest file install_app will fetch. Big enough for any streaming app's APK. */
    static final long MAX_APP_BYTES = 400L * 1024 * 1024;

    private static File fetch(String url, String sha, File to, StringBuilder log) throws Exception {
        if (!sha.matches("[0-9a-fA-F]{64}")) throw new IllegalArgumentException("no sha256 for " + url);
        // Keep 100 MB free beyond the file itself: a full data partition stops updates too.
        long free = to.getParentFile().getUsableSpace();
        String got = null;
        for (int attempt = 1; got == null; attempt++) {
            try {
                got = Net.download(url, to, Math.min(MAX_APP_BYTES, Math.max(free - 100L * 1024 * 1024, 0)));
            } catch (java.io.IOException e) {
                to.delete();
                if (attempt >= 3) throw e;
                log.append("download try ").append(attempt).append(" failed: ").append(e).append('\n');
                Thread.sleep(5000L * attempt);
            }
        }
        if (!got.equalsIgnoreCase(sha)) {
            to.delete();
            throw new java.io.IOException(url + " does not match the signed manifest (got " + got + ")");
        }
        log.append("downloaded ").append(url).append(" (").append(to.length()).append(" bytes, sha ok)\n");
        return to;
    }

    private String commit(String pkg, java.util.List<File> files) throws Exception {
        PackageInstaller pi = ctx.getPackageManager().getPackageInstaller();
        PackageInstaller.SessionParams params =
                new PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL);
        params.setAppPackageName(pkg);
        int id = pi.createSession(params);
        Waiter w = new Waiter();
        try (PackageInstaller.Session s = pi.openSession(id)) {
            for (File f : files) {
                try (OutputStream out = s.openWrite(f.getName(), 0, f.length());
                     java.io.FileInputStream in = new java.io.FileInputStream(f)) {
                    byte[] buf = new byte[65536];
                    int n;
                    while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
                    s.fsync(out);
                }
            }
            s.commit(w.sender(id));
            return w.await();
        } finally {
            w.close();
        }
    }

    /** Waits for PackageInstaller's answer for one session. */
    private final class Waiter extends BroadcastReceiver {
        private final CountDownLatch done = new CountDownLatch(1);
        private volatile String result = "TIMEOUT (no answer in 3 minutes)";
        private boolean registered;

        android.content.IntentSender sender(int id) {
            String action = ACTION + "." + id;
            ctx.registerReceiver(this, new IntentFilter(action));
            registered = true;
            Intent i = new Intent(action).setPackage(ctx.getPackageName());
            int flags = PendingIntent.FLAG_UPDATE_CURRENT | (Build.VERSION.SDK_INT >= 31 ? 0x02000000 : 0);
            return PendingIntent.getBroadcast(ctx, id, i, flags).getIntentSender();
        }

        @Override
        public void onReceive(Context c, Intent intent) {
            int status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE);
            String msg = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE);
            if (status == PackageInstaller.STATUS_PENDING_USER_ACTION) {
                // Plan B only: Android asks the driver. Show the prompt and report that.
                Intent confirm = intent.getParcelableExtra(Intent.EXTRA_INTENT);
                if (confirm != null) {
                    confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    try { ctx.startActivity(confirm); } catch (Exception ignored) { }
                }
                result = "WAITING for a tap on Android's install prompt";
            } else {
                result = (status == PackageInstaller.STATUS_SUCCESS ? "SUCCESS" : "FAILED status " + status)
                        + (msg != null ? ": " + msg : "");
            }
            done.countDown();
        }

        String await() throws InterruptedException {
            done.await(3, TimeUnit.MINUTES);
            return result;
        }

        void close() {
            if (registered) {
                try { ctx.unregisterReceiver(this); } catch (Exception ignored) { }
                registered = false;
            }
        }
    }

    private static void deleteAll(File f) {
        File[] kids = f.listFiles();
        if (kids != null) for (File k : kids) deleteAll(k);
        f.delete();
    }
}
