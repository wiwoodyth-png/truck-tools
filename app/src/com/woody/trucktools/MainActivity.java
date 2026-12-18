package com.woody.trucktools;

import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.Switch;
import android.widget.TextView;

import java.text.DateFormat;
import java.util.Date;
import java.util.Locale;

/** Home screen: status, auto brightness, and the way into steering wheel diagnostics. */
public class MainActivity extends Activity {

    private final Handler handler = new Handler(Looper.getMainLooper());
    private Prefs prefs;
    private Toolkit toolkit;
    private TextView status, sunLine, locLine, dayLabel, nightLabel;
    private Switch autoSwitch;
    private TextView holdLine;
    private android.widget.Button resumeButton;
    private int lamp = -1, level = -1;
    private boolean notFyt;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        prefs = new Prefs(this);
        setContentView(build());
        toolkit = new Toolkit(this);
        toolkit.setConnectionListener(new Toolkit.ConnectionListener() {
            @Override public void onConnectionChanged(boolean c) { refresh(); }
        });
        notFyt = !toolkit.bind();
        toolkit.register(Toolkit.MODULE_MAIN, Fyt.MAIN_U_LAMPLET, new Toolkit.Listener() {
            @Override public void onUpdate(int m, int code, int[] ints) {
                lamp = ints != null && ints.length > 0 ? ints[0] : -1;
                refresh();
            }
        });
        toolkit.register(Toolkit.MODULE_MAIN, Fyt.MAIN_U_BRIGHT_LEVEL, new Toolkit.Listener() {
            @Override public void onUpdate(int m, int code, int[] ints) {
                level = ints != null && ints.length > 0 ? ints[0] : -1;
                refresh();
            }
        });
        if (checkSelfPermission(android.Manifest.permission.ACCESS_FINE_LOCATION)
                != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{android.Manifest.permission.ACCESS_FINE_LOCATION}, 1);
        }
        AutoBrightnessService.start(this);
        com.woody.trucktools.remote.RemoteJob.schedule(this);
        // Check the channel straight away on open, without waiting for the scheduler.
        new Thread(() -> com.woody.trucktools.remote.RemoteJob.cycle(getApplicationContext(), null),
                "remote-cycle-open").start();
    }

    @Override
    protected void onResume() {
        super.onResume();
        handler.post(ticker);
    }

    @Override
    protected void onPause() {
        handler.removeCallbacks(ticker);
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        toolkit.unbind();
        super.onDestroy();
    }

    private final Runnable ticker = new Ticker();

    // Named, not anonymous in a field initialiser: d8 8.2 crashes on those.
    private final class Ticker implements Runnable {
        @Override public void run() {
            refresh();
            handler.postDelayed(this, 5000);
        }
    }

    private void refresh() {
        String conn = toolkit != null && toolkit.isConnected() ? "Connected to head unit" : "Not connected";
        String lights = lamp == 1 ? "Headlights ON" : lamp == 0 ? "Headlights off" : "Headlights: unknown";
        String lv = level >= 0 ? "Screen level " + level : "Screen level: unknown";
        status.setText(notFyt
                ? "Head unit service not found. This app only works on FYT head units."
                : conn + "   ·   " + lights + "   ·   " + lv);

        double elev = Sun.elevation(System.currentTimeMillis(), prefs.lat(), prefs.lon());
        int target = Sun.level(elev, prefs.nightLevel(), prefs.dayLevel(), -6, 10);
        sunLine.setText(String.format(Locale.US, "Sun %.1f° %s horizon  →  level %d%s",
                Math.abs(elev), elev >= 0 ? "above" : "below", target,
                prefs.autoOn() ? "" : "  (auto is off)"));
        boolean hold = prefs.autoOn() && AutoBrightnessService.manualHold;
        holdLine.setVisibility(hold ? android.view.View.VISIBLE : android.view.View.GONE);
        resumeButton.setVisibility(hold ? android.view.View.VISIBLE : android.view.View.GONE);
        if (hold) {
            holdLine.setText("Keeping the level you picked (" + AutoBrightnessService.manualLevel
                    + ") until the truck turns off. Then it follows the sun again.");
        }
        locLine.setText(prefs.hasFix()
                ? String.format(Locale.US, "Location %.3f, %.3f from GPS, %s", prefs.lat(), prefs.lon(),
                    DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(new Date(prefs.fixTime())))
                : "Location: San Francisco until the first GPS fix");
    }

    private ScrollView build() {
        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(Ui.BG);
        LinearLayout root = Ui.column(this);
        int p = Ui.dp(this, 20);
        root.setPadding(p, p, p, p);
        scroll.addView(root);

        root.addView(Ui.text(this, "Bubbie Truck", 28, Ui.TEXT, true));
        status = Ui.text(this, "Connecting…", 16, Ui.MUTED, false);
        status.setPadding(0, Ui.dp(this, 4), 0, Ui.dp(this, 16));
        root.addView(status);

        // Auto brightness
        LinearLayout auto = Ui.card(this);
        LinearLayout head = Ui.row(this);
        TextView t = Ui.title(this, "Auto brightness from the sun");
        head.addView(t, Ui.weight(1));
        autoSwitch = new Switch(this);
        autoSwitch.setChecked(prefs.autoOn());
        autoSwitch.setScaleX(1.4f);
        autoSwitch.setScaleY(1.4f);
        autoSwitch.setOnCheckedChangeListener((v, on) -> {
            prefs.setAutoOn(on);
            AutoBrightnessService.start(this); // re-applies now; off just stops brightness changes
            refresh();
        });
        head.addView(autoSwitch);
        auto.addView(head);
        sunLine = Ui.text(this, "", 18, Ui.ACCENT, false);
        auto.addView(sunLine);
        holdLine = Ui.text(this, "", 16, Ui.WARN, false);
        holdLine.setVisibility(android.view.View.GONE);
        auto.addView(holdLine);
        resumeButton = Ui.button(this, "Follow the sun again now", v -> {
            AutoBrightnessService.resumeSun(this);
            refresh();
        });
        resumeButton.setVisibility(android.view.View.GONE);
        LinearLayout rr = Ui.row(this);
        rr.setPadding(0, Ui.dp(this, 8), 0, Ui.dp(this, 8));
        rr.addView(resumeButton);
        auto.addView(rr);
        locLine = Ui.text(this, "", 14, Ui.MUTED, false);
        locLine.setPadding(0, 0, 0, Ui.dp(this, 12));
        auto.addView(locLine);

        dayLabel = Ui.text(this, "", 16, Ui.TEXT, false);
        auto.addView(dayLabel);
        auto.addView(slider(prefs.dayLevel(), v -> { prefs.setDayLevel(v); label(); }));
        nightLabel = Ui.text(this, "", 16, Ui.TEXT, false);
        auto.addView(nightLabel);
        auto.addView(slider(prefs.nightLevel(), v -> { prefs.setNightLevel(v); label(); }));
        auto.addView(Ui.text(this,
                "Day level once the sun is 10° up, night level after dusk, and a smooth fade in between. "
                + "If you change brightness yourself (pull-down or sidebar), it keeps your level until "
                + "the truck turns off.",
                13, Ui.MUTED, false));
        label();
        root.addView(auto);

        // Steering wheel
        LinearLayout swc = Ui.card(this);
        swc.addView(Ui.title(this, "Steering wheel buttons"));
        swc.addView(Ui.text(this,
                "The guided test walks you through every button with the headlights off and on, and "
                + "sends the results to Claude. Live readings shows the raw button lines.", 15, Ui.MUTED, false));
        LinearLayout r = Ui.row(this);
        r.setPadding(0, Ui.dp(this, 12), 0, 0);
        r.addView(Ui.button(this, "Guided button test",
                v -> startActivity(new Intent(this, WizardActivity.class))), Ui.gapRight(this));
        r.addView(Ui.button(this, "Live readings",
                v -> startActivity(new Intent(this, DiagActivity.class))), Ui.gapRight(this));
        r.addView(Ui.button(this, "Wheel wiring check",
                v -> startActivity(new Intent(this, WiringActivity.class))));
        swc.addView(r);
        root.addView(swc);

        // Home screen
        LinearLayout home = Ui.card(this);
        home.addView(Ui.title(this, "Home screen"));
        final TextView homeLine = Ui.text(this, "", 15, Ui.MUTED, false);
        home.addView(homeLine);
        LinearLayout hr = Ui.row(this);
        hr.setPadding(0, Ui.dp(this, 12), 0, 0);
        final android.widget.Button homeButton = Ui.button(this, "", null);
        hr.addView(homeButton);
        home.addView(hr);
        root.addView(home);
        final Runnable showHome = new Runnable() {
            @Override public void run() {
                boolean on = HomeSetup.isOn(MainActivity.this);
                homeLine.setText(on ? "The Home key opens the Bubbie Truck home screen."
                        : "The Home key opens the original home screen.");
                homeButton.setText(on ? "Use the original home screen" : "Use the Bubbie Truck home screen");
            }
        };
        showHome.run();
        homeButton.setOnClickListener(v -> {
            homeButton.setEnabled(false);
            homeButton.setText("Working\u2026");
            final boolean wasOn = HomeSetup.isOn(this);
            new Thread(() -> {
                if (wasOn) HomeSetup.turnOff(getApplicationContext()); else HomeSetup.turnOn(getApplicationContext());
                runOnUiThread(() -> {
                    homeButton.setEnabled(true);
                    showHome.run();
                    boolean now = HomeSetup.isOn(this);
                    android.widget.Toast.makeText(this, now == wasOn ? "Failed: the home screen did not change. Try once more."
                            : now ? "Done: Home now opens the Bubbie Truck home screen."
                            : "Done: Home now opens the original home screen.", android.widget.Toast.LENGTH_LONG).show();
                });
            }).start();
        });

        // Back keeps CarPlay
        LinearLayout bg = Ui.card(this);
        bg.addView(Ui.title(this, "Back button on CarPlay"));
        final TextView bgLine = Ui.text(this, "", 15, Ui.MUTED, false);
        bg.addView(bgLine);
        LinearLayout bgr = Ui.row(this);
        bgr.setPadding(0, Ui.dp(this, 12), 0, 0);
        final android.widget.Button bgButton = Ui.button(this, "", null);
        bgr.addView(bgButton);
        bg.addView(bgr);
        root.addView(bg);
        final Runnable showBg = () -> {
            boolean on = BackGuard.wanted(MainActivity.this);
            bgLine.setText(on ? "Back on the CarPlay screen goes Home, so CarPlay stays connected."
                    : "Back on the CarPlay screen closes Car Link, which disconnects CarPlay.");
            bgButton.setText(on ? "Let Back close CarPlay" : "Keep CarPlay connected on Back");
        };
        showBg.run();
        bgButton.setOnClickListener(v -> {
            BackGuard.set(getApplicationContext(), !BackGuard.wanted(this));
            showBg.run();
        });

        // Top edge strip
        LinearLayout es = Ui.card(this);
        es.addView(Ui.title(this, "Swipe down from the top"));
        final TextView esLine = Ui.text(this, "", 15, Ui.MUTED, false);
        es.addView(esLine);
        LinearLayout esr = Ui.row(this);
        esr.setPadding(0, Ui.dp(this, 12), 0, 0);
        final android.widget.Button esButton = Ui.button(this, "", null);
        esr.addView(esButton);
        es.addView(esr);
        root.addView(es);
        final Runnable showEs = () -> {
            boolean on = EdgeStrip.wanted(MainActivity.this);
            esLine.setText(on ? "A swipe down from the very top edge opens the Bubbie Truck controls from any screen."
                    : "A swipe down from the top opens the seller's panel, as before.");
            esButton.setText(on ? "Use the seller's pull-down" : "Use the Bubbie Truck controls");
        };
        showEs.run();
        esButton.setOnClickListener(v -> {
            EdgeStrip.set(getApplicationContext(), !EdgeStrip.wanted(this));
            showEs.run();
        });

        // CarPlay fixes itself
        LinearLayout wd = Ui.card(this);
        wd.addView(Ui.title(this, "CarPlay fixes itself"));
        final TextView wdLine = Ui.text(this, "", 15, Ui.MUTED, false);
        wd.addView(wdLine);
        LinearLayout wdr = Ui.row(this);
        wdr.setPadding(0, Ui.dp(this, 12), 0, 0);
        final android.widget.Button wdButton = Ui.button(this, "", null);
        wdr.addView(wdButton);
        wd.addView(wdr);
        root.addView(wd);
        final Runnable showWd = () -> {
            boolean on = CarPlayWatchdog.wanted(MainActivity.this);
            wdLine.setText(on ? "When the iPhone is plugged in and CarPlay has not started after 45 seconds, Bubbie Truck "
                    + "restarts it by itself. It never restarts the whole unit without asking."
                    : "Off. CarPlay is only restarted when you tap Restart CarPlay.");
            wdButton.setText(on ? "Turn automatic fixing off" : "Turn automatic fixing on");
        };
        showWd.run();
        wdButton.setOnClickListener(v -> {
            CarPlayWatchdog.set(getApplicationContext(), !CarPlayWatchdog.wanted(this));
            showWd.run();
        });

        // Clock
        LinearLayout ck = Ui.card(this);
        ck.addView(Ui.title(this, "Clock"));
        final TextView ckLine = Ui.text(this, "", 15, Ui.MUTED, false);
        ck.addView(ckLine);
        LinearLayout ckr = Ui.row(this);
        ckr.setPadding(0, Ui.dp(this, 12), 0, 0);
        final android.widget.Button ckButton = Ui.button(this, "", null);
        ckr.addView(ckButton);
        ck.addView(ckr);
        root.addView(ck);
        final String pacific = "America/Los_Angeles";
        final Runnable showCk = () -> {
            java.util.TimeZone tz = java.util.TimeZone.getDefault();
            boolean isPacific = pacific.equals(tz.getID());
            ckLine.setText("The unit is set to " + tz.getDisplayName() + " (" + tz.getID() + "). It shows "
                    + android.text.format.DateFormat.format("h:mm a", new java.util.Date()) + ".");
            ckButton.setText(isPacific ? "Put the seller's time zone back" : "Set the clock to Pacific time");
        };
        showCk.run();
        ckButton.setOnClickListener(v -> {
            android.content.SharedPreferences sp = getSharedPreferences("clock", MODE_PRIVATE);
            String now = java.util.TimeZone.getDefault().getID();
            String want;
            if (pacific.equals(now)) want = sp.getString("original", "America/Chicago");
            else { want = pacific; if (!sp.contains("original")) sp.edit().putString("original", now).apply(); }
            try {
                ((android.app.AlarmManager) getSystemService(ALARM_SERVICE)).setTimeZone(want);
            } catch (Throwable err) {
                android.widget.Toast.makeText(this, "Failed: the unit refused the change (" + err.getMessage() + ")", android.widget.Toast.LENGTH_LONG).show();
                return;
            }
            ckButton.postDelayed(() -> {
                showCk.run();
                boolean ok = want.equals(java.util.TimeZone.getDefault().getID());
                android.widget.Toast.makeText(this, ok ? "Done: the clock is on " + java.util.TimeZone.getDefault().getDisplayName() + "."
                        : "Failed: the time zone did not change.", android.widget.Toast.LENGTH_LONG).show();
            }, 1200);
        });

        // Boot picture
        LinearLayout bp = Ui.card(this);
        bp.addView(Ui.title(this, "Boot picture"));
        bp.addView(Ui.text(this, "Show Cooper and Bubbie Truck when the unit powers on, in place of the seller's first picture. "
                + "The original is saved and can be put back.", 15, Ui.MUTED, false));
        LinearLayout bpr = Ui.row(this);
        bpr.setPadding(0, Ui.dp(this, 12), 0, 0);
        bpr.addView(Ui.button(this, "Boot picture", v -> startActivity(new Intent(this, BootPictureActivity.class))));
        bp.addView(bpr);
        root.addView(bp);

        // Seller extras
        LinearLayout sx = Ui.card(this);
        sx.addView(Ui.title(this, "Seller extras"));
        sx.addView(Ui.text(this, "Switch off the seller's app store and unused home screen skins, one at a time. "
                + "Each one comes back with a tap.", 15, Ui.MUTED, false));
        LinearLayout sxr = Ui.row(this);
        sxr.setPadding(0, Ui.dp(this, 12), 0, 0);
        sxr.addView(Ui.button(this, "Seller extras", v -> startActivity(new Intent(this, SellerExtrasActivity.class))));
        sx.addView(sxr);
        root.addView(sx);

        // Updates and remote
        LinearLayout upd = Ui.card(this);
        upd.addView(Ui.title(this, "Updates over wifi"));
        upd.addView(Ui.text(this,
                "Bubbie Truck updates from your repo over wifi. New versions wait for you to tap Install.",
                15, Ui.MUTED, false));
        String pending = new com.woody.trucktools.remote.UpdateManager(this).pendingName();
        if (pending != null) {
            upd.addView(Ui.text(this, "Version " + pending + " is ready to install.", 16, Ui.WARN, true));
        }
        LinearLayout ur = Ui.row(this);
        ur.setPadding(0, Ui.dp(this, 12), 0, 0);
        ur.addView(Ui.button(this, "Updates and remote",
                v -> startActivity(new Intent(this, UpdatesActivity.class))));
        upd.addView(ur);
        root.addView(upd);

        TextView ver = Ui.text(this, "Version " + BuildInfo.version(this), 12, Ui.MUTED, false);
        root.addView(ver);
        return scroll;
    }

    private void label() {
        dayLabel.setText("Day level: " + prefs.dayLevel());
        nightLabel.setText("Night level: " + prefs.nightLevel());
        refresh();
        if (prefs.autoOn()) AutoBrightnessService.start(this); // re-applies now
    }

    private interface IntConsumer { void accept(int v); }

    private SeekBar slider(int value, IntConsumer onDone) {
        SeekBar s = new SeekBar(this);
        s.setMax(100);
        s.setProgress(value);
        s.setMinimumHeight(Ui.dp(this, 48));
        s.setPadding(Ui.dp(this, 8), Ui.dp(this, 12), Ui.dp(this, 8), Ui.dp(this, 12));
        s.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar sb, int v, boolean user) {}
            @Override public void onStartTrackingTouch(SeekBar sb) {}
            @Override public void onStopTrackingTouch(SeekBar sb) { onDone.accept(sb.getProgress()); }
        });
        return s;
    }
}
