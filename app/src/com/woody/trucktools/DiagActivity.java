package com.woody.trucktools;

import android.Manifest;
import android.app.Activity;
import android.content.pm.PackageManager;
import android.os.Bundle;
import android.os.Environment;
import android.view.Gravity;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.io.File;
import java.io.FileWriter;
import java.io.IOException;
import java.io.Writer;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;

/**
 * Live steering wheel readings.
 *
 * Opening this screen puts the MCU in detect mode, exactly as the stock learning screen does
 * (steer cmd 2 = 1), so it streams the six button lines. Leaving the screen, or a crash,
 * always switches detect mode off again so the wheel goes back to controlling the radio.
 *
 * Read-only: nothing here writes the learned button table.
 */
public class DiagActivity extends Activity {

    private Toolkit toolkit;
    private final int[] now = new int[Fyt.STEER_CHANNELS];
    private final int[] lo = new int[Fyt.STEER_CHANNELS];
    private final int[] hi = new int[Fyt.STEER_CHANNELS];
    private final TreeMap<Integer, Integer> learned = new TreeMap<>();
    private final TextView[] chView = new TextView[Fyt.STEER_CHANNELS];
    private final TextView[] rangeView = new TextView[Fyt.STEER_CHANNELS];
    private TextView lampView, learnedView, fileView;
    private Button recordButton;
    private int lamp = -1;
    private Writer recorder;
    private File recordFile;
    private long recordStart;
    private Thread.UncaughtExceptionHandler previousHandler;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        resetRanges();
        setContentView(build());
        toolkit = new Toolkit(this);
        toolkit.setConnectionListener(connected -> { if (connected) detect(true); });

