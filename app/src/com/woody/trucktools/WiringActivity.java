package com.woody.trucktools;

import android.app.Activity;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

/**
 * Wheel wiring check: for the day the dash is open.
 *
 * Shows the six raw wheel inputs live, the lights state, and one plain line that says whether
 * the inputs are steady or noisy. A good wheel circuit gives values that sit still with hands
 * off, jump to one fixed value per button, and do not care about the headlights. On this truck
 * (17 Dec 2026) the inputs went noisy with the lights on, which points to the wheel ground
 * (SWG, pin 6 of the Toyota 20-pin plug) not reaching the unit.
 *
 * Without test mode the values are read with the steer module's get(1, [input]) and the wheel
 * buttons keep working; the MCU may send fresh values only in detect mode, so the screen offers
 * "Test mode", which switches detect mode on (wheel buttons pause) and always off again on
 * leaving. Read-only: nothing is learned, saved or wiped.
 */
public class WiringActivity extends Activity {

    private static final int CH = Fyt.STEER_CHANNELS;
    private static final int WINDOW = 50;          // samples, 5 seconds
    private static final int STEADY = 3;           // swing within 5 s that still counts as steady
    private static final int LIGHT_SHIFT = 6;      // resting value change with the lights

    private final Handler main = new Handler(Looper.getMainLooper());
    private Toolkit toolkit;
    private volatile boolean running, detect;
    private volatile int lamp = -1;
    private final int[][] ring = new int[CH][WINDOW];
    private int ringN;
    // Resting value (most common in the window) per input, by lights state 0 and 1.
    private final int[][] rest = new int[2][CH];
    private final boolean[] restSeen = new boolean[2];
    private boolean everMoved;

