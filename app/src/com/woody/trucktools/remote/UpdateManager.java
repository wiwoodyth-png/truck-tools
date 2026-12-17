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

    /**
     * Set while a Remote session runs: the manifest is then read through GitHub's API, which has
     * no 5 minute cache, so a command sent from the workshop arrives within seconds. Any trouble
     * on that route (rate limit, token refused, offline) falls back to the normal raw file. The
     * signature check is the same either way, so this route cannot let anything else in.
     */
    public static volatile boolean fresh;
    /** End of the running Remote session (0 = none). A "session" command can move or end it. */
    public static volatile long sessionUntil;
    /** The last line Claude sent to the screen with a "say" command. */
    public static volatile String lastSay;

    private Net.Response fetch(String base, String name) throws java.io.IOException {
        if (fresh && Remote.RAW.equals(base)) {
            String api = "https://api.github.com/repos/" + Remote.OWNER + "/" + Remote.REPO
                    + "/contents/channel/" + name + "?ref=" + Remote.BRANCH;
            try {
                String token = new RemoteConfig(ctx).token();
                Net.Response r = token == null ? null : Net.get(api, token, "application/vnd.github.raw");
                if (r == null || r.code != 200) r = Net.get(api, null, "application/vnd.github.raw");
                if (r.code == 200 && r.body != null && r.body.length > 0) return r;
            } catch (Exception e) {
                Log.i(TAG, "fresh route failed, using the normal one: " + e);
            }
        }
        return Net.get(base + name, null, null);
    }

    /** Fetches and verifies the manifest. Never installs. */
    public Result check(Progress p) {
        String base = Remote.channelBase(ctx);
        try {
            p.say("Checking for updates…");
            Net.Response mf = fetch(base, "manifest.json");
            if (mf.code != 200) return Result.fail("Update channel answered " + mf.code + ".");
            Net.Response sig = fetch(base, "manifest.json.sig");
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
            holdRescue(false); // see installPending: never leave the week's hold behind an install
            install(apk.body);
            return new Result(m, true, true, null);
        } catch (Exception e) {
            Log.w(TAG, "update install failed", e);
            return Result.fail("Install failed: " + describe(e));
        }
    }

    // ---- ask first (from 0.3.0) ------------------------------------------------------------

    static final String PREFS = "pending";
    /** Rescue (on the USB stick, never updated) reads this; it is its grace period in minutes. */
    static final String RESCUE_HOLD = "trucktools_rescue_stuck_min";

    /** Version name of an update that is downloaded, verified and waiting for Woody's OK, or null. */
    public String pendingName() {
        android.content.SharedPreferences sp = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        int code = sp.getInt("code", 0);
        if (code <= installedVersionCode() || !pendingFile().exists()) return null;
        return sp.getString("name", "?");
    }

    private java.io.File pendingFile() {
        return new java.io.File(ctx.getFilesDir(), "pending.apk");
    }

    /** Downloads and verifies the newer version, keeps it, and waits for Woody. Never installs. */
    public Result prepare(Progress p, Manifest m) {
        boolean system = android.os.Process.myUid() == android.os.Process.SYSTEM_UID;
        String path = system ? m.apkPath : m.apkAltPath;
        String want = system ? m.apkSha256 : m.apkAltSha256;
        if (path.isEmpty() || want.isEmpty()) return Result.fail("This version has no build for this kind of install yet.");
        android.content.SharedPreferences sp = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        try {
            java.io.File f = pendingFile();
            boolean have = f.exists() && sp.getInt("code", 0) == m.appVersionCode
                    && want.equalsIgnoreCase(sp.getString("sha", ""));
            if (!have) {
                p.say("Downloading " + m.appVersionName + "…");
                Net.Response apk = Net.get(Remote.channelBase(ctx) + path, null, null);
                if (apk.code != 200) return Result.fail("Download answered " + apk.code + ".");
                if (!Crypto.sha256Hex(apk.body).equalsIgnoreCase(want)) {
                    return Result.fail("Downloaded file does not match the signed manifest. Not kept.");
                }
                try (java.io.FileOutputStream out = new java.io.FileOutputStream(f)) {
                    out.write(apk.body);
                }
                sp.edit().putInt("code", m.appVersionCode).putString("name", m.appVersionName)
                        .putString("sha", want).putString("notes", m.notes).commit();
            }
            holdRescue(true);
            p.say("Version " + m.appVersionName + " is ready. Tap Install now when the truck can stay on for a minute.");
            return new Result(m, true, false, null);
        } catch (Exception e) {
            Log.w(TAG, "update download failed", e);
            return Result.fail("Download failed: " + describe(e));
        }
    }

    /** Installs the waiting update after checking it again. Called when Woody taps Install now. */
    public Result installPending(Progress p) {
        android.content.SharedPreferences sp = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        java.io.File f = pendingFile();
        if (pendingName() == null) return Result.fail("No update is waiting.");
        try {
            byte[] apk;
            try (java.io.FileInputStream in = new java.io.FileInputStream(f)) {
                apk = Net.readAll(in);
            }
            if (!Crypto.sha256Hex(apk).equalsIgnoreCase(sp.getString("sha", ""))) {
                f.delete();
                return Result.fail("The saved update did not check out. It will download again.");
            }
            p.say("Installing " + sp.getString("name", "") + "… keep the truck on.");
            // Give Rescue its normal 3 hours back BEFORE installing. If the new version turns out
            // to be broken it can never do this itself, and Rescue would sit out the week's hold.
            holdRescue(false);
            install(apk);
            return new Result(null, true, true, null);
        } catch (Exception e) {
            Log.w(TAG, "pending install failed", e);
            return Result.fail("Install failed: " + describe(e));
        }
    }

    /** Clears a waiting update that is no longer newer (installed, or withdrawn from the channel). */
    public void clearPendingIfStale(Manifest m) {
        android.content.SharedPreferences sp = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        int code = sp.getInt("code", 0);
        if (code != 0 && (code <= installedVersionCode() || m == null || code > m.appVersionCode)) {
            pendingFile().delete();
            sp.edit().clear().commit();
        }
        if (pendingName() == null) holdRescue(false);
    }

    /**
     * While an update waits for Woody's OK, Rescue must not install it behind his back (it acts
     * after 3 hours behind). A 30 day hold keeps it out; its Fix button still works at once.
     * Only the system build may write this setting; plan B simply skips it.
     */
    void holdRescue(boolean hold) {
        try {
            android.provider.Settings.Global.putString(ctx.getContentResolver(), RESCUE_HOLD, hold ? "43200" : "180");
        } catch (Exception e) {
            Log.i(TAG, "rescue hold not set: " + e);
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
