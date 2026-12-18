package com.woody.trucktools;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.util.Log;

import java.util.Locale;

/**
 * The unit's sound equalizer, driven the way the seller's own equalizer app drives it.
 *
 * On this unit the sound runs through a software effect (JamesDSP). The seller's app com.syu.eq
 * keeps the 15 band values in the property persist.fyt.ValueForEQ ("-6.0,-5.0,...", exactly 15
 * numbers, each -12 to +12) and re-applies them when its service is started with the action
 * com.syu.flashEQ (read from the seller's code, 16 Dec 2026). The core service starts the same
 * action at every boot, so what is written here stays. The chip sound commands do nothing on
 * this unit. This class writes the same property and starts the same service, so nothing of the
 * seller's is replaced. Opening the seller's own equalizer and moving a slider there overwrites it.
 *
 * The bass boost amount (persist.fyt.ValueForBass) is left alone: the seller's app writes it as
 * "80.0" but reads it back as a whole number, so what it really does on this unit is unknown.
 *
 * Before the first change the truck's own values are saved, and Reset puts exactly those back.
 * Only the system build may write the properties; plan B reports that it cannot.
 */
final class Equalizer {
    private static final String TAG = "TruckTools.Eq";
    static final String PROP_EQ = "persist.fyt.ValueForEQ";
    static final String ACTION_APPLY = "com.syu.flashEQ";
    static final String EQ_APP = "com.syu.eq";
    static final int BANDS = 15;
    static final float LIMIT = 10f;          // most a band is ever pushed, up or down
    static final int SLIDER = 10;            // Bass / Mid / Treble go from -10 to +10

    /** What the truck had on 16 Dec 2026, used only if nothing was saved before a first change. */
    static final float[] SELLER = {-6, -5, -3, -1, 0, 0, 0, 0, 0, 0, 1, 1, 1, 0, -2};

    static final String[] PRESET_NAMES = {"Flat", "Rock", "Talk", "Bass boost", "Seller's", "Rap", "EDM", "Country"};
    /** The entry that stands for what the truck had before our first change. */
    static final int ORIGINAL = 4;
    private static final float[][] PRESETS = {
            {0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0},
            {4, 4, 3, 2, 0, -1, -2, -1, 0, 1, 2, 3, 4, 4, 3},
            {-4, -4, -3, -2, 0, 1, 2, 3, 3, 3, 2, 1, 0, -1, -2},
            {6, 6, 5, 4, 2, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0},
            null,   // the saved original
            {7, 7, 6, 4, 2, 0, -1, -1, 0, 1, 2, 2, 3, 3, 2},      // Rap: heavy low end, clear voice
            {6, 6, 5, 3, 1, 0, -1, -2, -1, 0, 2, 3, 4, 5, 4},     // EDM: deep bass, bright top
            {2, 2, 2, 1, 0, 0, 1, 2, 3, 3, 3, 2, 2, 2, 1},        // Country / folk: voice and strings
    };

    // ---- the four sound buttons on the home screen (18 Dec 2026) -------------------------------

    static final String[] MODE_NAMES = {"Rap", "EDM", "Country / Folk", "Podcast"};
    private static final int[] MODE_PRESET = {5, 6, 7};
    static final int MODE_PODCAST = 3;

    /** Which home screen sound button is in force, or -1 when the sound was set some other way. */
    static int mode(Context c) {
        if (!processingOn()) return MODE_PODCAST;
        if (bass(c) != 0 || mid(c) != 0 || treble(c) != 0) return -1;
        int p = preset(c);
        for (int i = 0; i < MODE_PRESET.length; i++) if (MODE_PRESET[i] == p) return i;
        return -1;
    }

