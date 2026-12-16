package com.woody.trucktools;

import android.app.Activity;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import com.woody.trucktools.remote.Reporter;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

/**
 * Guided steering wheel test. Tells the driver which button to press, records all six button
 * lines through a rest / hold / release cycle for each button, first with the headlights off and
 * then on, works out which line moved and to what, and sends the whole thing to Claude.
 *
 * Uses the MCU's detect mode like the stock learning screen, so the wheel does not control the
 * radio while this runs; detect mode is always switched off on leaving or on a crash.
 */
public class WizardActivity extends Activity {

    /** The Tundra's buttons, in the order the driver is asked for them. */
    static final String[] BUTTONS = {
            "Volume +  (left ring, top right)",
            "Volume −  (left ring, top left)",
            "Next / seek up  (left ring, bottom right)",
            "Previous / seek down  (left ring, bottom left)",
            "Mode  (round button in the middle of the ring)",
            "Answer call  (upper button below the ring)",
            "Hang up  (lower button below the ring)",
            "Voice  (the only button on the right side)",
    };
    static final String[] SHORT = {"Vol +", "Vol -", "Next", "Previous", "Mode", "Answer", "Hang up", "Voice"};

    static final long REST_MS = 1500, HOLD_MS = 3000, RELEASE_MS = 1000, SAMPLE_MS = 100;
    static final int CH = Fyt.STEER_CHANNELS;
    static final int MOVED = 6; // a line counts as moved if it changes by at least this much

    private final Handler h = new Handler(Looper.getMainLooper());
    private Toolkit toolkit;
    private final int[] now = new int[CH];
    private int lamp = -1;

    private TextView title, instruction, countdown, lampView, liveView, summaryView;
    private Button actionButton;

    /** One recorded sample. */
    private static final class Sample {
        final int step;
        final String phase;
        final long t;
        final int lamp;
        final int[] v;

        Sample(int step, String phase, long t, int lamp, int[] v) {
            this.step = step; this.phase = phase; this.t = t; this.lamp = lamp; this.v = v;
        }
    }

