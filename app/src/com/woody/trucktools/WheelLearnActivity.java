package com.woody.trucktools;

import android.app.Activity;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.view.Gravity;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * Learns the four wheel buttons into the unit's own table, in the right places.
 *
 * Why (truck, 18 Dec 2026): the seller's learning screen files its Next and Previous icons under
 * entries 11 and 12 (fast forward and rewind), which CarPlay ignores. This screen uses the same
 * commands the seller's screen uses (steer cmd 2 [1] input mode, cmd 1 [entry] while the button
 * is held, cmd 4 save, cmd 2 [0]) with entries 6 next, 5 previous, 3 volume up, 4 volume down;
 * that sequence, sent remotely, is what made all four work on the truck. It must be done with
 * the headlights off: a learn with the lights on broke all four.
 *
 * Before anything is written the table as it stands is copied into the app's settings
 * ("wheel" / "tableBefore") and the log. Only these four entries are written; nothing is wiped.
 */
public class WheelLearnActivity extends Activity {
    private static final String TAG = "TruckTools.WheelLearn";
    private static final String[] NAME = {"NEXT", "PREVIOUS", "VOLUME UP", "VOLUME DOWN"};
    private static final int[] ENTRY = {6, 5, 3, 4};
    private static final int HOLD_MS = 5000;

    private final Handler main = new Handler(Looper.getMainLooper());
    private Toolkit toolkit;
    private TextView big, small;
    private Button go;
    private boolean running;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        LinearLayout root = Ui.column(this);
        root.setBackgroundColor(Ui.BG);
        int pad = Ui.dp(this, 28);
        root.setPadding(pad, pad, pad, pad);
        root.setGravity(Gravity.CENTER_HORIZONTAL);
        root.addView(Ui.text(this, "Learn the wheel buttons", 26, Ui.TEXT, true));
        small = Ui.text(this, "Headlights OFF. You will be asked to hold Next, Previous, Volume up and "
                + "Volume down, about 7 seconds each. This replaces what the unit has learned for "
                + "these four buttons. A copy of the old table is kept first.", 17, Ui.MUTED, false);
        small.setPadding(0, Ui.dp(this, 12), 0, Ui.dp(this, 24));
        root.addView(small);
        big = Ui.text(this, "", 44, Ui.ACCENT, true);
        big.setGravity(Gravity.CENTER);
        big.setPadding(0, Ui.dp(this, 10), 0, Ui.dp(this, 30));
        root.addView(big);
        go = Ui.button(this, "Start", v -> begin());
        root.addView(go);
        setContentView(root);
        toolkit = new Toolkit(this);
        toolkit.bind();
    }

    private void begin() {
        if (running) return;
        if (!toolkit.isConnected()) {
            big.setText("The unit's core service did not answer.");
            return;
        }
        running = true;
        WheelKeys.paused = true;
        go.setEnabled(false);
        new Thread(() -> {
            StringBuilder copy = new StringBuilder();
            try {
                for (int i = 0; i < 50; i++) {
                    int[] r = toolkit.get(Toolkit.MODULE_STEER, Fyt.STEER_G_TABLE, i);
                    copy.append(i).append('=').append(r != null && r.length > 0 ? r[0] : -9).append(' ');
                }
            } catch (Throwable t) {
                copy.append("read failed: ").append(t);
            }
            getSharedPreferences("wheel", MODE_PRIVATE).edit()
                    .putString("tableBefore", copy.toString())
                    .putLong("tableBeforeAt", System.currentTimeMillis()).commit();
            Log.i(TAG, "table before the learn: " + copy);
            main.post(() -> {
                toolkit.cmd(Toolkit.MODULE_STEER, Fyt.STEER_C_DETECT, 1);
                main.postDelayed(() -> step(0), 1500);
            });
        }, "wheel-learn-copy").start();
        big.setText("Get ready…");
    }

    private void step(final int i) {
        if (!running) return;
        if (i >= NAME.length) {
            toolkit.cmd(Toolkit.MODULE_STEER, 4);
            main.postDelayed(() -> {
                toolkit.cmd(Toolkit.MODULE_STEER, Fyt.STEER_C_DETECT, 0);
                running = false;
                WheelKeys.paused = false;
                big.setText("Saved. Let go.");
                small.setText("Try the four buttons with music playing, headlights off.");
                go.setText("Do it again");
                go.setEnabled(true);
                Log.i(TAG, "learn saved");
            }, 1500);
            return;
        }
        big.setText("HOLD " + NAME[i] + "\nand keep holding");
        main.postDelayed(() -> {
            if (!running) return;
            toolkit.cmd(Toolkit.MODULE_STEER, 1, ENTRY[i]);
            main.postDelayed(() -> {
                if (!running) return;
                big.setText("Let go");
                main.postDelayed(() -> step(i + 1), 1800);
            }, 1500);
        }, HOLD_MS);
    }

    @Override
    protected void onPause() {
        if (running) {
            // Left half way: nothing was saved (cmd 4 never ran); put the chip back.
            running = false;
            main.removeCallbacksAndMessages(null);
            toolkit.cmd(Toolkit.MODULE_STEER, Fyt.STEER_C_DETECT, 0);
            big.setText("Stopped. Nothing was saved.");
            go.setEnabled(true);
        }
        WheelKeys.paused = false;
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        toolkit.unbind();
        super.onDestroy();
    }
}
