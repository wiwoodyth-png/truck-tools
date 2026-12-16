package com.woody.trucktools;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.location.Location;
import android.location.LocationListener;
import android.location.LocationManager;
import android.net.ConnectivityManager;
import android.net.NetworkInfo;
import android.os.Bundle;
import android.text.format.DateFormat;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.Date;
import java.util.List;

/**
 * Woody's home screen, in place of the stock race-car launcher. Big tiles for the things he uses,
 * a clock, GPS speed and the brightness mode. Kept deliberately simple: a home screen that crashes
 * is worse than an ugly one, and TruckToolsApp puts the original home back if this one keeps
 * crashing.
 */
public class HomeActivity extends Activity {

    private static final long CYCLE_GAP_MS = 10 * 60 * 1000;
    private static long lastCycle;

    private TextView clock, date, speed, status;
    private LocationManager lm;

    private static final class Tile {
        final String label, pkg, special;
        Tile(String label, String pkg, String special) { this.label = label; this.pkg = pkg; this.special = special; }
    }

    // Packages read from Woody's unit on 16 Dec 2026. A tile whose app is missing is left out.
    private static final Tile[] TILES = {
            new Tile("CarPlay", "com.syu.carlink", null),
            new Tile("Maps", "com.google.android.apps.maps", null),
            new Tile("Phone", "com.syu.bt", null),
            new Tile("Radio", "com.syu.radio", null),
            new Tile("Bubbie Truck", null, "tools"),
            new Tile("All apps", null, "apps"),
            new Tile("Equalizer", "com.syu.eq", null),
            new Tile("Settings", "com.syu.settings", null),
    };

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        setContentView(build());
        AutoBrightnessService.start(this);
        long now = System.currentTimeMillis();
        if (now - lastCycle > CYCLE_GAP_MS) {
            lastCycle = now;
            com.woody.trucktools.remote.RemoteJob.schedule(this);
            new Thread(() -> com.woody.trucktools.remote.RemoteJob.cycle(getApplicationContext(), null),
                    "remote-cycle-home").start();
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        tick();
        registerReceiver(ticker, new IntentFilter(Intent.ACTION_TIME_TICK));
        startGps();
    }

    @Override
    protected void onPause() {
        try { unregisterReceiver(ticker); } catch (Exception ignored) { }
        stopGps();
        super.onPause();
    }

    @Override
    public void onBackPressed() {
        // Home has nowhere to go back to.
    }

