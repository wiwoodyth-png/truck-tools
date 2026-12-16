package com.woody.trucktools.rescue;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageInstaller;
import android.content.pm.PackageManager;
import android.os.SystemClock;
import android.provider.Settings;
import android.util.Base64;
import android.util.Log;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.security.KeyFactory;
import java.security.MessageDigest;
import java.security.PublicKey;
import java.security.Signature;
import java.security.spec.X509EncodedKeySpec;

/**
 * Truck Tools Rescue. A deliberately small app, installed once from the USB stick and never
 * updated, whose only job is to keep Truck Tools installable over wifi even if a Truck Tools
 * update breaks Truck Tools' own updater.
 *
 * About every hour (and at boot, and when opened) it reads the same signed channel. If Truck
 * Tools is missing, it installs the latest. If Truck Tools has been behind the channel for more
 * than 3 hours (it normally updates itself within about 30 minutes), it assumes Truck Tools is
 * stuck and installs the latest itself. It trusts exactly what Truck Tools trusts: a manifest
 * signed by the update key, and an APK matching the hash inside it.
 */
public final class Rescue {
    static final String TAG = "TruckToolsRescue";
    static final String MAIN = "com.woody.trucktools";
    static final String RAW = "https://raw.githubusercontent.com/wiwoodyth-png/truck-tools/main/channel/";
    static final long STUCK_MS = 3 * 3600_000L;
    static final String ACTION_TICK = "com.woody.trucktools.rescue.TICK";
    static final String ACTION_RESULT = "com.woody.trucktools.rescue.RESULT";
    /** Sent by Truck Tools on every check: only makes sure the hourly alarm is set. */
    static final String ACTION_WAKE = "com.woody.trucktools.rescue.WAKE";

    static final String UPDATE_PUBLIC_KEY =
            "MIIBIjANBgkqhkiG9w0BAQEFAAOCAQ8AMIIBCgKCAQEAkc3jmEtlYuhEZy8XC/MW"
            + "L+z7FuaHMlQNa+ZjirDZNftwDnFHxRp9RblhB0MuFkM57/vdIl2HqCDsuswq3bDX"
            + "pOgdu2oUSV8LGVBGpO/k9BYSG54fLhyoOnWyWqNSrrz5jKW1rs8X0lW41t6nS5zP"
            + "5zHTx3gOLMdPH7mqOfWFS1Kf8RZFRTQas8bikSUVKFoiEb7wrDPNspJ7N2UP9aMS"
            + "nlo3MwJu52ZGtfoVJQcRQgctzlEepWvo6vFAlOoqUOU+i7ymqy1AzdfFwMQStjfA"
            + "fjNesKcGbXbuTIhp/HzfqPmYB00xtkf0CqRnrTh33JvU9C/P9X+Qj9MEAQj6H69Z"
            + "OQIDAQAB";

    private Rescue() {}

    /** Hourly check, delivered even after the unit sleeps (fires on the next wake). */
    static void schedule(Context ctx) {
        AlarmManager am = (AlarmManager) ctx.getSystemService(Context.ALARM_SERVICE);
        PendingIntent pi = PendingIntent.getBroadcast(ctx, 0,
                new Intent(ACTION_TICK).setPackage(ctx.getPackageName()), PendingIntent.FLAG_UPDATE_CURRENT);
        am.setInexactRepeating(AlarmManager.ELAPSED_REALTIME,
                SystemClock.elapsedRealtime() + 5 * 60_000L, AlarmManager.INTERVAL_HOUR, pi);
    }

    /**
     * One check. now=true (from the screen) installs as soon as Truck Tools is behind, without
     * waiting the 3 hours. Returns a line for the screen.
     */
    static String check(Context ctx, boolean now) {
        String status;
        try {
            String base = channelBase(ctx);
            byte[] mf = get(base + "manifest.json");
            String sig = new String(get(base + "manifest.json.sig"), "UTF-8").trim();
            if (!verified(mf, sig)) {
                status = "Update channel signature is wrong. Did nothing.";
            } else {
                JSONObject app = new JSONObject(new String(mf, "UTF-8")).getJSONObject("app");
                int want = app.getInt("versionCode");
                int have = installedMainVersion(ctx);
                SharedPreferences p = ctx.getSharedPreferences("rescue", Context.MODE_PRIVATE);
                if (have >= want) {
                    p.edit().remove("behindSince").remove("behindVersion").apply();
                    status = "Truck Tools is fine (version code " + have + ").";
                } else {
                    long since = p.getInt("behindVersion", 0) == want ? p.getLong("behindSince", 0) : 0;
                    if (since == 0) {
                        since = System.currentTimeMillis();
                        p.edit().putInt("behindVersion", want).putLong("behindSince", since).apply();
                    }
                    long behind = System.currentTimeMillis() - since;
                    if (have == 0 || now || behind >= stuckMs(ctx)) {
                        byte[] apk = get(base + app.getString("apk"));
                        if (!sha256Hex(apk).equalsIgnoreCase(app.getString("sha256"))) {
                            status = "Downloaded file does not match the signed channel. Did nothing.";
                        } else {
                            install(ctx, apk);
                            status = (have == 0 ? "Truck Tools was missing. " : "Truck Tools was stuck at "
                                    + have + ". ") + "Installing version " + app.optString("versionName") + ".";
                        }
                    } else {
                        status = "Truck Tools is behind (" + have + " < " + want + ") for "
                                + behind / 60_000 + " min; giving it until 3 hours to update itself.";
                    }
                }
            }
        } catch (Exception e) {
            Log.w(TAG, "check failed", e);
            status = "Could not reach the update channel: " + (e.getMessage() != null ? e.getMessage() : e);
        }
        Log.i(TAG, status);
        setStatus(ctx, status);
        return status;
    }

