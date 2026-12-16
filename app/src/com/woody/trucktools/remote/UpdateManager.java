package com.woody.trucktools.remote;

import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInstaller;
import android.content.pm.PackageManager;
import android.os.Build;
import android.util.Log;

import java.io.IOException;
import java.io.OutputStream;

/**
 * The over-the-wifi update path.
 *
 *   1. Download channel/manifest.json and channel/manifest.json.sig.
 *   2. Ignore the manifest unless the signature verifies against the update key.
 *   3. If it offers a higher versionCode, download the APK and check its SHA-256 against the
 *      (now trusted) manifest, so a swapped file is caught.
 *   4. Hand the APK to PackageInstaller. The app is platform-signed and holds INSTALL_PACKAGES,
 *      so the install finishes with no prompt.
 *
 * GitHub only decides which bytes we see, never whether they run: a forged manifest fails
 * step 2, a swapped APK fails step 3, and an APK signed with another key fails at install.
 */
public final class UpdateManager {
    public static final String TAG = "TruckTools";
    static final String ACTION_INSTALLED = "com.woody.trucktools.INSTALL_RESULT";

    public interface Progress {
        void say(String line);
    }

    public static final class Result {
        public final Manifest manifest;   // null on error
        public final boolean newer;
        public final boolean installStarted;
        public final String error;        // null on success

        Result(Manifest m, boolean newer, boolean started, String error) {
            this.manifest = m;
            this.newer = newer;
            this.installStarted = started;
            this.error = error;
        }

        static Result fail(String e) {
            return new Result(null, false, false, e);
        }
    }

    private final Context ctx;

    public UpdateManager(Context ctx) {
        this.ctx = ctx.getApplicationContext();
    }

    /** Fetches and verifies the manifest. Never installs. */
    public Result check(Progress p) {
        String base = Remote.channelBase(ctx);
        try {
            p.say("Checking for updates…");
            Net.Response mf = Net.get(base + "manifest.json", null, null);
            if (mf.code != 200) return Result.fail("Update channel answered " + mf.code + ".");
            Net.Response sig = Net.get(base + "manifest.json.sig", null, null);
            if (sig.code != 200) return Result.fail("Update channel has no signature (" + sig.code + ").");
            if (!Crypto.verified(mf.body, sig.text())) {
                return Result.fail("Update channel signature is wrong. Ignored it.");
            }
            Manifest m = Manifest.parse(mf.text());
            int have = installedVersionCode();
            boolean newer = m.appVersionCode > have;
            p.say(newer ? "Version " + m.appVersionName + " is available." : "Up to date.");
            return new Result(m, newer, false, null);
        } catch (Exception e) {
            Log.w(TAG, "update check failed", e);
            return Result.fail("Could not reach the update channel: " + describe(e));
        }
    }

    /** Checks, and if a newer verified version exists, downloads and installs it. */
    public Result checkAndInstall(Progress p) {
        Result r = check(p);
        if (r.error != null || !r.newer) return r;
        Manifest m = r.manifest;
        // The system build (running as the system user) takes the platform-signed APK; the plan B
        // build takes the APK signed with its own key, or Android would refuse the update.
        boolean system = android.os.Process.myUid() == android.os.Process.SYSTEM_UID;
        String path = system ? m.apkPath : m.apkAltPath;
        String want = system ? m.apkSha256 : m.apkAltSha256;
        if (path.isEmpty() || want.isEmpty()) {
            return Result.fail("This version has no build for this kind of install yet.");
        }
        try {
            p.say("Downloading " + m.appVersionName + "…");
            Net.Response apk = Net.get(Remote.channelBase(ctx) + path, null, null);
            if (apk.code != 200) return Result.fail("Download answered " + apk.code + ".");
            String got = Crypto.sha256Hex(apk.body);
            if (!got.equalsIgnoreCase(want)) {
                return Result.fail("Downloaded file does not match the signed manifest. Not installed.");
            }
            p.say("Installing " + m.appVersionName + "…");
            install(apk.body);
            return new Result(m, true, true, null);
        } catch (Exception e) {
            Log.w(TAG, "update install failed", e);
            return Result.fail("Install failed: " + describe(e));
        }
    }

    private void install(byte[] apk) throws IOException {
        PackageInstaller pi = ctx.getPackageManager().getPackageInstaller();
        PackageInstaller.SessionParams params =
                new PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL);
        params.setAppPackageName(ctx.getPackageName());
        int id = pi.createSession(params);
        PackageInstaller.Session s = pi.openSession(id);
        try {
            try (OutputStream out = s.openWrite("base.apk", 0, apk.length)) {
                out.write(apk);
                s.fsync(out);
            }
            Intent done = new Intent(ACTION_INSTALLED).setPackage(ctx.getPackageName());
            // FLAG_MUTABLE (0x02000000) only exists from API 31 and is not in the API 27 SDK.
            int flags = PendingIntent.FLAG_UPDATE_CURRENT | (Build.VERSION.SDK_INT >= 31 ? 0x02000000 : 0);
            PendingIntent pending = PendingIntent.getBroadcast(ctx, id, done, flags);
            s.commit(pending.getIntentSender());
        } finally {
            s.close();
        }
    }

    @SuppressWarnings("deprecation")
    public int installedVersionCode() {
        try {
            // getLongVersionCode() is API 28; the unit is API 27.
            return ctx.getPackageManager().getPackageInfo(ctx.getPackageName(), 0).versionCode;
        } catch (PackageManager.NameNotFoundException e) {
            return 0;
        }
    }

    static String describe(Exception e) {
        return e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName();
    }
}
