package com.woody.trucktools;

import android.app.Activity;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.view.Gravity;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Our own FM / AM radio screen. It drives the tuner through the seller's core service, with the
 * codes read from the seller's radio app (16 Dec 2026, not yet run on the truck):
 *
 *   main module 0, cmd 0 [1]   make radio the sound source (cmd 0 [0] lets go of it)
 *   radio module 1, 3 / 4 step up / down; 5 / 6 seek up / down;
 *                   cmd 13 [1, f] (the value 1 matters: 3 is dropped on one of the unit's paths);
 *                   cmd 11 [-3] go to FM, [-2] go to AM (bands report as 65536..65538 for
 *                   FM1..3 and 0, 1 for AM1..2); cmd 12 [area] 0 = USA
 *   updates: 0 band, 1 frequency, 2 area, 21 stereo, 22 seek state, 26 station name
 *
 * Presets are kept by us (six per band), not in the seller's list, so nothing of the seller's is
 * overwritten. The radio keeps playing when this screen is left; "Stop radio" lets go of the
 * sound source. "Use the seller's radio" opens the original screen.
 */
public class RadioActivity extends Activity {
    static final int MAIN = 0, RADIO = 1;
    static final int C_APP_ID = 0, APP_RADIO = 1, APP_NONE = 0;
    static final int C_STEP_UP = 3, C_STEP_DOWN = 4, C_SEEK_UP = 5, C_SEEK_DOWN = 6;
    static final int C_BAND = 11, C_AREA = 12, C_FREQ = 13, FREQ_DIRECT = 1;
    static final int U_BAND = 0, U_FREQ = 1, U_AREA = 2, U_STEREO = 21, U_SEEK = 22, U_NAME = 26;
    static final int BAND_FM1 = 65536, BAND_AM1 = 0, GO_FM = -3, GO_AM = -2, AREA_USA = 0;
    static final String SELLER = "com.syu.radio";
    private static final int PRESETS = 6;

    private Toolkit toolkit;
    private final List<Toolkit.Registration> regs = new ArrayList<>();
    private int freq = -1, band = -1, area = -1, seek = 0, stereo = 0;
    private String name = "";
    private TextView big, sub, state, fmPill, amPill, areaLink;
    private final TextView[] presetTiles = new TextView[PRESETS];

    /** True for an FM frequency as the unit counts it (10 kHz units, 87.5 MHz = 8750). */
    static boolean isFm(int f) {
        return f >= 6400;
    }

    /** "101.1" for FM, "1070" for AM. */
    static String label(int f) {
        if (f <= 0) return "—";
        if (isFm(f)) {
            return f % 10 == 0 ? String.format(Locale.US, "%.1f", f / 100.0)
                    : String.format(Locale.US, "%.2f", f / 100.0);
        }
        return String.valueOf(f);
    }

    static String areaName(int a) {
        switch (a) {
            case 0: return "USA";
            case 1: return "Latin America";
            case 2: return "Europe";
            case 3: return "Eastern Europe";
            case 4: return "Japan";
            default: return "unknown";
        }
    }

    private SharedPreferences prefs() {
        return getSharedPreferences("radio", MODE_PRIVATE);
    }

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        LinearLayout root = Ui.column(this);
        root.setBackgroundColor(Ui.BG);
        int pad = Ui.dp(this, 20);
        root.setPadding(pad, pad, pad, pad);

        LinearLayout top = Ui.row(this);
        LinearLayout left = Ui.column(this);
        big = Ui.text(this, "—", 64, Ui.TEXT, true);
        left.addView(big);
        sub = Ui.text(this, "", 20, Ui.MUTED, false);
        left.addView(sub);
        top.addView(left, Ui.weight(1));
        LinearLayout bands = Ui.column(this);
        fmPill = pill("FM", 20, () -> band(true));
        amPill = pill("AM", 20, () -> band(false));
        bands.addView(fmPill, sized(120, 56, 0, 8));
        bands.addView(amPill, sized(120, 56, 0, 0));
        top.addView(bands);
        root.addView(top);

        state = Ui.text(this, "", 16, Ui.WARN, false);
        state.setPadding(0, Ui.dp(this, 4), 0, Ui.dp(this, 8));
        root.addView(state);

        LinearLayout tune = Ui.row(this);
        tune.addView(pill("⏮ Seek", 22, () -> send(C_SEEK_DOWN)), weighted(1.3f, 10));
        tune.addView(pill("−", 28, () -> send(C_STEP_DOWN)), weighted(1f, 10));
        tune.addView(pill("+", 28, () -> send(C_STEP_UP)), weighted(1f, 10));
        tune.addView(pill("Seek ⏭", 22, () -> send(C_SEEK_UP)), weighted(1.3f, 0));
        root.addView(tune);

        LinearLayout ph = Ui.row(this);
        ph.setPadding(0, Ui.dp(this, 14), 0, Ui.dp(this, 6));
        ph.addView(Ui.text(this, "Stations: tap to play, hold to save the one playing", 15, Ui.MUTED, false));
        root.addView(ph);
        LinearLayout pr = Ui.row(this);
        for (int i = 0; i < PRESETS; i++) {
            final int n = i;
            TextView t = pill("", 22, () -> playPreset(n));
            t.setOnLongClickListener(v -> { savePreset(n); return true; });
            pr.addView(t, weighted(1f, i < PRESETS - 1 ? 10 : 0));
            presetTiles[i] = t;
        }
        root.addView(pr);

        LinearLayout foot = Ui.row(this);
        foot.setPadding(0, Ui.dp(this, 18), 0, 0);
        TextView stop = link("Stop radio", () -> {
            if (toolkit != null) toolkit.cmd(MAIN, C_APP_ID, APP_NONE);
            finish();
        });
        foot.addView(stop);
        areaLink = link("", this::toggleArea);
        foot.addView(areaLink);
        foot.addView(link("Use the seller's radio", () -> {
            Intent i = getPackageManager().getLaunchIntentForPackage(SELLER);
            if (i == null) {
                toast("The seller's radio is not on this unit.");
                return;
            }
            startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            finish();
        }));
        root.addView(foot);

        setContentView(root);
        show();
    }

    @Override
    protected void onStart() {
        super.onStart();
        toolkit = new Toolkit(this);
        toolkit.setConnectionListener(connected -> {
            if (connected) toolkit.cmd(MAIN, C_APP_ID, APP_RADIO);   // radio becomes the sound source
            runOnUiThread(this::show);
        });
        if (!toolkit.bind()) {
            state.setText("The unit's core service is not here, so the radio cannot be reached.");
            return;
        }
        int[] codes = {U_BAND, U_FREQ, U_AREA, U_STEREO, U_SEEK, U_NAME};
        for (int code : codes) regs.add(toolkit.register(RADIO, code, listener));
    }

    @Override
    protected void onStop() {
        super.onStop();
        // The radio keeps playing: the sound source is only given up by "Stop radio".
        if (toolkit != null) {
            for (Toolkit.Registration r : regs) toolkit.unregister(r);
            regs.clear();
            toolkit.unbind();
            toolkit = null;
        }
    }

    private final Toolkit.FullListener listener = new Toolkit.FullListener() {
        @Override public void onUpdate(int module, int code, int[] ints) {
            onUpdateFull(module, code, ints, null, null);
        }

        @Override public void onUpdateFull(int module, int code, int[] ints, float[] flts, String[] strs) {
            final int v = ints != null && ints.length > 0 ? ints[0] : -1;
            final String s = strs != null && strs.length > 0 && strs[0] != null ? strs[0].trim() : null;
            runOnUiThread(() -> {
                switch (code) {
                    case U_FREQ: if (v > 0) { if (v != freq) name = ""; freq = v; } break;
                    case U_BAND: band = v; break;
                    case U_AREA: area = v; break;
                    case U_STEREO: stereo = v; break;
                    case U_SEEK: seek = v; break;
                    case U_NAME: if (s != null) name = s; break;
                    default: return;
                }
                show();
            });
        }
    };

    private boolean fmNow() {
        if (freq > 0) return isFm(freq);
        return band < 0 || band >= BAND_FM1;   // FM1..3 are 65536..65538, AM1..2 are 0 and 1
    }

    private void send(int code) {
        if (toolkit == null || !toolkit.isConnected()) {
            toast("The radio is not answering yet.");
            return;
        }
        toolkit.cmd(MAIN, C_APP_ID, APP_RADIO);
        toolkit.cmd(RADIO, code);
    }

    /**
     * Goes to FM or AM. Sent only when the tuner is on the other kind: one of the unit's two
     * radio paths treats every band command as "next band", whatever value comes with it.
     */
    private void band(boolean fm) {
        if (toolkit == null || !toolkit.isConnected()) return;
        toolkit.cmd(MAIN, C_APP_ID, APP_RADIO);
        if (band >= 0 && fm == fmNow()) return;
        toolkit.cmd(RADIO, C_BAND, fm ? GO_FM : GO_AM);
    }

    private void tune(final int f) {
        if (toolkit == null || !toolkit.isConnected()) return;
        toolkit.cmd(MAIN, C_APP_ID, APP_RADIO);
        if (isFm(f) != fmNow()) {
            toolkit.cmd(RADIO, C_BAND, isFm(f) ? GO_FM : GO_AM);
            big.postDelayed(() -> { if (toolkit != null) toolkit.cmd(RADIO, C_FREQ, FREQ_DIRECT, f); }, 500);
            return;
        }
        toolkit.cmd(RADIO, C_FREQ, FREQ_DIRECT, f);
    }

    private String key(int n) {
        return (fmNow() ? "fm" : "am") + n;
    }

    private void playPreset(int n) {
        int f = prefs().getInt(key(n), 0);
        if (f <= 0) {
            toast("Empty. Hold to save the station that is playing.");
            return;
        }
        tune(f);
    }

    private void savePreset(int n) {
        if (freq <= 0) return;
        prefs().edit().putInt(key(n), freq).apply();
        toast("Saved " + label(freq) + (fmNow() ? " FM" : " AM"));
        show();
    }

    /** Switches the tuner's station grid to the USA and back to what the unit had. */
    private void toggleArea() {
        if (toolkit == null || !toolkit.isConnected() || area < 0) {
            toast("The radio has not reported its region yet.");
            return;
        }
        SharedPreferences p = prefs();
        if (area != AREA_USA) {
            p.edit().putInt("areaBefore", area).apply();
            toolkit.cmd(RADIO, C_AREA, AREA_USA);
            toast("Switching to US stations. \"Region back\" undoes it.");
        } else if (p.contains("areaBefore")) {
            toolkit.cmd(RADIO, C_AREA, p.getInt("areaBefore", area));
            p.edit().remove("areaBefore").apply();
        }
    }

    private void show() {
        boolean fm = fmNow();
        big.setText(freq > 0 ? label(freq) + (fm ? " FM" : " AM") : "—");
        sub.setText(name.isEmpty() ? (fm ? "MHz" : "kHz") : name);
        String st = toolkit == null || !toolkit.isConnected() ? "Connecting to the radio…"
                : seek != 0 ? "Seeking…" : (fm && stereo == 1 ? "Stereo" : "");
        state.setText(st);
        mark(fmPill, fm);
        mark(amPill, !fm);
        for (int i = 0; i < PRESETS; i++) {
            int f = prefs().getInt(key(i), 0);
            presetTiles[i].setText(f > 0 ? label(f) : "+");
            mark(presetTiles[i], f > 0 && f == freq);
        }
        if (area < 0) areaLink.setText("");
        else if (area != AREA_USA) areaLink.setText("Use US stations (now: " + areaName(area) + ")");
        else areaLink.setText(prefs().contains("areaBefore")
                    ? "Region back to " + areaName(prefs().getInt("areaBefore", 0)) : "Region: USA");
    }

    // ---- look ------------------------------------------------------------------------------

    private TextView pill(String label, float sp, Runnable tap) {
        TextView t = Ui.text(this, label, sp, Ui.TEXT, true);
        t.setGravity(Gravity.CENTER);
        t.setMinHeight(Ui.dp(this, 68));
        mark(t, false);
        t.setOnClickListener(v -> tap.run());
        return t;
    }

    private void mark(TextView t, boolean on) {
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(Ui.dp(this, 14));
        bg.setColor(on ? Ui.ACCENT : Ui.CARD);
        t.setBackground(bg);
        t.setTextColor(on ? 0xFF000000 : Ui.TEXT);
    }

    private TextView link(String label, Runnable tap) {
        TextView t = Ui.text(this, label, 16, Ui.MUTED, false);
        int p = Ui.dp(this, 12);
        t.setPadding(0, p, Ui.dp(this, 36), p);
        t.setOnClickListener(v -> tap.run());
        return t;
    }

    private LinearLayout.LayoutParams weighted(float w, int gapDp) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, w);
        lp.rightMargin = Ui.dp(this, gapDp);
        return lp;
    }

    private LinearLayout.LayoutParams sized(int wDp, int hDp, int gapRight, int gapBottom) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(Ui.dp(this, wDp), Ui.dp(this, hDp));
        lp.rightMargin = Ui.dp(this, gapRight);
        lp.bottomMargin = Ui.dp(this, gapBottom);
        return lp;
    }

    private void toast(String s) {
        Toast.makeText(this, s, Toast.LENGTH_LONG).show();
    }
}