    static void setStatus(Context ctx, String s) {
        ctx.getSharedPreferences("rescue", Context.MODE_PRIVATE).edit()
                .putString("status", s).putLong("at", System.currentTimeMillis()).apply();
    }

    @SuppressWarnings("deprecation")
    static int installedMainVersion(Context ctx) {
        try {
            return ctx.getPackageManager().getPackageInfo(MAIN, 0).versionCode;
        } catch (PackageManager.NameNotFoundException e) {
            return 0;
        }
    }

    private static void install(Context ctx, byte[] apk) throws Exception {
        PackageInstaller pi = ctx.getPackageManager().getPackageInstaller();
        PackageInstaller.SessionParams params =
                new PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL);
        params.setAppPackageName(MAIN);
        int id = pi.createSession(params);
        PackageInstaller.Session s = pi.openSession(id);
        try {
            try (OutputStream out = s.openWrite("base.apk", 0, apk.length)) {
                out.write(apk);
                s.fsync(out);
            }
            PendingIntent done = PendingIntent.getBroadcast(ctx, id,
                    new Intent(ACTION_RESULT).setPackage(ctx.getPackageName()), PendingIntent.FLAG_UPDATE_CURRENT);
            s.commit(done.getIntentSender());
        } finally {
            s.close();
        }
    }

    private static String channelBase(Context ctx) {
        String o = Settings.Global.getString(ctx.getContentResolver(), "trucktools_channel");
        if (o != null && !o.trim().isEmpty()) return o.trim().endsWith("/") ? o.trim() : o.trim() + "/";
        return RAW;
    }

    /** Test hook: adb shell settings put global trucktools_rescue_stuck_min 0 */
    private static long stuckMs(Context ctx) {
        String o = Settings.Global.getString(ctx.getContentResolver(), "trucktools_rescue_stuck_min");
        try {
            return o == null ? STUCK_MS : Long.parseLong(o.trim()) * 60_000L;
        } catch (NumberFormatException e) {
            return STUCK_MS;
        }
    }

    private static byte[] get(String url) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        try {
            c.setConnectTimeout(15_000);
            c.setReadTimeout(60_000);
            c.setUseCaches(false);
            c.setRequestProperty("User-Agent", "TruckToolsRescue");
            if (c.getResponseCode() != 200) throw new Exception(url.substring(url.lastIndexOf('/') + 1) + " answered " + c.getResponseCode());
            try (InputStream in = c.getInputStream()) {
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                byte[] buf = new byte[16384];
                int n;
                while ((n = in.read(buf)) > 0) {
                    out.write(buf, 0, n);
                    if (out.size() > 64 * 1024 * 1024) throw new Exception("download too large");
                }
                return out.toByteArray();
            }
        } finally {
            c.disconnect();
        }
    }

    private static boolean verified(byte[] data, String sigB64) {
        try {
            PublicKey key = KeyFactory.getInstance("RSA").generatePublic(
                    new X509EncodedKeySpec(Base64.decode(UPDATE_PUBLIC_KEY, Base64.DEFAULT)));
            Signature s = Signature.getInstance("SHA256withRSA");
            s.initVerify(key);
            s.update(data);
            return s.verify(Base64.decode(sigB64, Base64.DEFAULT));
        } catch (Exception e) {
            return false;
        }
    }

    private static String sha256Hex(byte[] data) throws Exception {
        StringBuilder sb = new StringBuilder();
        for (byte b : MessageDigest.getInstance("SHA-256").digest(data)) sb.append(String.format("%02x", b));
        return sb.toString();
    }
}