        toolkit.register(Toolkit.MODULE_STEER, Fyt.STEER_U_SCAN_ADC, (m, code, ints) -> {
            if (ints == null || ints.length < 2 || ints[0] < 0 || ints[0] >= Fyt.STEER_CHANNELS) return;
            int ch = ints[0], v = ints[1];
            now[ch] = v;
            lo[ch] = Math.min(lo[ch], v);
            hi[ch] = Math.max(hi[ch], v);
            showChannel(ch);
            record();
        });
        toolkit.register(Toolkit.MODULE_STEER, Fyt.STEER_U_KEY_ADC, (m, code, ints) -> {
            if (ints == null || ints.length < 2) return;
            if (ints[1] == Fyt.STEER_NOT_LEARNED) learned.remove(ints[0]); else learned.put(ints[0], ints[1]);
            showLearned();
        });
        toolkit.register(Toolkit.MODULE_MAIN, Fyt.MAIN_U_LAMPLET, (m, code, ints) -> {
            lamp = ints != null && ints.length > 0 ? ints[0] : -1;
            lampView.setText(lamp == 1 ? "Headlights ON" : lamp == 0 ? "Headlights off" : "Headlights: unknown");
            lampView.setTextColor(lamp == 1 ? Ui.WARN : Ui.TEXT);
            record();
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
        detect(true);
    }

    @Override
    protected void onPause() {
        detect(false);
        stopRecording();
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
        if (toolkit != null) toolkit.cmd(Toolkit.MODULE_STEER, Fyt.STEER_C_DETECT, on ? 1 : 0);
    }

    // ---- display -------------------------------------------------------------------

    private void resetRanges() {
        for (int i = 0; i < Fyt.STEER_CHANNELS; i++) {
            lo[i] = 255;
            hi[i] = 0;
        }
    }

    private void showChannel(int ch) {
        chView[ch].setText(String.valueOf(now[ch]));
        chView[ch].setTextColor(now[ch] >= 250 ? Ui.MUTED : Ui.ACCENT);
        rangeView[ch].setText(hi[ch] >= lo[ch] ? lo[ch] + " – " + hi[ch] : "–");
    }

    private void showLearned() {
        if (learned.isEmpty()) {
            learnedView.setText("Nothing learned yet (or the unit has not reported it).");
            return;
        }
        StringBuilder sb = new StringBuilder();
        for (Map.Entry<Integer, Integer> e : learned.entrySet()) {
            sb.append(String.format(Locale.US, "%-14s %3d%n", Fyt.keyName(e.getKey()), e.getValue()));
        }
        learnedView.setText(sb.toString().trim());
    }

    // ---- recording -----------------------------------------------------------------

    private void toggleRecording(boolean mayAsk) {
        if (recorder != null) {
            stopRecording();
            return;
        }
        if ((checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED
                || checkSelfPermission(Manifest.permission.READ_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED)
                && mayAsk) {
            // Both, or the shared storage stays hidden from the app (found in testing).
            requestPermissions(new String[]{Manifest.permission.READ_EXTERNAL_STORAGE,
                    Manifest.permission.WRITE_EXTERNAL_STORAGE}, 2);
            return;
        }
        // Prefer a TruckTools folder at the top of internal storage, where the stock file
        // manager shows it. If that is refused, fall back to the app's own folder, which
        // never needs a permission.
        File dir = new File(Environment.getExternalStorageDirectory(), "TruckTools");
        if (!dir.isDirectory() && !dir.mkdirs()) {
            dir = getExternalFilesDir(null);
            if (dir == null || (!dir.isDirectory() && !dir.mkdirs())) {
                fileView.setText("Could not find anywhere to save the file.");
                return;
            }
        }
        String stamp = new SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(new Date());
        recordFile = new File(dir, "wheel-" + stamp + ".csv");
        try {
            recorder = new FileWriter(recordFile);
            recorder.write("ms,headlights,ch1,ch2,ch3,ch4,ch5,ch6\n");
            recordStart = System.currentTimeMillis();
            writeLearned(new File(dir, "learned-" + stamp + ".txt"));
            recordButton.setText("Stop recording");
            fileView.setText("Recording to " + recordFile.getPath());
        } catch (IOException e) {
            recorder = null;
            fileView.setText("Could not record: " + e.getMessage());
        }
    }

    @Override
    public void onRequestPermissionsResult(int code, String[] perms, int[] results) {
        // Start recording straight after the permission is given, or anyway (the app's own
        // folder needs no permission).
        if (code == 2) toggleRecording(false);
    }

    private void record() {
        if (recorder == null) return;
        try {
            recorder.write(String.format(Locale.US, "%d,%d,%d,%d,%d,%d,%d,%d%n",
                    System.currentTimeMillis() - recordStart, lamp,
                    now[0], now[1], now[2], now[3], now[4], now[5]));
        } catch (IOException e) {
            stopRecording();
            fileView.setText("Recording stopped: " + e.getMessage());
        }
    }

    private void stopRecording() {
        if (recorder == null) return;
        try {
            recorder.close();
        } catch (IOException ignored) {
        }
        recorder = null;
        recordButton.setText("Record to file");
        fileView.setText("Saved " + recordFile.getPath() + ". Sending it to Claude when online.");
        // Send the recording and the learned table out as a report, so nothing has to be copied
        // off the unit. It stays queued on the unit until there is a connection.
        final File csv = recordFile;
        final StringBuilder table = new StringBuilder();
        for (Map.Entry<Integer, Integer> e : learned.entrySet()) {
            table.append(e.getKey()).append('\t').append(Fyt.keyName(e.getKey()))
                    .append('\t').append(e.getValue()).append('\n');
        }
        new Thread(() -> {
            try {
                byte[] data = java.nio.file.Files.readAllBytes(csv.toPath());
                com.woody.trucktools.remote.Reporter r = new com.woody.trucktools.remote.Reporter(this);
                r.report(csv.getName().replace(".csv", "") + "-recording.txt",
                        "Steering wheel recording " + csv.getName() + "\n\nLearned table:\n" + table
                        + "\nRecording (ms, headlights, lines 1-6):\n"
                        + new String(data, java.nio.charset.StandardCharsets.UTF_8));
            } catch (Exception ignored) {
            }
        }, "send-recording").start();
    }

    private void writeLearned(File f) throws IOException {
        try (Writer w = new FileWriter(f)) {
            w.write("Learned steering wheel values, as the unit reported them\n");
            for (Map.Entry<Integer, Integer> e : learned.entrySet()) {
                w.write(e.getKey() + "\t" + Fyt.keyName(e.getKey()) + "\t" + e.getValue() + "\n");
            }
        }
    }

    // ---- layout --------------------------------------------------------------------

    private ScrollView build() {
        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(Ui.BG);
        LinearLayout root = Ui.column(this);
        int p = Ui.dp(this, 20);
        root.setPadding(p, p, p, p);
        scroll.addView(root);

        root.addView(Ui.text(this, "Steering wheel diagnostics", 26, Ui.TEXT, true));
        TextView note = Ui.text(this,
                "While this screen is open the wheel may not control the radio. Press each button "
                + "and hold it for a second, once with the headlights off and once with them on. "
                + "255 means nothing pressed on that line.", 15, Ui.MUTED, false);
        note.setPadding(0, Ui.dp(this, 4), 0, Ui.dp(this, 12));
        root.addView(note);

        lampView = Ui.text(this, "Headlights: unknown", 20, Ui.TEXT, true);
        lampView.setPadding(0, 0, 0, Ui.dp(this, 12));
        root.addView(lampView);

        LinearLayout grid = Ui.row(this);
        for (int i = 0; i < Fyt.STEER_CHANNELS; i++) {
            LinearLayout c = Ui.card(this);
            c.setGravity(Gravity.CENTER_HORIZONTAL);
            c.addView(Ui.text(this, "Line " + (i + 1), 14, Ui.MUTED, false));
            chView[i] = Ui.text(this, "–", 40, Ui.MUTED, true);
            c.addView(chView[i]);
            rangeView[i] = Ui.text(this, "–", 14, Ui.MUTED, false);
            c.addView(rangeView[i]);
            LinearLayout.LayoutParams lp = Ui.weight(1);
            if (i < Fyt.STEER_CHANNELS - 1) lp.rightMargin = Ui.dp(this, 8);
            grid.addView(c, lp);
        }
        root.addView(grid);

        LinearLayout buttons = Ui.row(this);
        buttons.setPadding(0, Ui.dp(this, 4), 0, Ui.dp(this, 8));
        recordButton = Ui.button(this, "Record to file", v -> toggleRecording(true));
        buttons.addView(recordButton, Ui.gapRight(this));
        buttons.addView(Ui.button(this, "Reset low / high", v -> {
            resetRanges();
            for (int i = 0; i < Fyt.STEER_CHANNELS; i++) showChannel(i);
        }));
        root.addView(buttons);
        fileView = Ui.text(this, "", 14, Ui.MUTED, false);
        root.addView(fileView);

        LinearLayout lc = Ui.card(this);
        lc.addView(Ui.title(this, "What the unit has learned"));
        learnedView = Ui.text(this, "Waiting for the unit…", 16, Ui.TEXT, false);
        learnedView.setTypeface(android.graphics.Typeface.MONOSPACE);
        lc.addView(learnedView);
        LinearLayout.LayoutParams lcp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lcp.topMargin = Ui.dp(this, 12);
        root.addView(lc, lcp);
        return scroll;
    }
}
