package com.woody.trucktools;

import android.app.Activity;
import android.app.AlertDialog;
import android.bluetooth.BluetoothAdapter;
import android.content.Context;
import android.content.Intent;
import android.graphics.drawable.GradientDrawable;
import android.media.AudioManager;
import android.net.wifi.WifiManager;
import android.os.Bundle;
import android.os.PowerManager;
import android.os.SystemClock;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.Locale;

/**
 * Bubbie Truck control center (0.6.0): a phone-style panel in place of the stock pull-down.
 * Brightness and volume sliders, toggles (auto brightness, wifi, Bluetooth), media keys,
 * shortcuts, the last trip, Restart CarPlay and Restart unit (asks first).
 *
 * Opened from the home screen's Controls button or by swiping down anywhere on the home screen.
 * Tap outside the panel, swipe up or press Back to close. Every control is reversible except
 * Restart unit, which asks first.
 */
public class ControlCenterActivity extends Activity {
    private Toolkit toolkit;
    private TextView autoTile, wifiTile, btTile, lipTile, statusLine;
    /** The CarPlay restart outlives this screen, so its progress is kept here for the next one. */
    private static volatile String carplayStatus;
    private static volatile int carplayColor = Ui.WARN;
    private static volatile long carplayStatusAt;
    private static volatile boolean carplayRunning;
    private static ControlCenterActivity showing;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        toolkit = new Toolkit(this);
        toolkit.bind();
        setContentView(build());
        if (getIntent().getBooleanExtra("offerReboot", false)) confirmReboot(true);
        if ("carplay".equals(getIntent().getStringExtra("run"))) restartCarPlay();
    }

    @Override
    protected void onNewIntent(Intent i) {
        super.onNewIntent(i);
        if (i.getBooleanExtra("offerReboot", false)) confirmReboot(true);
        if ("carplay".equals(i.getStringExtra("run"))) restartCarPlay();
    }

    @Override
    protected void onPause() {
        if (showing == this) showing = null;
        super.onPause();
    }

    /** Working, done or failed, in words, at the bottom of the panel. */
    private void showStatus() {
        if (statusLine == null) return;
        boolean fresh = carplayStatus != null && (carplayRunning || System.currentTimeMillis() - carplayStatusAt < 120000);
        statusLine.setText(fresh ? carplayStatus : "Swipe up or tap outside to close");
        statusLine.setTextColor(fresh ? carplayColor : Ui.MUTED);
        statusLine.setTextSize(fresh ? 17 : 13);
    }

    private static void carplaySay(String text, int color, boolean running) {
        carplayStatus = text;
        carplayColor = color;
        carplayRunning = running;
        carplayStatusAt = System.currentTimeMillis();
        ControlCenterActivity a = showing;
        if (a != null) a.showStatus();
    }

    @Override
    protected void onDestroy() {
        try { toolkit.unbind(); } catch (Exception ignored) { }
        super.onDestroy();
    }

    @Override
    protected void onResume() {
        super.onResume();
        showing = this;
        showStatus();
        refreshToggles();
    }

    private View build() {
        LinearLayout scrim = Ui.column(this);
        scrim.setBackgroundColor(0xB0000000);
        scrim.setGravity(Gravity.CENTER_HORIZONTAL);
        scrim.setOnClickListener(v -> finish());

        LinearLayout panel = Ui.column(this);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(0xF2161B21);
        bg.setCornerRadii(new float[] {0, 0, 0, 0, Ui.dp(this, 28), Ui.dp(this, 28), Ui.dp(this, 28), Ui.dp(this, 28)});
        panel.setBackground(bg);
        int p = Ui.dp(this, 18);
        panel.setPadding(p, p, p, p);
        panel.setClickable(true); // taps inside do not close
        scrim.addView(panel, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // Close on a swipe up.
        final float[] down = new float[1];
        panel.setOnTouchListener((v, e) -> {
            if (e.getAction() == MotionEvent.ACTION_DOWN) down[0] = e.getRawY();
            if (e.getAction() == MotionEvent.ACTION_UP && down[0] - e.getRawY() > Ui.dp(this, 80)) finish();
            return false;
        });

        LinearLayout cols = Ui.row(this);
        panel.addView(cols);

        // Left column: toggles and sliders.
        LinearLayout left = Ui.column(this);
        cols.addView(left, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.25f));
        LinearLayout toggles = Ui.row(this);
        autoTile = toggle("Auto\nbrightness", v -> {
            Prefs s = new Prefs(this);
            s.setAutoOn(!s.autoOn());
            AutoBrightnessService.resumeSun(this);
            refreshToggles();
        });
        wifiTile = toggle("Wi-Fi", v -> {
            WifiManager w = (WifiManager) getApplicationContext().getSystemService(Context.WIFI_SERVICE);
            if (w != null) {
                boolean off = w.isWifiEnabled();
                w.setWifiEnabled(!off);
                if (off) android.widget.Toast.makeText(this, "Wi-Fi is off for this drive. Updates and reports "
                        + "wait. It comes back on the next time the truck starts.", android.widget.Toast.LENGTH_LONG).show();
            }
            wifiTile.postDelayed(this::refreshToggles, 800);
        });
        btTile = toggle("Bluetooth", v -> {
            BluetoothAdapter a = BluetoothAdapter.getDefaultAdapter();
            if (a != null) { if (a.isEnabled()) a.disable(); else a.enable(); }
            btTile.postDelayed(this::refreshToggles, 1200);
        });
        toggles.addView(autoTile, weighted());
        toggles.addView(wifiTile, weighted());
        toggles.addView(btTile, weighted());
        // Lit = lip sync mode (sound effect off, sound closer to the picture, no equalizer).
        lipTile = toggle("Lip sync", v -> {
            String line = HomeTiles.toggleLipSync(this);
            android.widget.Toast.makeText(this, line, android.widget.Toast.LENGTH_LONG).show();
            refreshToggles();
        });
        toggles.addView(lipTile, weighted());
        left.addView(toggles);

        int bnow = AutoBrightnessService.manualHold && AutoBrightnessService.manualLevel >= 0 ? AutoBrightnessService.manualLevel
                : AutoBrightnessService.lastSentLevel >= 0 ? AutoBrightnessService.lastSentLevel : 60;
        left.addView(slider("Brightness", bnow, 100, level -> {
            // Same rule as the stock slider: the chosen level holds until the truck is turned off
            // (or Auto brightness is tapped), then the sun takes over again.
            AutoBrightnessService.manualHold = true;
            AutoBrightnessService.manualLevel = Math.max(1, level);
            toolkit.cmd(Toolkit.MODULE_MAIN, Fyt.MAIN_C_BRIGHT_LEVEL, Math.max(1, level));
        }));
        final AudioManager am = (AudioManager) getSystemService(AUDIO_SERVICE);
        int vmax = am != null ? am.getStreamMaxVolume(AudioManager.STREAM_MUSIC) : 30;
        int vnow = am != null ? am.getStreamVolume(AudioManager.STREAM_MUSIC) : 10;
        left.addView(slider("Volume", vnow, vmax, v -> { if (am != null) am.setStreamVolume(AudioManager.STREAM_MUSIC, v, 0); }));

        LinearLayout media = Ui.row(this);
        media.setPadding(0, Ui.dp(this, 10), 0, 0);
        media.addView(pill("⏮", v -> mediaKey(KeyEvent.KEYCODE_MEDIA_PREVIOUS)), weighted());
        media.addView(pill("⏯", v -> mediaKey(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE)), weighted());
        media.addView(pill("⏭", v -> mediaKey(KeyEvent.KEYCODE_MEDIA_NEXT)), weighted());
        left.addView(media);

        // Right column: widgets and shortcuts.
        LinearLayout right = Ui.column(this);
        right.setPadding(Ui.dp(this, 16), 0, 0, 0);
        cols.addView(right, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        LinearLayout trip = card();
        trip.addView(Ui.text(this, "Trips", 14, Ui.MUTED, true));
        trip.addView(Ui.text(this, TripLog.lastTripLine(this), 17, Ui.TEXT, false));
        trip.addView(Ui.text(this, String.format(Locale.US, "%.0f mi logged", TripLog.totalMiles(this)), 15, Ui.ACCENT, false));
        trip.setOnClickListener(v -> startActivity(new Intent(this, TripsActivity.class)));
        right.addView(trip);

        LinearLayout sc1 = Ui.row(this);
        sc1.setPadding(0, Ui.dp(this, 10), 0, 0);
        sc1.addView(pill("CarPlay", v -> launch("com.syu.carlink")), weighted());
        sc1.addView(pill("Maps", v -> launch("com.google.android.apps.maps")), weighted());
        sc1.addView(pill("Phone", v -> launch("com.syu.bt")), weighted());
        right.addView(sc1);
        LinearLayout sc2 = Ui.row(this);
        sc2.setPadding(0, Ui.dp(this, 10), 0, 0);
        sc2.addView(pill("Equalizer", v -> { HomeTiles.openEqualizer(this); finish(); }), weighted());
        sc2.addView(pill("Settings", v -> { startActivity(new Intent(this, SettingsActivity.class)); finish(); }), weighted());
        sc2.addView(pill("Bubbie", v -> startActivity(new Intent(this, MainActivity.class))), weighted());
        right.addView(sc2);

        LinearLayout power = Ui.row(this);
        power.setPadding(0, Ui.dp(this, 10), 0, 0);
        TextView rc = pill("Restart CarPlay", v -> restartCarPlay());
        TextView ru = pill("Restart unit", v -> confirmReboot(false));
        ru.setTextColor(Ui.BAD);
        power.addView(rc, weighted());
        power.addView(ru, weighted());
        right.addView(power);

        statusLine = Ui.text(this, "Swipe up or tap outside to close", 13, Ui.MUTED, true);
        statusLine.setGravity(Gravity.CENTER);
        statusLine.setPadding(0, Ui.dp(this, 12), 0, 0);
        panel.addView(statusLine);
        return scrim;
    }

    // ---- actions ---------------------------------------------------------------------------

    private void launch(String pkg) {
        try {
            BackVeto.allow();   // a launch asked for by us or the driver
            Intent i = getPackageManager().getLaunchIntentForPackage(pkg);
            if (i != null) { startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); finish(); }
        } catch (Exception ignored) {
        }
    }

    private void mediaKey(int code) {
        AudioManager am = (AudioManager) getSystemService(AUDIO_SERVICE);
        if (am == null) return;
        long t = SystemClock.uptimeMillis();
        am.dispatchMediaKeyEvent(new KeyEvent(t, t, KeyEvent.ACTION_DOWN, code, 0));
        am.dispatchMediaKeyEvent(new KeyEvent(t, t, KeyEvent.ACTION_UP, code, 0));
    }

    /**
     * Runs the CarPlay recovery ladder (CarPlayRecovery). Progress shows as toasts, which stay
     * visible over Car Link. It never restarts the unit by itself: if every step fails, this
     * panel comes back and offers "Restart now" or "Skip".
     */
    private void restartCarPlay() {
        final Context app = getApplicationContext();
        final android.os.Handler main = new android.os.Handler(android.os.Looper.getMainLooper());
        if (carplayRunning) {
            android.widget.Toast.makeText(app, "CarPlay restart is already running", android.widget.Toast.LENGTH_SHORT).show();
            return;
        }
        carplaySay("Working: restarting CarPlay. This can take up to 2 minutes.", Ui.WARN, true);
        CarPlayRecovery.run(app, new CarPlayRecovery.Callback() {
            @Override public void status(String text) {
                main.post(() -> {
                    carplaySay("Working: " + text, Ui.WARN, true);
                    android.widget.Toast.makeText(app, text, android.widget.Toast.LENGTH_LONG).show();
                });
            }
            @Override public void done(boolean up) {
                main.post(() -> carplaySay(up ? "Done: CarPlay is back."
                        : CarPlayRecovery.lastBlockedByStick ? "Not done: a USB stick is on the port. Pull it out and CarPlay comes back."
                        : "Failed: CarPlay did not come back.", up ? Ui.GOOD : Ui.BAD, false));
                if (up || CarPlayRecovery.lastBlockedByStick) return;   // a stick on the port: restarting cannot help
                main.post(() -> {
                    try {
                        app.startActivity(new Intent(app, ControlCenterActivity.class)
                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP)
                                .putExtra("offerReboot", true));
                    } catch (Exception ignored) {
                    }
                });
            }
        });
    }

    private void confirmReboot(boolean afterCarPlay) {
        new AlertDialog.Builder(this)
                .setTitle(afterCarPlay ? "CarPlay did not come back" : "Restart the unit?")
                .setMessage((afterCarPlay ? "Restarting the unit usually fixes it. " : "")
                        + "The screen goes dark for about a minute, then comes back on its own.")
                .setNegativeButton(afterCarPlay ? "Skip" : "Cancel", null)
                .setPositiveButton(afterCarPlay ? "Restart now" : "Restart", (d, w) -> {
                    try {
                        ((PowerManager) getSystemService(POWER_SERVICE)).reboot(null);
                    } catch (Exception e) {
                        try { Runtime.getRuntime().exec(new String[] {"svc", "power", "reboot"}); } catch (Exception ignored) { }
                    }
                })
                .show();
    }

    private void refreshToggles() {
        try {
            on(autoTile, new Prefs(this).autoOn());
            WifiManager w = (WifiManager) getApplicationContext().getSystemService(Context.WIFI_SERVICE);
            on(wifiTile, w != null && w.isWifiEnabled());
            BluetoothAdapter a = BluetoothAdapter.getDefaultAdapter();
            on(btTile, a != null && a.isEnabled());
            on(lipTile, !Equalizer.processingOn());
            if (lipTile != null) lipTile.setText(Equalizer.processingOn() ? "Lip sync\n(EQ is on)" : "Lip sync\n(EQ is off)");
        } catch (Exception ignored) {
        }
    }

    // ---- look ------------------------------------------------------------------------------

    private interface IntSink { void put(int v); }

    private View slider(String name, int now, int max, IntSink sink) {
        LinearLayout box = card();
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(Ui.dp(this, 5), Ui.dp(this, 10), Ui.dp(this, 5), 0);
        box.setLayoutParams(lp);
        box.addView(Ui.text(this, name, 14, Ui.MUTED, true));
        ThickSlider bar = new ThickSlider(this, max, now, sink::put);
        LinearLayout.LayoutParams bl = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(this, 46));
        bl.setMargins(0, Ui.dp(this, 8), 0, 0);
        box.addView(bar, bl);
        return box;
    }

    private LinearLayout card() {
        LinearLayout c = Ui.column(this);
        GradientDrawable g = new GradientDrawable();
        g.setColor(Ui.CARD);
        g.setCornerRadius(Ui.dp(this, 20));
        c.setBackground(g);
        int p = Ui.dp(this, 14);
        c.setPadding(p, p, p, p);
        return c;
    }

    private TextView toggle(String text, View.OnClickListener l) {
        TextView t = Ui.text(this, text, 16, Ui.TEXT, true);
        t.setGravity(Gravity.CENTER);
        t.setMinHeight(Ui.dp(this, 78));
        t.setOnClickListener(l);
        Ui.press(t, 20);
        on(t, false);
        return t;
    }

    private void on(TextView t, boolean on) {
        if (t == null) return;
        GradientDrawable g = new GradientDrawable();
        g.setColor(on ? Ui.ACCENT : Ui.CARD);
        g.setCornerRadius(Ui.dp(this, 20));
        t.setBackground(g);
        t.setTextColor(on ? 0xFF0B1216 : Ui.TEXT);
    }

    private TextView pill(String text, View.OnClickListener l) {
        TextView t = Ui.text(this, text, 16, Ui.TEXT, false);
        t.setGravity(Gravity.CENTER);
        t.setMinHeight(Ui.dp(this, 52));
        GradientDrawable g = new GradientDrawable();
        g.setColor(Ui.CARD);
        g.setCornerRadius(Ui.dp(this, 18));
        t.setBackground(g);
        t.setOnClickListener(l);
        Ui.press(t, 18);
        return t;
    }

    private LinearLayout.LayoutParams weighted() {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        int m = Ui.dp(this, 5);
        lp.setMargins(m, 0, m, 0);
        return lp;
    }
}
