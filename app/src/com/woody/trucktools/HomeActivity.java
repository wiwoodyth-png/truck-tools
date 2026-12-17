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
        // If the original home screen was opened and left, take its task out of the home stack
        // again so the Home key keeps coming here.
        final android.content.Context app = getApplicationContext();
        new Thread(() -> HomeSetup.claim(app, false), "home-claim").start();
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
        status.setText(network() + "   •   Last trip: " + TripLog.lastTripLine(this)
                + String.format(java.util.Locale.US, "   •   %.0f mi logged", TripLog.totalMiles(this)));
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
        // Clean layout (0.6.0): info on the left; on the right one big CarPlay tile beside the
        // apps Woody uses most; a slim row of small buttons along the bottom for the rest.
        LinearLayout page = Ui.column(this);
        page.setBackgroundColor(Ui.BG);
        int pad = Ui.dp(this, 20);
        page.setPadding(pad, pad, pad, Ui.dp(this, 12));

        LinearLayout main = Ui.row(this);
        main.setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        page.addView(main);

        LinearLayout left = Ui.column(this);
        left.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f));
        left.setPadding(Ui.dp(this, 4), 0, pad, 0);
        LinearLayout brand = Ui.row(this);
        brand.setGravity(Gravity.CENTER_VERTICAL);
        ImageView logo = new ImageView(this);
        logo.setImageResource(R.drawable.bubbie_logo);
        int ls = Ui.dp(this, 32);
        brand.addView(logo, new LinearLayout.LayoutParams(ls, ls));
        TextView name = Ui.text(this, "Bubbie Truck", 17, Ui.MUTED, true);
        name.setPadding(Ui.dp(this, 10), 0, 0, 0);
        brand.addView(name);
        left.addView(brand);
        clock = Ui.text(this, "", 84, Ui.TEXT, false);
        clock.setPadding(0, Ui.dp(this, 18), 0, 0);
        left.addView(clock);
        date = Ui.text(this, "", 20, Ui.MUTED, false);
        left.addView(date);
        speed = Ui.text(this, "— mph", 44, Ui.ACCENT, true);
        speed.setPadding(0, Ui.dp(this, 28), 0, 0);
        left.addView(speed);
        View spacer = new View(this);
        left.addView(spacer, new LinearLayout.LayoutParams(1, 0, 1f));
        status = Ui.text(this, "", 15, Ui.MUTED, false);
        status.setOnClickListener(v -> {
            try { startActivity(new Intent(this, TripsActivity.class)); } catch (Exception ignored) { }
        });
        left.addView(status);
        main.addView(left);

        // Right: CarPlay big, then up to four favourites in a 2 x 2 grid.
        LinearLayout right = Ui.row(this);
        right.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 2.1f));
        PackageManager pm = getPackageManager();
        List<Tile> favs = new ArrayList<>();
        for (Tile t : favourites()) {
            if (t.pkg == null || pm.getLaunchIntentForPackage(t.pkg) != null) favs.add(t);
        }
        Tile hero = null;
        for (Tile t : favs) if ("com.syu.carlink".equals(t.pkg)) hero = t;
        if (hero != null) {
            favs.remove(hero);
            right.addView(tile(hero, true), new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1.15f));
        }
        LinearLayout grid = Ui.column(this);
        grid.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1.85f));
        for (int r = 0; r < 2; r++) {
            LinearLayout row = Ui.row(this);
            row.setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
            for (int i = r * 2; i < Math.min(favs.size(), r * 2 + 2); i++) {
                row.addView(tile(favs.get(i), false), new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f));
            }
            grid.addView(row);
        }
        right.addView(grid);
        main.addView(right);

        // Bottom: small buttons for everything else.
        LinearLayout dock = Ui.row(this);
        dock.setGravity(Gravity.CENTER_VERTICAL);
        dock.setPadding(0, Ui.dp(this, 10), 0, 0);
        dock.addView(small("Controls", () -> openControls()));
        dock.addView(small("All apps", () -> startActivity(new Intent(this, AppsActivity.class))));
        if (pm.getLaunchIntentForPackage("com.syu.eq") != null) dock.addView(small("Equalizer", () -> launch("com.syu.eq")));
        if (pm.getLaunchIntentForPackage("com.syu.settings") != null) dock.addView(small("Settings", () -> launch("com.syu.settings")));
        dock.addView(small("Bubbie Truck", () -> startActivity(new Intent(this, MainActivity.class))));
        View gap = new View(this);
        dock.addView(gap, new LinearLayout.LayoutParams(0, 1, 1f));
        dock.addView(small("Original home screen", () -> HomeSetup.openOriginal(this)));
        page.addView(dock);
        return page;
    }

    /**
     * The tiles on the right. Default is a guess at Woody's everyday apps; it can be changed
     * remotely without an update: settings put global bubbie_home_apps pkg1,pkg2,... (first
     * com.syu.carlink becomes the big tile).
     */
    private List<Tile> favourites() {
        List<Tile> out = new ArrayList<>();
        String list = null;
        try { list = android.provider.Settings.Global.getString(getContentResolver(), "bubbie_home_apps"); } catch (Exception ignored) { }
        if (list == null || list.trim().isEmpty()) {
            list = "com.syu.carlink,com.google.android.apps.maps,com.syu.bt,com.syu.radio,com.google.android.youtube";
        }
        PackageManager pm = getPackageManager();
        for (String pkg : list.split(",")) {
            pkg = pkg.trim();
            if (pkg.isEmpty()) continue;
            String label = pkg;
            if ("com.syu.carlink".equals(pkg)) label = "CarPlay";
            else if ("com.syu.bt".equals(pkg)) label = "Phone";
            else if ("com.syu.radio".equals(pkg)) label = "Radio";
            else {
                try { label = String.valueOf(pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0))); } catch (Exception ignored) { }
            }
            out.add(new Tile(label, pkg, null));
            if (out.size() >= 5) break;
        }
        return out;
    }

    private View tile(Tile t, boolean hero) {
        LinearLayout box = Ui.column(this);
        box.setGravity(Gravity.CENTER);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(Ui.CARD);
        bg.setCornerRadius(Ui.dp(this, 22));
        box.setBackground(bg);
        ImageView icon = new ImageView(this);
        Drawable d = null;
        try {
            if ("com.syu.carlink".equals(t.pkg)) d = getDrawable(R.drawable.ic_carplay);
            else if (t.pkg != null) d = getPackageManager().getApplicationIcon(t.pkg);
        } catch (Exception ignored) {
        }
        if (d != null) icon.setImageDrawable(d);
        int s = Ui.dp(this, hero ? 120 : 64);
        box.addView(icon, new LinearLayout.LayoutParams(s, s));
        TextView label = Ui.text(this, t.label, hero ? 26 : 19, Ui.TEXT, true);
        label.setGravity(Gravity.CENTER);
        label.setPadding(0, Ui.dp(this, hero ? 16 : 8), 0, 0);
        box.addView(label);
        box.setOnClickListener(v -> open(t));
        // Margins come from a wrapper so the weight set by the caller still applies.
        android.widget.FrameLayout wrap = new android.widget.FrameLayout(this);
        int m = Ui.dp(this, 7);
        wrap.setPadding(m, m, m, m);
        wrap.addView(box, new android.widget.FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        return wrap;
    }

    private View small(String text, Runnable r) {
        TextView b = Ui.text(this, text, 16, Ui.TEXT, false);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(Ui.CARD);
        bg.setCornerRadius(Ui.dp(this, 18));
        b.setBackground(bg);
        int h = Ui.dp(this, 16), v = Ui.dp(this, 9);
        b.setPadding(h, v, h, v);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(Ui.dp(this, 7), 0, Ui.dp(this, 7), 0);
        b.setLayoutParams(lp);
        b.setOnClickListener(x -> { try { r.run(); } catch (Exception ignored) { } });
        return b;
    }

    private void openControls() {
        startActivity(new Intent(this, ControlCenterActivity.class));
        overridePendingTransition(0, 0);
    }

    private float swipeStartY = -1;

    /** A swipe down anywhere on the home screen opens the control center. */
    @Override
    public boolean dispatchTouchEvent(android.view.MotionEvent e) {
        if (e.getAction() == android.view.MotionEvent.ACTION_DOWN) swipeStartY = e.getRawY();
        else if (e.getAction() == android.view.MotionEvent.ACTION_UP && swipeStartY >= 0
                && e.getRawY() - swipeStartY > Ui.dp(this, 120)) {
            swipeStartY = -1;
            openControls();
            return true;
        }
        return super.dispatchTouchEvent(e);
    }

    private void launch(String pkg) {
        Intent i = getPackageManager().getLaunchIntentForPackage(pkg);
        if (i != null) startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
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
