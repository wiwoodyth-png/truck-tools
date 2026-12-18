package com.woody.trucktools;

import android.app.Activity;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.os.Handler;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

/** Equalizer in the Bubbie Truck look: five presets, Bass / Mid / Treble, and Reset. */
public class EqActivity extends Activity {
    private final Handler main = new Handler();
    private int preset, bass, mid, treble;
    private TextView[] presetPills;
    private ThickSlider bassS, midS, trebleS;
    private TextView bassT, midT, trebleT, status;
    private Curve curve;
    private final Runnable apply = () -> {
        final Context app = getApplicationContext();
        final int p = preset, b = bass, m = mid, t = treble;
        new Thread(() -> {
            final String problem = Equalizer.set(app, p, b, m, t);
            main.post(() -> status.setText(problem != null ? problem : "Applied."));
        }, "eq-apply").start();
    };

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        preset = Equalizer.preset(this);
        bass = Equalizer.bass(this);
        mid = Equalizer.mid(this);
        treble = Equalizer.treble(this);

        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(Ui.BG);
        LinearLayout root = Ui.column(this);
        int pad = Ui.dp(this, 20);
        root.setPadding(pad, pad, pad, pad);
        scroll.addView(root);

        LinearLayout head = Ui.row(this);
        head.addView(Ui.text(this, "Equalizer", 26, Ui.TEXT, true), Ui.weight(1));
        status = Ui.text(this, "", 15, Ui.MUTED, false);
        head.addView(status);
        root.addView(head);

        LinearLayout pr = Ui.row(this);
        pr.setPadding(0, Ui.dp(this, 14), 0, Ui.dp(this, 14));
        presetPills = new TextView[Equalizer.PRESET_NAMES.length];
        for (int i = 0; i < presetPills.length; i++) {
            final int which = i;
            TextView t = Ui.text(this, Equalizer.PRESET_NAMES[i], 15, Ui.TEXT, true);
            t.setGravity(Gravity.CENTER);
            t.setMinHeight(Ui.dp(this, 56));
            t.setOnClickListener(v -> choose(which));
            LinearLayout.LayoutParams lp = Ui.weight(1);
            if (i > 0) lp.leftMargin = Ui.dp(this, 6);
            pr.addView(t, lp);
            presetPills[i] = t;
        }
        root.addView(pr);

        LinearLayout body = Ui.row(this);
        LinearLayout left = Ui.card(this);
        left.addView(Ui.text(this, "Your own trim, on top of the preset. A preset sets these back to 0.", 14, Ui.MUTED, false));
        bassT = Ui.text(this, "", 17, Ui.TEXT, false);
        midT = Ui.text(this, "", 17, Ui.TEXT, false);
        trebleT = Ui.text(this, "", 17, Ui.TEXT, false);
        bassS = slider(left, bassT, bass, v -> { bass = v; changed(); });
        midS = slider(left, midT, mid, v -> { mid = v; changed(); });
        trebleS = slider(left, trebleT, treble, v -> { treble = v; changed(); });
        LinearLayout.LayoutParams ll = Ui.weight(3);
        ll.rightMargin = Ui.dp(this, 12);
        body.addView(left, ll);