    private final List<Sample> samples = new ArrayList<>();
    private int step = -1;          // 0..7 lights off, 8..15 lights on
    private String phase = "idle";
    private long phaseStart, testStart;
    private boolean running;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        Arrays.fill(now, 255);
        setContentView(build());
        toolkit = new Toolkit(this);
        toolkit.setConnectionListener(c -> { if (c && running) detect(true); });
        toolkit.register(Toolkit.MODULE_STEER, Fyt.STEER_U_SCAN_ADC, (m, code, ints) -> {
            if (ints != null && ints.length >= 2 && ints[0] >= 0 && ints[0] < CH) now[ints[0]] = ints[1];
            showLive();
        });
        toolkit.register(Toolkit.MODULE_MAIN, Fyt.MAIN_U_LAMPLET, (m, code, ints) -> {
            lamp = ints != null && ints.length > 0 ? ints[0] : -1;
            showLamp();
        });
        toolkit.bind();
        final Thread.UncaughtExceptionHandler prev = Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler((t, e) -> {
            detect(false);
            if (prev != null) prev.uncaughtException(t, e);
        });
        showIntro();
    }


    @Override
    protected void onPause() {
        detect(false);
        if (running) {
            running = false;
            h.removeCallbacksAndMessages(null);
            instruction.setText("Test stopped because the screen was left. Tap Start to begin again.");
            actionButton.setText("Start again");
            actionButton.setOnClickListener(v -> startPart(0));
            actionButton.setVisibility(android.view.View.VISIBLE);
        }
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        detect(false);
        toolkit.unbind();
        super.onDestroy();
    }

    private void detect(boolean on) {
        if (toolkit != null) toolkit.cmd(Toolkit.MODULE_STEER, Fyt.STEER_C_DETECT, on ? 1 : 0);
    }

    // ---- flow ----------------------------------------------------------------------

    private void showIntro() {
        title.setText("Steering wheel button test");
        instruction.setText("Park the truck. This takes about 3 minutes.\n\n"
                + "I'll ask for each button one at a time. When the screen says PRESS AND HOLD, press "
                + "that button and keep holding until it says let go.\n\n"
                + "First round: headlights OFF.");
        countdown.setText("");
        actionButton.setText("Headlights are off, start");
        actionButton.setOnClickListener(v -> startPart(0));
    }

    private void startPart(int firstStep) {
        if (firstStep == 0) {
            samples.clear();
            testStart = System.currentTimeMillis();
        }
        running = true;
        detect(true);
        actionButton.setVisibility(android.view.View.GONE);
        step = firstStep;
        beginPhase("rest");
        h.post(sampler);
    }

    private void beginPhase(String p) {
        phase = p;
        phaseStart = System.currentTimeMillis();
        int b = step % BUTTONS.length;
        String round = step < BUTTONS.length ? "Headlights OFF" : "Headlights ON";
        title.setText(round + "   ·   button " + (b + 1) + " of " + BUTTONS.length);
        switch (p) {
            case "rest":
                instruction.setText("Hands off the wheel.\nNext: " + BUTTONS[b]);
                instruction.setTextColor(Ui.MUTED);
                break;
            case "hold":
                instruction.setText("PRESS AND HOLD\n" + BUTTONS[b]);
                instruction.setTextColor(Ui.ACCENT);
                break;
            case "release":
                instruction.setText("Let go.");
                instruction.setTextColor(Ui.TEXT);
                break;
        }
    }

    private final Runnable sampler = new Runnable() {
        @Override
        public void run() {
            if (!running) return;
            long t = System.currentTimeMillis();
            samples.add(new Sample(step, phase, t - testStart, lamp, now.clone()));
            long left = phaseLength(phase) - (t - phaseStart);
            countdown.setText(phase.equals("hold") ? String.format(Locale.US, "%.1f", Math.max(0, left) / 1000.0) : "");
            if (left <= 0) advance();
            if (running) h.postDelayed(this, SAMPLE_MS);
        }
    };

    private long phaseLength(String p) {
        return p.equals("rest") ? REST_MS : p.equals("hold") ? HOLD_MS : RELEASE_MS;
    }

    private void advance() {
        switch (phase) {
            case "rest": beginPhase("hold"); return;
            case "hold": beginPhase("release"); return;
            default:
                step++;
                if (step == BUTTONS.length) {
                    running = false;
                    askLightsOn();
                } else if (step == 2 * BUTTONS.length) {
                    running = false;
                    done();
                } else {
                    beginPhase("rest");
                }
        }
    }

    private void askLightsOn() {
        title.setText("Halfway");
        instruction.setTextColor(Ui.TEXT);
        instruction.setText("Now turn the headlights ON (or the parking lights), then tap Continue. "
                + "Same buttons, same order.");
        countdown.setText("");
        actionButton.setVisibility(android.view.View.VISIBLE);
        actionButton.setText("Headlights are on, continue");
        actionButton.setOnClickListener(v -> startPart(BUTTONS.length));
    }

    private void done() {
        detect(false);
        String summary = analyse();
        title.setText("Done. Thank you.");
        instruction.setTextColor(Ui.TEXT);
        instruction.setText("The results are being sent to Claude. You can leave this screen.");
        countdown.setText("");
        summaryView.setText(summary);
        actionButton.setVisibility(android.view.View.VISIBLE);
        actionButton.setText("Run it again");
        actionButton.setOnClickListener(v -> { summaryView.setText(""); showIntro(); });
        save(summary);
    }

    // ---- analysis ------------------------------------------------------------------

    /** For each button and round: which lines moved, from what to what. */
    private String analyse() {
        StringBuilder sb = new StringBuilder();
        // The baseline is the idle reading across the whole round, not just this button's rest
        // window: a quick finger can press before the rest window ends (16 Dec: Vol- read as
        // "nothing moved" because rest and hold were both pressed values).
        int[][] idle = {roundIdle(0), roundIdle(1)};
        for (int r = 0; r < 2; r++) {
            if (idle[r] == null) continue;
            StringBuilder noisy = new StringBuilder();
            for (int c = 0; c < CH; c++) if (noisy(r, c, idle[r][c])) noisy.append(c + 1).append(' ');
            sb.append(r == 0 ? "Headlights off" : "Headlights on").append(": idle ")
                    .append(Arrays.toString(idle[r]))
                    .append(noisy.length() > 0 ? "   unsteady lines: " + noisy.toString().trim() : "").append('\n');
        }
        sb.append('\n');
        sb.append(String.format(Locale.US, "%-10s %-10s %s%n", "Button", "Headlights", "What moved (line: idle -> held)"));
        for (int s = 0; s < 2 * BUTTONS.length; s++) {
            int r = s < BUTTONS.length ? 0 : 1;
            int[] rest = idle[r];
            int[] held = medianLate(s);
            if (rest == null || held == null) continue;
            StringBuilder moved = new StringBuilder();
            for (int c = 0; c < CH; c++) {
                if (Math.abs(held[c] - rest[c]) >= MOVED) {
                    moved.append("line ").append(c + 1).append(": ").append(rest[c]).append(" -> ").append(held[c]).append("   ");
                }
            }
            int lampSeen = lampDuring(s);
            boolean roundOn = r == 1;
            String note = roundOn && lampSeen == 0 ? " (unit saw OFF)"
                    : !roundOn && lampSeen == 1 ? " (unit saw ON)" : "";
            sb.append(String.format(Locale.US, "%-10s %-10s %s%n", SHORT[s % BUTTONS.length],
                    (roundOn ? "on" : "off") + note,
                    moved.length() == 0 ? "NOTHING moved on any line" : moved.toString().trim()));
        }
        return sb.toString();
    }

    /** Median of every rest sample in a round (0 = lights off, 1 = lights on). */
    private int[] roundIdle(int round) {
        List<int[]> rows = new ArrayList<>();
        for (Sample x : samples) {
            if ((x.step < BUTTONS.length ? 0 : 1) == round && x.phase.equals("rest")) rows.add(x.v);
        }
        return medianOf(rows);
    }

    /** A line is unsteady when over a quarter of its rest samples sit far from its idle value. */
    private boolean noisy(int round, int c, int idleValue) {
        int n = 0, far = 0;
        for (Sample x : samples) {
            if ((x.step < BUTTONS.length ? 0 : 1) != round || !x.phase.equals("rest")) continue;
            n++;
            if (Math.abs(x.v[c] - idleValue) >= MOVED) far++;
        }
        return n > 0 && far * 4 > n;
    }

    private int[] median(int s, String p) {
        List<int[]> rows = new ArrayList<>();
        for (Sample x : samples) if (x.step == s && x.phase.equals(p)) rows.add(x.v);
        return medianOf(rows);
    }

    /** Median of the last two seconds of the hold, so slow presses still count. */
    private int[] medianLate(int s) {
        List<Sample> hold = new ArrayList<>();
        for (Sample x : samples) if (x.step == s && x.phase.equals("hold")) hold.add(x);
        if (hold.isEmpty()) return null;
        long end = hold.get(hold.size() - 1).t;
        List<int[]> rows = new ArrayList<>();
        for (Sample x : hold) if (x.t >= end - 2000) rows.add(x.v);
        return medianOf(rows);
    }

    private static int[] medianOf(List<int[]> rows) {
        if (rows.isEmpty()) return null;
        int[] m = new int[CH];
        for (int c = 0; c < CH; c++) {
            int[] col = new int[rows.size()];
            for (int i = 0; i < rows.size(); i++) col[i] = rows.get(i)[c];
            Arrays.sort(col);
            m[c] = col[col.length / 2];
        }
        return m;
    }

    private int lampDuring(int s) {
        int last = -1;
        for (Sample x : samples) if (x.step == s) last = x.lamp;
        return last;
    }

    private void save(String summary) {
        StringBuilder csv = new StringBuilder("ms,round,button,phase,headlights,line1,line2,line3,line4,line5,line6\n");
        for (Sample x : samples) {
            csv.append(x.t).append(',').append(x.step < BUTTONS.length ? "off" : "on").append(',')
                    .append(SHORT[x.step % BUTTONS.length]).append(',').append(x.phase).append(',').append(x.lamp);
            for (int v : x.v) csv.append(',').append(v);
            csv.append('\n');
        }
        final String stamp = Reporter.stamp();
        final String report = "Steering wheel button test " + stamp + "\n\n" + summary
                + "\nRaw samples every " + SAMPLE_MS + " ms:\n" + csv;
        try {
            File dir = new File(Environment.getExternalStorageDirectory(), "TruckTools");
            if (dir.isDirectory() || dir.mkdirs()) {
                try (FileOutputStream o = new FileOutputStream(new File(dir, "button-test-" + stamp + ".txt"))) {
                    o.write(report.getBytes(StandardCharsets.UTF_8));
                }
            }
        } catch (Exception ignored) {
        }
        new Thread(() -> new Reporter(this).report("button-test-" + stamp + ".txt", report), "send-test").start();
    }

    // ---- display -------------------------------------------------------------------

    private void showLive() {
        StringBuilder sb = new StringBuilder("Lines now:  ");
        for (int c = 0; c < CH; c++) sb.append(c + 1).append(": ").append(now[c]).append("    ");
        liveView.setText(sb.toString().trim());
    }

    private void showLamp() {
        lampView.setText(lamp == 1 ? "The unit sees headlights ON" : lamp == 0 ? "The unit sees headlights off" : "Headlight signal: unknown");
        lampView.setTextColor(lamp == 1 ? Ui.WARN : Ui.MUTED);
    }

    private ScrollView build() {
        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(Ui.BG);
        LinearLayout root = Ui.column(this);
        int p = Ui.dp(this, 20);
        root.setPadding(p, p, p, p);
        scroll.addView(root);
        title = Ui.text(this, "", 22, Ui.TEXT, true);
        root.addView(title);
        instruction = Ui.text(this, "", 30, Ui.TEXT, true);
        instruction.setPadding(0, Ui.dp(this, 16), 0, Ui.dp(this, 8));
        instruction.setMinHeight(Ui.dp(this, 170));
        root.addView(instruction);
        countdown = Ui.text(this, "", 48, Ui.ACCENT, true);
        countdown.setGravity(Gravity.START);
        root.addView(countdown);
        LinearLayout r = Ui.row(this);
        r.setPadding(0, Ui.dp(this, 8), 0, Ui.dp(this, 12));
        actionButton = Ui.button(this, "Start", null);
        r.addView(actionButton);
        root.addView(r);
        lampView = Ui.text(this, "Headlight signal: unknown", 16, Ui.MUTED, false);
        root.addView(lampView);
        liveView = Ui.text(this, "Lines now: waiting for the unit…", 14, Ui.MUTED, false);
        liveView.setTypeface(android.graphics.Typeface.MONOSPACE);
        root.addView(liveView);
        summaryView = Ui.text(this, "", 15, Ui.TEXT, false);
        summaryView.setTypeface(android.graphics.Typeface.MONOSPACE);
        summaryView.setPadding(0, Ui.dp(this, 16), 0, 0);
        root.addView(summaryView);
        return scroll;
    }
}
