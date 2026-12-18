package com.woody.trucktools;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.drawable.Drawable;
import android.media.AudioManager;
import android.net.wifi.WifiManager;
import android.os.SystemClock;
import android.view.KeyEvent;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.List;

/**
 * The tiles on the home screen that Woody arranges himself. Each entry is "app:<package>" or
 * "act:<id>" (a quick action). Saved in the "home" preferences as one comma separated line, so a
 * bad entry can only ever cost one tile. CarPlay is not in the list: it always has the big tile.
 */
final class HomeTiles {
    private HomeTiles() {}

    static final int MAX = 9;
    private static final String KEY = "tiles";
    static final String DEFAULT =
            "app:com.google.android.apps.maps,app:com.syu.bt,app:com.syu.radio,app:com.google.android.youtube,act:lipsync";

    /** id, label, short text drawn in the tile's circle. */
    static final String[][] ACTIONS = {
            {"controls", "Controls", "\u2261"},
            {"carplay", "Restart CarPlay", "CP"},
            {"playpause", "Play / Pause", "\u25B6"},
            {"next", "Next track", "\u25B6\u25B6"},
            {"prev", "Previous track", "\u25C0\u25C0"},
            {"mute", "Mute", "M"},
            {"wifi", "Wi-Fi on / off", "Wi"},
            {"eq", "Equalizer", "EQ"},
            {"lipsync", "Lip sync / Equalizer", "LS"},
            {"trips", "Trips", "mi"},
            {"check", "Check for updates", "Up"},
            {"apps", "All apps", "\u2026"},
    };

    static List<String> load(Context c) {
        String s = HomeSetup.prefs(c).getString(KEY, null);
        if (s == null) {
            // First run of this version: carry over a list set remotely for the old layout.
            String old = null;
            try { old = android.provider.Settings.Global.getString(c.getContentResolver(), "bubbie_home_apps"); } catch (Exception ignored) { }
            if (old != null && !old.trim().isEmpty()) {
                StringBuilder b = new StringBuilder();
                for (String p : old.split(",")) {
                    p = p.trim();
                    if (p.isEmpty() || CarPlayRecovery.CARLINK.equals(p)) continue;
                    if (b.length() > 0) b.append(',');
                    b.append("app:").append(p);
                }
                s = b.toString();
            } else {
                s = DEFAULT;
            }
        }
        // 0.13.0: Woody asked for the lip sync switch on the home screen. Added once to a saved
        // list that has room; he can remove it like any tile and it stays removed.
        if (!HomeSetup.prefs(c).getBoolean("lipsyncOffered", false)) {
            HomeSetup.prefs(c).edit().putBoolean("lipsyncOffered", true).commit();
            if (!s.contains("act:lipsync") && s.split(",").length < MAX) {
                s = s.isEmpty() ? "act:lipsync" : s + ",act:lipsync";
                HomeSetup.prefs(c).edit().putString(KEY, s).commit();
            }
        }
        List<String> out = new ArrayList<>();
        for (String e : s.split(",")) {
            e = e.trim();
            if ((e.startsWith("app:") || e.startsWith("act:")) && e.length() > 4 && !out.contains(e)) out.add(e);
            if (out.size() >= MAX) break;
        }
        return out;
    }

    static void save(Context c, List<String> tiles) {
        StringBuilder b = new StringBuilder();
        for (String e : tiles) {
            if (b.length() > 0) b.append(',');
            b.append(e);
        }
        HomeSetup.prefs(c).edit().putString(KEY, b.toString()).commit();
    }

    static void reset(Context c) {
        HomeSetup.prefs(c).edit().putString(KEY, DEFAULT).commit();
    }

    private static String[] action(String entry) {
        if (!entry.startsWith("act:")) return null;
        String id = entry.substring(4);
        for (String[] a : ACTIONS) if (a[0].equals(id)) return a;
        return null;
    }

    /** False for an app that is not installed (the tile is then skipped, not deleted). */
    static boolean usable(Context c, String entry) {
        if (entry.startsWith("act:")) return action(entry) != null;
        return c.getPackageManager().getLaunchIntentForPackage(entry.substring(4)) != null;
    }