    /**
     * One tap on a home screen sound button. Podcast is lip sync mode (the sound effect off, so
     * speech sits closer to the picture). The three music buttons switch the effect back on and
     * apply their curve, with one re-apply. Returns null when it worked, else a short reason.
     */
    static String setMode(Context c, int which) {
        if (which == MODE_PODCAST) return processingOn() ? setProcessing(c, false) : null;
        if (which < 0 || which >= MODE_PRESET.length) return "Unknown sound button.";
        try {
            if (!processingOn()) {
                SharedPreferences p = prefs(c);
                if (!p.contains("origProcessing")) {
                    p.edit().putString("origProcessing", getProp(PROP_PROCESSING)).commit();
                }
                if (!setProp(PROP_PROCESSING, "true")) return "This build may not change the sound setting.";
            }
        } catch (Throwable t) {
            return "Could not change the sound setting.";
        }
        return set(c, MODE_PRESET[which], 0, 0, 0);
    }
    // How much each slider moves each band, low bands first.
    private static final float[] W_BASS = {1f, 1f, 0.9f, 0.7f, 0.4f, 0.15f, 0, 0, 0, 0, 0, 0, 0, 0, 0};
    private static final float[] W_MID = {0, 0, 0, 0.1f, 0.3f, 0.6f, 0.9f, 1f, 0.9f, 0.6f, 0.3f, 0.1f, 0, 0, 0};
    private static final float[] W_TREBLE = {0, 0, 0, 0, 0, 0, 0, 0, 0, 0.15f, 0.4f, 0.7f, 0.9f, 1f, 1f};

    private Equalizer() {
    }

