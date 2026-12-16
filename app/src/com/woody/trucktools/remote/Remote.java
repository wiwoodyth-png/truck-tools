package com.woody.trucktools.remote;

import android.content.Context;
import android.provider.Settings;

/**
 * Where updates and commands come from, where reports go, and the key that proves an update
 * came from Woody.
 *
 * The update channel is the public repo wiwoodyth-png/truck-tools (channel/ folder). Nothing in
 * it is trusted until channel/manifest.json.sig verifies against UPDATE_PUBLIC_KEY, whose private
 * half lives only on Woody's Mac (keys/update-key.pem) and in Claude's workspace while building.
 * The APK signing key cannot be the anchor: the app is signed with the public AOSP platform key
 * so that it can install its own updates silently.
 *
 * Reports go to a separate PRIVATE repo, so the truck's logs are never public, and the upload
 * token can be scoped to that repo alone (it cannot touch the update channel).
 */
public final class Remote {
    private Remote() {}

    public static final String OWNER = "wiwoodyth-png";
    public static final String REPO = "truck-tools";
    public static final String REPORTS_REPO = "truck-tools-reports";
    public static final String BRANCH = "main";

    /** Raw files. GitHub caches these for up to about 5 minutes, which is fine for updates. */
    public static final String RAW = "https://raw.githubusercontent.com/" + OWNER + "/" + REPO + "/" + BRANCH + "/channel/";

    /** Normal check interval. JobScheduler will not go below 15 minutes. */
    public static final long NORMAL_INTERVAL_MS = 30 * 60_000L;

    /**
     * The channel base URL. A different base can be set for testing with
     *   adb shell settings put global trucktools_channel http://10.0.2.2:8000/
     * That is safe to allow: whatever the base, a manifest still has to carry a valid signature
     * from the update key, and the APK still has to match the hash inside it.
     */
    public static String channelBase(Context ctx) {
        try {
            String o = Settings.Global.getString(ctx.getContentResolver(), "trucktools_channel");
            if (o != null && !o.trim().isEmpty()) return o.trim().endsWith("/") ? o.trim() : o.trim() + "/";
        } catch (Exception ignored) {
        }
        return RAW;
    }

    /** RSA public key of the update signing key (keys/update-pub.pem). */
    public static final String UPDATE_PUBLIC_KEY =
            "MIIBIjANBgkqhkiG9w0BAQEFAAOCAQ8AMIIBCgKCAQEAkc3jmEtlYuhEZy8XC/MW"
            + "L+z7FuaHMlQNa+ZjirDZNftwDnFHxRp9RblhB0MuFkM57/vdIl2HqCDsuswq3bDX"
            + "pOgdu2oUSV8LGVBGpO/k9BYSG54fLhyoOnWyWqNSrrz5jKW1rs8X0lW41t6nS5zP"
            + "5zHTx3gOLMdPH7mqOfWFS1Kf8RZFRTQas8bikSUVKFoiEb7wrDPNspJ7N2UP9aMS"
            + "nlo3MwJu52ZGtfoVJQcRQgctzlEepWvo6vFAlOoqUOU+i7ymqy1AzdfFwMQStjfA"
            + "fjNesKcGbXbuTIhp/HzfqPmYB00xtkf0CqRnrTh33JvU9C/P9X+Qj9MEAQj6H69Z"
            + "OQIDAQAB";
}