    private final TextView[] value = new TextView[CH], range = new TextView[CH];
    private TextView lights, verdict, hint;
    private Button mode;
    private Thread.UncaughtExceptionHandler previousHandler;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        setContentView(build());
        toolkit = new Toolkit(this);
        toolkit.register(Toolkit.MODULE_MAIN, Fyt.MAIN_U_LAMPLET, (m, code, ints) -> {
            lamp = ints != null && ints.length > 0 ? ints[0] : -1;
        });
        toolkit.bind();
        // A crash must never leave the wheel in detect mode.
        previousHandler = Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler((th, ex) -> {
            detect(false);
            if (previousHandler != null) previousHandler.uncaughtException(th, ex);
        });
    }

    @Override
    protected void onResume() {
        super.onResume();
        running = true;
        new Thread(this::poll, "wiring-poll").start();
    }

    @Override
    protected void onPause() {
        running = false;
        detect(false);
        showMode();
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        detect(false);
        Thread.setDefaultUncaughtExceptionHandler(previousHandler);
        toolkit.unbind();
        super.onDestroy();
    }

    private void detect(boolean on) {
        if (detect == on) return;
        detect = on;
        if (toolkit != null) toolkit.cmd(Toolkit.MODULE_STEER, Fyt.STEER_C_DETECT, on ? 1 : 0);
    }

    /** Reads the six inputs ten times a second, off the main thread. */
    private void poll() {
        while (running) {
            final int[] v = new int[CH];
            boolean any = false;
            for (int i = 0; i < CH; i++) {
                int[] r = toolkit.get(Toolkit.MODULE_STEER, Fyt.STEER_G_INPUT, i);
                v[i] = r != null && r.length > 0 ? r[0] : -1;
                if (v[i] >= 0) any = true;
            }
            final boolean got = any;
            main.post(() -> { if (running) show(v, got); });
            try {
                Thread.sleep(100);
            } catch (InterruptedException e) {
                return;
            }
        }
    }

    // ---- judging ---------------------------------------------------------------------------

    private void show(int[] v, boolean got) {
        lights.setText(lamp == 1 ? "Headlights: ON" : lamp == 0 ? "Headlights: off" : "Headlights: unknown");
        lights.setTextColor(lamp == 1 ? Ui.WARN : Ui.TEXT);
        if (!got) {
            verdict.setTextColor(Ui.WARN);
            verdict.setText(toolkit.isConnected() ? "The unit gives no wheel readings."
                    : "The unit's core service is not answering yet.");
            return;
        }
        int slot = ringN % WINDOW;
        for (int i = 0; i < CH; i++) ring[i][slot] = v[i];
        ringN++;
        int n = Math.min(ringN, WINDOW);
        int worst = -1, worstSwing = 0, worstLo = 0, worstHi = 0;
        int[] common = new int[CH];
        for (int i = 0; i < CH; i++) {
            int lo = 255, hi = 0;
            int[] count = new int[256];
            for (int k = 0; k < n; k++) {
                int x = Math.max(0, Math.min(255, ring[i][k]));
                lo = Math.min(lo, x);
                hi = Math.max(hi, x);
                count[x]++;
            }
            int best = 0;
            for (int x = 1; x < 256; x++) if (count[x] > count[best]) best = x;
            common[i] = best;
            value[i].setText(String.valueOf(v[i]));
            range[i].setText(lo == hi ? "still" : lo + " to " + hi);
            range[i].setTextColor(hi - lo > STEADY ? Ui.WARN : Ui.MUTED);
            if (hi - lo > worstSwing) { worstSwing = hi - lo; worst = i; worstLo = lo; worstHi = hi; }
        }
        if (worstSwing > 0) everMoved = true;
        if (n == WINDOW && worstSwing <= STEADY && (lamp == 0 || lamp == 1)) {
            System.arraycopy(common, 0, rest[lamp], 0, CH);
            restSeen[lamp] = true;
        }
        // The lights test: resting values with lights off against lights on.
        int shiftCh = -1, shift = 0;
        if (restSeen[0] && restSeen[1]) {
            for (int i = 0; i < CH; i++) {
                int d = Math.abs(rest[0][i] - rest[1][i]);
                if (d > shift) { shift = d; shiftCh = i; }
            }
        }
        StringBuilder s = new StringBuilder();
        int color;
        if (!everMoved) {
            // A value that never changes may be an old one: do not call that steady or good.
            color = Ui.MUTED;
            s.append("Not proven live yet: hold any wheel button once. ").append(detect
                    ? "If no number changes even now, that button does not reach the unit at all."
                    : "If no number changes, tap Test mode and try again.");
            verdict.setTextColor(color);
            verdict.setText(s);
            hint.setText(detect ? "Test mode is on: the wheel buttons do nothing until you leave this screen or tap the button."
                    : "The wheel buttons keep working while this screen is open.");
            return;
        }
        if (worstSwing > STEADY) {
            color = Ui.WARN;
            s.append("Moving: input ").append(worst + 1).append(" went from ").append(worstLo).append(" to ")
                    .append(worstHi).append(" in the last 5 seconds. With hands off the buttons that is noise")
                    .append(lamp == 1 ? ", and the lights are on: suspect the wheel ground wire." : ".");
        } else if (n < WINDOW) {
            color = Ui.MUTED;
            s.append("Watching. Keep your hands off the wheel buttons for 5 seconds.");
        } else {
            color = Ui.GOOD;
            s.append("Steady: no input moved more than ").append(STEADY).append(" in the last 5 seconds.");
        }
        if (shift >= LIGHT_SHIFT) {
            color = Ui.WARN;
            s.append("\nThe lights shift input ").append(shiftCh + 1).append(": it rests at ").append(rest[0][shiftCh])
                    .append(" with lights off and ").append(rest[1][shiftCh])
                    .append(" with lights on. A good circuit does not care about the lights: wheel ground.");
        } else if (restSeen[0] && restSeen[1]) {
            s.append("\nLights on and off give the same resting values. Good.");
        } else {
            s.append("\nSwitch the headlights on and off once (5 seconds each) for the lights test.");
        }
        verdict.setTextColor(color);
        verdict.setText(s);
        hint.setText(detect ? "Test mode is on: the wheel buttons do nothing until you leave this screen or tap the button."
                : "The wheel buttons keep working while this screen is open.");
    }

    // ---- screen ----------------------------------------------------------------------------

    private void showMode() {
        if (mode != null) mode.setText(detect ? "Test mode: ON (tap to switch off)" : "Test mode: off (tap to switch on)");
    }

    private View build() {
        LinearLayout root = Ui.column(this);
        int p = Ui.dp(this, 20);
        root.setPadding(p, p, p, p);
        root.setBackgroundColor(Ui.BG);
        root.addView(Ui.title(this, "Wheel wiring check"));

        LinearLayout card = Ui.card(this);
        LinearLayout row = Ui.row(this);
        for (int i = 0; i < CH; i++) {
            LinearLayout cell = Ui.column(this);
            cell.setGravity(Gravity.CENTER_HORIZONTAL);
            cell.addView(Ui.text(this, "Input " + (i + 1), 15, Ui.MUTED, false));
            value[i] = Ui.text(this, "—", 40, Ui.TEXT, true);
            range[i] = Ui.text(this, "", 15, Ui.MUTED, false);
            cell.addView(value[i]);
            cell.addView(range[i]);
            row.addView(cell, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        }
        card.addView(row);
        root.addView(card);

        LinearLayout card2 = Ui.card(this);
        lights = Ui.text(this, "Headlights: unknown", 20, Ui.TEXT, true);
        verdict = Ui.text(this, "Watching.", 20, Ui.MUTED, false);
        verdict.setPadding(0, Ui.dp(this, 8), 0, Ui.dp(this, 8));
        hint = Ui.text(this, "", 15, Ui.MUTED, false);
        card2.addView(lights);
        card2.addView(verdict);
        card2.addView(hint);
        root.addView(card2);

        mode = Ui.button(this, "", v -> {
            detect(!detect);
            ringN = 0;
                showMode();
        });
        showMode();
        root.addView(mode);

        TextView how = Ui.text(this, "How to use it with the dash open: values are 0 to 255. Hands off, every input "
                + "should sit still. Hold one wheel button: one input should drop to a fixed value and stay there. "
                + "Then switch the headlights on: nothing should change. If the values wander or move with the "
                + "lights, check the wheel ground (SWG, pin 6 of the 20-pin Toyota plug) to the unit's key ground.",
                15, Ui.MUTED, false);
        how.setPadding(0, Ui.dp(this, 14), 0, 0);
        root.addView(how);

        ScrollView sv = new ScrollView(this);
        sv.addView(root);
        sv.setBackgroundColor(Ui.BG);
        return sv;
    }
}