    private static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences("eq", Context.MODE_PRIVATE);
    }

    // ---- the picture Woody set ---------------------------------------------------------------

    static int preset(Context c) { return prefs(c).getInt("preset", ORIGINAL); }
    static int bass(Context c) { return prefs(c).getInt("bass", 0); }
    static int mid(Context c) { return prefs(c).getInt("mid", 0); }
    static int treble(Context c) { return prefs(c).getInt("treble", 0); }

    /** The 15 band values for a preset plus the three sliders, each kept within the limit. */
    static float[] curve(Context c, int preset, int bass, int mid, int treble) {
        float[] base = preset >= 0 && preset < PRESETS.length && PRESETS[preset] != null
                ? PRESETS[preset] : original(c);
        float[] out = new float[BANDS];
        for (int i = 0; i < BANDS; i++) {
            float v = base[i] + bass * W_BASS[i] + mid * W_MID[i] + treble * W_TREBLE[i];
            v = Math.round(v * 2f) / 2f;                 // half steps
            out[i] = Math.max(-LIMIT, Math.min(LIMIT, v));
        }
        return out;
    }

    static String format(float[] bands) {
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < bands.length; i++) {
            if (i > 0) b.append(',');
            b.append(String.format(Locale.US, "%.1f", bands[i]));
        }
        return b.toString();
    }

    /** Parses "a,b,c..." into exactly 15 numbers, or null when it is not that. */
    static float[] parse(String s) {
        if (s == null) return null;
        String[] p = s.trim().split(",");
        if (p.length != BANDS) return null;
        float[] out = new float[BANDS];
        try {
            for (int i = 0; i < BANDS; i++) out[i] = Float.parseFloat(p[i].trim());
        } catch (NumberFormatException e) {
            return null;
        }
        return out;
    }

    // ---- the unit ----------------------------------------------------------------------------

    /** The values in force on the unit right now, or null when the property is empty or odd. */
    static float[] onUnit() {
        return parse(getProp(PROP_EQ));
    }

    /** The values the truck had before our first change (saved then), else the known seller set. */
    static float[] original(Context c) {
        float[] saved = parse(prefs(c).getString("origEq", null));
        return saved != null ? saved : SELLER;
    }

    private static void saveOriginalOnce(Context c) {
        SharedPreferences p = prefs(c);
        if (p.contains("origSaved")) return;
        String eq = getProp(PROP_EQ);
        SharedPreferences.Editor e = p.edit().putBoolean("origSaved", true);
        if (parse(eq) != null) e.putString("origEq", eq);
        e.commit();
        Log.i(TAG, "saved the truck's own setting: " + eq);
    }

    /**
     * Stores the choice and applies it. Returns null when it worked, else a short reason for the
     * screen. Safe to call from any thread.
     */
    static String set(Context c, int preset, int bass, int mid, int treble) {
        saveOriginalOnce(c);
        prefs(c).edit().putInt("preset", preset).putInt("bass", bass).putInt("mid", mid)
                .putInt("treble", treble).apply();
        return write(c, format(curve(c, preset, bass, mid, treble)));
    }

    /** Puts back exactly what the truck had before our first change. */
    static String reset(Context c) {
        saveOriginalOnce(c);
        SharedPreferences p = prefs(c);
        p.edit().putInt("preset", ORIGINAL).putInt("bass", 0).putInt("mid", 0)
                .putInt("treble", 0).apply();
        return write(c, format(original(c)));
    }

    private static String write(Context c, String eq) {
        try {
            if (!setProp(PROP_EQ, eq)) return "This build may not change the sound setting.";
            if (!eq.equals(getProp(PROP_EQ))) return "The unit did not keep the new setting.";
            // The seller's equalizer service reads the property and pushes it into the effect.
            Object started = applyQuietly(c);
            Log.i(TAG, "applied " + eq + (started == null ? " (saved; the seller's equalizer did not answer)" : ""));
            return started == null ? "Saved. It takes effect at the next start of the unit." : null;
        } catch (Throwable t) {
            Log.w(TAG, "equalizer write failed", t);
            return "Could not change the sound setting.";
        }
    }

    // ---- lip-sync test: the whole sound effect on or off ----------------------------------------

    static final String PROP_PROCESSING = "persist.fyt.ASPEnable";

    /** True when the unit's sound effect (equalizer, bass boost) is on. The seller's default is on. */
    static boolean processingOn() {
        return !"false".equals(getProp(PROP_PROCESSING));
    }

    /**
     * Switches the seller's whole sound effect on or off, the way the seller's own code does
     * (their master switch, then the same re-apply). Off means no equalizer at all, which is the
     * test for whether the effect is what delays the sound behind the picture. The value from
     * before our first change is remembered. Returns null when it worked, else a short reason.
     */
    static String setProcessing(Context c, boolean on) {
        try {
            SharedPreferences p = prefs(c);
            if (!p.contains("origProcessing")) {
                p.edit().putString("origProcessing", getProp(PROP_PROCESSING)).commit();
            }
            String v = on ? "true" : "false";
            if (!setProp(PROP_PROCESSING, v)) return "This build may not change the sound setting.";
            if (!v.equals(getProp(PROP_PROCESSING))) return "The unit did not keep the new setting.";
            Object started = applyQuietly(c);
            Log.i(TAG, "sound processing " + (on ? "on" : "off")
                    + (started == null ? " (saved; the seller's equalizer did not answer)" : ""));
            return started == null ? "Saved. It takes effect at the next start of the unit." : null;
        } catch (Throwable t) {
            Log.w(TAG, "processing switch failed", t);
            return "Could not change the sound setting.";
        }
    }

    /**
     * Asks the seller's equalizer service to re-apply, with the music stream muted for half a
     * second around it. On the truck (17 Dec 2026) every re-apply made a short scratch in the
     * speakers; the mute is meant to cover it. The unmute always runs, and nothing is touched when
     * the stream was already muted. Not yet heard on the truck.
     */
    static final int MUTE_MS = 300;   // 500 until 0.14.0; Woody heard no scratch but a long pause

    private static Object applyQuietly(Context c) {
        boolean dipped = false;
        android.media.AudioManager am = null;
        try {
            am = (android.media.AudioManager) c.getApplicationContext().getSystemService(Context.AUDIO_SERVICE);
            if (am != null && !am.isStreamMute(android.media.AudioManager.STREAM_MUSIC)) {
                am.adjustStreamVolume(android.media.AudioManager.STREAM_MUSIC, android.media.AudioManager.ADJUST_MUTE, 0);
                dipped = true;
            }
        } catch (Throwable t) {
            Log.w(TAG, "could not mute around the change: " + t);
        }
        try {
            return c.startService(new Intent(ACTION_APPLY).setPackage(EQ_APP));
        } finally {
            if (dipped) {
                final android.media.AudioManager a = am;
                new android.os.Handler(android.os.Looper.getMainLooper()).postDelayed(() -> {
                    try {
                        a.adjustStreamVolume(android.media.AudioManager.STREAM_MUSIC, android.media.AudioManager.ADJUST_UNMUTE, 0);
                    } catch (Throwable t) {
                        Log.w(TAG, "unmute failed: " + t);
                    }
                }, MUTE_MS);
            }
        }
    }

    static String getProp(String name) {
        try {
            return (String) Class.forName("android.os.SystemProperties")
                    .getMethod("get", String.class, String.class).invoke(null, name, "");
        } catch (Throwable t) {
            return "";
        }
    }

    private static boolean setProp(String name, String value) {
        try {
            Class.forName("android.os.SystemProperties")
                    .getMethod("set", String.class, String.class).invoke(null, name, value);
            return true;
        } catch (Throwable t) {
            Log.w(TAG, "setprop " + name + " refused: " + t);
            return false;
        }
    }
}