        LinearLayout right = Ui.card(this);
        right.addView(Ui.text(this, "Low to high", 14, Ui.MUTED, false));
        curve = new Curve(this);
        right.addView(curve, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(this, 190)));
        right.addView(Ui.button(this, "Reset to the truck's own setting", v -> {
            status.setText("Resetting…");
            final Context app = getApplicationContext();
            new Thread(() -> {
                final String problem = Equalizer.reset(app);
                main.post(() -> {
                    preset = Equalizer.preset(app);
                    bass = mid = treble = 0;
                    bassS.set(Equalizer.SLIDER);
                    midS.set(Equalizer.SLIDER);
                    trebleS.set(Equalizer.SLIDER);
                    show();
                    status.setText(problem != null ? problem : "Back to the truck's own setting.");
                });
            }, "eq-reset").start();
        }));
        body.addView(right, Ui.weight(2));
        root.addView(body);

        // Lip-sync test
        LinearLayout lip = Ui.card(this);
        lip.addView(Ui.title(this, "Lip-sync test"));
        final TextView lipLine = Ui.text(this, "", 15, Ui.MUTED, false);
        lip.addView(lipLine);
        LinearLayout lr = Ui.row(this);
        lr.setPadding(0, Ui.dp(this, 12), 0, 0);
        final android.widget.Button lipButton = Ui.button(this, "", null);
        lr.addView(lipButton);
        lip.addView(lr);
        root.addView(lip);
        final Runnable showLip = () -> {
            boolean on = Equalizer.processingOn();
            lipLine.setText(on
                    ? "Sound processing is on (normal). To test: switch it off, play a video in CarPlay "
                        + "and watch a person talk. If lips and voice line up better, the processing is "
                        + "the cause of the delay."
                    : "Sound processing is OFF for the test. The equalizer does nothing while it is off "
                        + "and music sounds flatter. Switch it back on when you have looked.");
            lipButton.setText(on ? "Sound processing off (lip-sync test)" : "Sound processing back on");
        };
        showLip.run();
        lipButton.setOnClickListener(v -> {
            final Context app = getApplicationContext();
            final boolean to = !Equalizer.processingOn();
            lipButton.setEnabled(false);
            new Thread(() -> {
                final String problem = Equalizer.setProcessing(app, to);
                main.post(() -> {
                    lipButton.setEnabled(true);
                    showLip.run();
                    status.setText(problem != null ? problem : (to ? "Processing on." : "Processing off."));
                });
            }, "eq-processing").start();
        });

        setContentView(scroll);
        show();
    }

    private interface IntSink { void put(int v); }

    private ThickSlider slider(LinearLayout into, TextView label, int value, IntSink sink) {
        label.setPadding(0, Ui.dp(this, 6), 0, Ui.dp(this, 6));
        into.addView(label);
        ThickSlider s = new ThickSlider(this, 2 * Equalizer.SLIDER, value + Equalizer.SLIDER,
                v -> sink.put(v - Equalizer.SLIDER));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(this, 52));
        lp.bottomMargin = Ui.dp(this, 10);
        into.addView(s, lp);
        return s;
    }

    private void choose(int which) {
        preset = which;
        bass = mid = treble = 0;
        bassS.set(Equalizer.SLIDER);
        midS.set(Equalizer.SLIDER);
        trebleS.set(Equalizer.SLIDER);
        changed();
    }

    /** Redraws at once and applies a moment later, so dragging does not flood the unit. */
    private void changed() {
        show();
        status.setText("");
        main.removeCallbacks(apply);
        main.postDelayed(apply, 300);
    }

    private void show() {
        bassT.setText("Bass  " + signed(bass));
        midT.setText("Mid  " + signed(mid));
        trebleT.setText("Treble  " + signed(treble));
        for (int i = 0; i < presetPills.length; i++) {
            GradientDrawable bg = new GradientDrawable();
            bg.setCornerRadius(Ui.dp(this, 12));
            bg.setColor(i == preset ? Ui.ACCENT : Ui.CARD);
            presetPills[i].setBackground(bg);
            presetPills[i].setTextColor(i == preset ? 0xFF000000 : Ui.TEXT);
        }
        curve.bands = Equalizer.curve(this, preset, bass, mid, treble);
        curve.invalidate();
    }

    private static String signed(int v) {
        return v > 0 ? "+" + v : String.valueOf(v);
    }

    /** Fifteen bars around a centre line. */
    private static final class Curve extends View {
        float[] bands = new float[Equalizer.BANDS];
        private final Paint bar = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint line = new Paint();

        Curve(Context c) {
            super(c);
            bar.setColor(Ui.ACCENT);
            line.setColor(Ui.MUTED);
        }

        @Override
        protected void onDraw(Canvas c) {
            float w = getWidth() / (float) bands.length, midY = getHeight() / 2f;
            float unit = (getHeight() / 2f - 4) / Equalizer.LIMIT;
            c.drawRect(0, midY - 1, getWidth(), midY + 1, line);
            for (int i = 0; i < bands.length; i++) {
                float h = bands[i] * unit;
                float l = i * w + w * 0.18f, r = (i + 1) * w - w * 0.18f;
                if (h >= 0) c.drawRect(l, midY - Math.max(h, 2), r, midY, bar);
                else c.drawRect(l, midY, r, midY - h, bar);
            }
        }
    }
}