    private final BroadcastReceiver ticker = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent i) { tick(); }
    };

    private void tick() {
        Date d = new Date();
        clock.setText(DateFormat.format(DateFormat.is24HourFormat(this) ? "H:mm" : "h:mm", d));
        date.setText(DateFormat.format("EEEE, MMMM d", d));
        Prefs p = new Prefs(this);
        String bright = p.autoOn() ? "Brightness follows the sun" : "Brightness: manual";
        status.setText(bright + "\n" + network() + "\nLast trip: " + TripLog.lastTripLine(this)
                + String.format(java.util.Locale.US, "\nLogged: %.0f mi", TripLog.totalMiles(this)));
    }

    private String network() {
        try {
            ConnectivityManager cm = (ConnectivityManager) getSystemService(CONNECTIVITY_SERVICE);
            NetworkInfo n = cm == null ? null : cm.getActiveNetworkInfo();
            return n != null && n.isConnected() ? "Online" : "Offline";
        } catch (Exception e) {
            return "";
        }
    }

    // ---- GPS speed --------------------------------------------------------------------------

    private final LocationListener gps = new LocationListener() {
        @Override public void onLocationChanged(Location l) {
            speed.setText(l.hasSpeed() ? Math.round(l.getSpeed() * 2.23694f) + " mph" : "— mph");
        }
        @Override public void onStatusChanged(String p, int s, Bundle e) { }
        @Override public void onProviderEnabled(String p) { }
        @Override public void onProviderDisabled(String p) { speed.setText("— mph"); }
    };

    @SuppressLint("MissingPermission")
    private void startGps() {
        try {
            lm = (LocationManager) getSystemService(LOCATION_SERVICE);
            if (lm != null) lm.requestLocationUpdates(LocationManager.GPS_PROVIDER, 1000, 0, gps);
        } catch (Exception e) {
            speed.setText("— mph");
        }
    }

    private void stopGps() {
        try { if (lm != null) lm.removeUpdates(gps); } catch (Exception ignored) { }
    }

    // ---- layout -----------------------------------------------------------------------------

    private View build() {
        LinearLayout root = Ui.row(this);
        root.setBackgroundColor(Ui.BG);
        root.setGravity(Gravity.TOP);
        int pad = Ui.dp(this, 20);
        root.setPadding(pad, pad, pad, pad);

        // Left: clock, date, speed, status, and the way back to the original home screen.
        LinearLayout left = Ui.column(this);
        left.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f));
        left.setPadding(0, 0, pad, 0);
        LinearLayout brand = Ui.row(this);
        brand.setGravity(Gravity.CENTER_VERTICAL);
        android.widget.ImageView logo = new android.widget.ImageView(this);
        logo.setImageResource(R.drawable.bubbie_logo);
        int ls = Ui.dp(this, 36);
        brand.addView(logo, new LinearLayout.LayoutParams(ls, ls));
        android.widget.TextView name = Ui.text(this, "Bubbie Truck", 18, Ui.MUTED, true);
        name.setPadding(Ui.dp(this, 10), 0, 0, 0);
        brand.addView(name);
        left.addView(brand);
        clock = Ui.text(this, "", 72, Ui.TEXT, true);
        left.addView(clock);
        date = Ui.text(this, "", 20, Ui.MUTED, false);
        left.addView(date);
        speed = Ui.text(this, "— mph", 40, Ui.ACCENT, true);
        speed.setPadding(0, Ui.dp(this, 24), 0, 0);
        left.addView(speed);
        status = Ui.text(this, "", 15, Ui.MUTED, false);
        status.setPadding(0, Ui.dp(this, 16), 0, 0);
        left.addView(status);
        status.setOnClickListener(v -> {
            try { startActivity(new android.content.Intent(this, TripsActivity.class)); } catch (Exception ignored) { }
        });
        View spacer = new View(this);
        left.addView(spacer, new LinearLayout.LayoutParams(1, 0, 1f));
        TextView original = Ui.text(this, "Original home screen", 15, Ui.MUTED, false);
        original.setPadding(0, Ui.dp(this, 12), 0, Ui.dp(this, 4));
        original.setOnClickListener(v -> HomeSetup.openOriginal(this));
        left.addView(original);
        root.addView(left);

        // Right: two rows of big tiles.
        LinearLayout grid = Ui.column(this);
        grid.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 2.2f));
        List<Tile> shown = new ArrayList<>();
        PackageManager pm = getPackageManager();
        for (Tile t : TILES) {
            if (t.pkg == null || pm.getLaunchIntentForPackage(t.pkg) != null) shown.add(t);
        }
        int perRow = (shown.size() + 1) / 2;
        for (int r = 0; r < 2; r++) {
            LinearLayout row = Ui.row(this);
            row.setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
            for (int i = r * perRow; i < Math.min(shown.size(), (r + 1) * perRow); i++) {
                row.addView(tile(shown.get(i)));
            }
            grid.addView(row);
        }
        root.addView(grid);
        return root;
    }

    private View tile(Tile t) {
        LinearLayout box = Ui.column(this);
        box.setGravity(Gravity.CENTER);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(Ui.CARD);
        bg.setCornerRadius(Ui.dp(this, 16));
        box.setBackground(bg);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f);
        int m = Ui.dp(this, 6);
        lp.setMargins(m, m, m, m);
        box.setLayoutParams(lp);

        ImageView icon = new ImageView(this);
        Drawable d = null;
        try {
            if (t.pkg != null) d = getPackageManager().getApplicationIcon(t.pkg);
            else if ("tools".equals(t.special)) d = getApplicationInfo().loadIcon(getPackageManager());
            else d = getDrawable(android.R.drawable.ic_dialog_dialer);
        } catch (Exception ignored) {
        }
        if (d != null) icon.setImageDrawable(d);
        int s = Ui.dp(this, 72);
        box.addView(icon, new LinearLayout.LayoutParams(s, s));
        TextView label = Ui.text(this, t.label, 20, Ui.TEXT, true);
        label.setGravity(Gravity.CENTER);
        label.setPadding(0, Ui.dp(this, 10), 0, 0);
        box.addView(label);
        box.setOnClickListener(v -> open(t));
        return box;
    }

    private void open(Tile t) {
        try {
            if ("tools".equals(t.special)) {
                startActivity(new Intent(this, MainActivity.class));
            } else if ("apps".equals(t.special)) {
                startActivity(new Intent(this, AppsActivity.class));
            } else {
                Intent i = getPackageManager().getLaunchIntentForPackage(t.pkg);
                if (i != null) startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            }
        } catch (Exception e) {
            android.widget.Toast.makeText(this, "Could not open " + t.label, android.widget.Toast.LENGTH_SHORT).show();
        }
    }
}
