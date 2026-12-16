package com.woody.trucktools.remote;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Base64;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;

/**
 * The app's private remote state: the device secret, the report upload token, which commands
 * have run, and the last check result.
 *
 * The device secret is a random 32-byte key that ships only inside the USB build
 * (assets/device-secret.bin). On first run it is copied into private storage, because the builds
 * published to the public channel must not contain it. Anything private the channel carries,
 * such as the report token, is sealed with this secret (tools/seal.py), so it is useless to
 * anyone reading the public repo.
 */
public final class RemoteConfig {
    private final Context ctx;
    private final SharedPreferences p;

    public RemoteConfig(Context ctx) {
        this.ctx = ctx.getApplicationContext();
        this.p = this.ctx.getSharedPreferences("remote", Context.MODE_PRIVATE);
    }

    // ---- device secret -------------------------------------------------------------

    /** The device secret, from private storage, or adopted from the USB build's asset. */
    public byte[] deviceSecret() {
        String stored = p.getString("secret", null);
        if (stored != null) return Base64.decode(stored, Base64.NO_WRAP);
        try (InputStream in = ctx.getAssets().open("device-secret.bin")) {
            byte[] s = Net.readAll(in);
            if (s.length == 32) {
                p.edit().putString("secret", Base64.encodeToString(s, Base64.NO_WRAP)).apply();
                return s;
            }
        } catch (Exception ignored) {
            // channel builds carry no secret; the stored copy is used instead
        }
        return null;
    }

    // ---- report token --------------------------------------------------------------

    public String token() {
        String t = p.getString("token", null);
        return t == null || t.isEmpty() ? null : t;
    }

    /** Opens a token sealed with the device secret and keeps it. Returns true if adopted. */
    public boolean adoptSealedToken(String sealedB64) {
        if (sealedB64 == null || sealedB64.isEmpty()) return false;
        byte[] secret = deviceSecret();
        if (secret == null) return false;
        try {
            String t = new String(Crypto.open(secret, sealedB64), StandardCharsets.UTF_8).trim();
            if (t.isEmpty()) return false;
            p.edit().putString("token", t).apply();
            return true;
        } catch (Exception e) {
            return false; // wrong secret or damaged blob
        }
    }

    public void clearToken() {
        p.edit().remove("token").apply();
    }

    // ---- commands and status -------------------------------------------------------

    /** True the first time an id is seen, so each command runs at most once. */
    public boolean firstTime(String id) {
        String key = "done_" + id;
        if (p.getBoolean(key, false)) return false;
        p.edit().putBoolean(key, true).commit(); // commit: survive a crash mid-command
        return true;
    }

    public long lastCheck() {
        return p.getLong("lastCheck", 0);
    }

    public String lastStatus() {
        return p.getString("lastStatus", "Not checked yet.");
    }

    public void setStatus(String s) {
        p.edit().putString("lastStatus", s).putLong("lastCheck", System.currentTimeMillis()).apply();
    }
}