    static String label(Context c, String entry) {
        String[] a = action(entry);
        if (a != null) return a[1];
        String pkg = entry.substring(4);
        if ("com.syu.bt".equals(pkg)) return "Phone";
        if ("com.syu.radio".equals(pkg)) return "Radio";
        try {
            PackageManager pm = c.getPackageManager();
            return String.valueOf(pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)));
        } catch (Exception e) {
            return pkg;
        }
    }

    /** The app's icon, or null for a quick action (which shows {@link #glyph} instead). */
    static Drawable icon(Context c, String entry) {
        if (!entry.startsWith("app:")) return null;
        try { return c.getPackageManager().getApplicationIcon(entry.substring(4)); } catch (Exception e) { return null; }
    }

    static String glyph(String entry) {
        String[] a = action(entry);
        return a == null ? "?" : a[2];
    }

    static void run(Activity a, String entry) {
        try {
            // The Radio tile opens the seller's radio: on the truck (17 Dec 2026) our own screen did
            // not drive the tuner. Ours stays reachable from Settings until a truck test passes.
            if (entry.startsWith("app:")) {
                BackVeto.allow();   // a launch asked for by us or the driver
                Intent i = a.getPackageManager().getLaunchIntentForPackage(entry.substring(4));
                if (i != null) a.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                else say(a, "That app is not installed");
                return;
            }
            switch (entry.substring(4)) {
                case "controls":
                    a.startActivity(new Intent(a, ControlCenterActivity.class));
                    a.overridePendingTransition(0, 0);
                    break;
                case "carplay":
                    a.startActivity(new Intent(a, ControlCenterActivity.class).putExtra("run", "carplay"));
                    break;
                case "playpause": media(a, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE); say(a, "Play / Pause sent"); break;
                case "next": media(a, KeyEvent.KEYCODE_MEDIA_NEXT); say(a, "Next track sent"); break;
                case "prev": media(a, KeyEvent.KEYCODE_MEDIA_PREVIOUS); say(a, "Previous track sent"); break;
                case "mute": {
                    AudioManager am = (AudioManager) a.getSystemService(Context.AUDIO_SERVICE);
                    boolean muted = am.isStreamMute(AudioManager.STREAM_MUSIC);
                    am.adjustStreamVolume(AudioManager.STREAM_MUSIC,
                            muted ? AudioManager.ADJUST_UNMUTE : AudioManager.ADJUST_MUTE, 0);
                    say(a, muted ? "Sound on" : "Muted");
                    break;
                }
                case "wifi": {
                    WifiManager w = (WifiManager) a.getApplicationContext().getSystemService(Context.WIFI_SERVICE);
                    boolean on = w.isWifiEnabled();
                    w.setWifiEnabled(!on);
                    say(a, on ? "Wi-Fi off for this drive. It comes back on at the next start." : "Wi-Fi on");
                    break;
                }
                case "eq": openEqualizer(a); break;
                case "lipsync": say(a, toggleLipSync(a)); break;
                case "trips": a.startActivity(new Intent(a, TripsActivity.class)); break;
                case "check": a.startActivity(new Intent(a, UpdatesActivity.class).putExtra("checkNow", true)); break;
                case "apps": a.startActivity(new Intent(a, AppsActivity.class)); break;
                default: say(a, "Unknown action");
            }
        } catch (Exception e) {
            say(a, "Could not do that: " + e.getMessage());
        }
    }

    /**
     * One tap between the two sound modes found on the truck (17 Dec 2026): sound effect on =
     * equalizer and bass, sound a little behind the picture; off = picture and sound closer
     * together, no equalizer. Returns the line to show.
     */
    static String toggleLipSync(Context c) {
        boolean eqOn = Equalizer.processingOn();
        String err = Equalizer.setProcessing(c, !eqOn);
        if (err != null) return err;
        return eqOn ? "Lip sync mode: sound closer to the picture, equalizer off"
                : "Equalizer mode: equalizer and bass on";
    }

    /** Short state for buttons: which of the two sound modes is on. */
    static String lipSyncState() {
        return Equalizer.processingOn() ? "Equalizer on" : "Lip sync on";
    }

    /** Our own equalizer when this build has one, else the seller's. */
    static void openEqualizer(Activity a) {
        try {
            a.startActivity(new Intent(a, Class.forName("com.woody.trucktools.EqActivity")));
            return;
        } catch (Throwable ignored) {
        }
        Intent i = a.getPackageManager().getLaunchIntentForPackage("com.syu.eq");
        if (i != null) a.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        else say(a, "No equalizer on this unit");
    }

    private static void media(Context c, int code) {
        AudioManager am = (AudioManager) c.getSystemService(Context.AUDIO_SERVICE);
        long t = SystemClock.uptimeMillis();
        am.dispatchMediaKeyEvent(new KeyEvent(t, t, KeyEvent.ACTION_DOWN, code, 0));
        am.dispatchMediaKeyEvent(new KeyEvent(t, t, KeyEvent.ACTION_UP, code, 0));
    }

    private static void say(Context c, String s) {
        Toast.makeText(c, s, Toast.LENGTH_SHORT).show();
    }
}
