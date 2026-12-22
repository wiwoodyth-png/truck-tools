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
    private LinearLayout right;
    private TextView carplayLine;
    private final android.os.Handler ui = new android.os.Handler(android.os.Looper.getMainLooper());
    private boolean watching;

    /** Keeps the line under the CarPlay tile true: connected, connecting, or what is missing. */
    private final Runnable carplayWatch = new Runnable() {
        @Override public void run() {
            if (!watching) return;
            new Thread(() -> {
                String text;
                int color = Ui.MUTED;
                try {
                    int link = UnitState.linkState;
                    if (link == UnitState.LINK_UP) { text = "Connected"; color = Ui.GOOD; }
                    else if (link == 4 || link == 6 || link == 7) { text = "Connecting\u2026"; color = Ui.WARN; }
                    else {
                        String usb = CarPlayRecovery.usbDevices();
                        if (usb.contains(" iphone")) { text = "iPhone plugged in"; color = Ui.WARN; }
                        else if (usb.contains(" storage")) { text = "USB stick is on the port"; color = Ui.WARN; }
                        else text = "Plug in the iPhone";
                    }
                } catch (Throwable t) {
                    text = "";
                }
                final String show = text;
                final int c = color;
                ui.post(() -> {
                    if (carplayLine != null) { carplayLine.setText(show); carplayLine.setTextColor(c); }
                    if (watching) ui.postDelayed(carplayWatch, 3000);
                });
            }, "home-carplay-line").start();
        }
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
        // If the original home screen was opened and left, take its task out of the home stack
        // again so the Home key keeps coming here.
        final android.content.Context app = getApplicationContext();
        new Thread(() -> HomeSetup.claim(app, false), "home-claim").start();
        WhatsNew.maybeShow(this);
        if (right != null) fillTiles();   // an app may have been installed or removed meanwhile
        showSound();
        watching = true;
        ui.removeCallbacks(carplayWatch);
        carplayWatch.run();
        tick();
        registerReceiver(ticker, new IntentFilter(Intent.ACTION_TIME_TICK));
        startGps();
    }

    @Override
    protected void onPause() {
        watching = false;
        ui.removeCallbacks(carplayWatch);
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
        long sessionLeft = com.woody.trucktools.remote.UpdateManager.sessionUntil - System.currentTimeMillis();
        status.setText((sessionLeft > 0 ? "Remote session: " + (sessionLeft / 60_000L + 1) + " min left   •   " : "")
                + network() + "   •   Last trip: " + TripLog.lastTripLine(this)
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
        // Four sound buttons in the free space under the speed (Woody, 18 Dec 2026).
        LinearLayout sound = Ui.column(this);
        sound.setPadding(0, Ui.dp(this, 22), 0, 0);
        soundPills = new TextView[Equalizer.MODE_NAMES.length];
        for (int r = 0; r < 2; r++) {
            LinearLayout row = Ui.row(this);
            for (int k = 0; k < 2; k++) {
                final int which = r * 2 + k;
                TextView b = Ui.text(this, Equalizer.MODE_NAMES[which], 16, Ui.TEXT, true);
                b.setGravity(Gravity.CENTER);
                b.setMinHeight(Ui.dp(this, 50));
                b.setOnClickListener(v -> pickSound(which));
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
                lp.setMargins(k == 0 ? 0 : Ui.dp(this, 8), 0, 0, Ui.dp(this, 8));
                row.addView(b, lp);
                soundPills[which] = b;
            }
            sound.addView(row);
        }
        left.addView(sound);
        showSound();
        View spacer = new View(this);
        left.addView(spacer, new LinearLayout.LayoutParams(1, 0, 1f));
        status = Ui.text(this, "", 15, Ui.MUTED, false);
        status.setOnClickListener(v -> {
            try { startActivity(new Intent(this, TripsActivity.class)); } catch (Exception ignored) { }
        });
        left.addView(status);
        main.addView(left);

        // Right: CarPlay big, then the tiles Woody arranged (HomeTiles).
        right = Ui.row(this);
        right.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 2.1f));
        PackageManager pm = getPackageManager();
        fillTiles();
        main.addView(right);

        // Bottom: small buttons for everything else.
        LinearLayout dock = Ui.row(this);
        dock.setGravity(Gravity.CENTER_VERTICAL);
        dock.setPadding(0, Ui.dp(this, 10), 0, 0);
        dock.addView(small("Controls", () -> openControls()));
        dock.addView(small("All apps", () -> startActivity(new Intent(this, AppsActivity.class))));
        dock.addView(small("Equalizer", () -> HomeTiles.openEqualizer(this)));
        dock.addView(small("Settings", () -> startActivity(new Intent(this, SettingsActivity.class))));
        dock.addView(small("Bubbie Truck", () -> startActivity(new Intent(this, MainActivity.class))));
        dock.addView(small("Edit tiles", () -> editMenu(null)));
        final TextView[] flash = new TextView[1];
        flash[0] = (TextView) small(FlashLog.marked() ? "Flashing stopped" : "It's flashing", () -> {
            boolean now = FlashLog.mark(this);
            flash[0].setText(now ? "Flashing stopped" : "It's flashing");
            android.widget.Toast.makeText(this, now ? "Marked. Tap again when it stops." : "Marked as stopped.",
                    android.widget.Toast.LENGTH_SHORT).show();
        });
        dock.addView(flash[0]);
        View gap = new View(this);
        dock.addView(gap, new LinearLayout.LayoutParams(0, 1, 1f));
        dock.addView(small("Original home screen", () -> HomeSetup.openOriginal(this)));
        page.addView(dock);
        return page;
    }

    /** Draws the right side again from the saved tile list. */
    private void fillTiles() {
        right.removeAllViews();
        boolean hero = getPackageManager().getLaunchIntentForPackage(CarPlayRecovery.CARLINK) != null;
        if (hero) {
            right.addView(tile("app:" + CarPlayRecovery.CARLINK, true),
                    new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1.15f));
        }
        List<String> show = new ArrayList<>();
        for (String e : HomeTiles.load(this)) if (HomeTiles.usable(this, e)) show.add(e);
        LinearLayout grid = Ui.column(this);
        grid.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1.85f));
        int cols = show.size() <= 4 ? 2 : 3;
        int rows = Math.max(2, (show.size() + cols - 1) / cols);
        for (int r = 0; r < rows; r++) {
            LinearLayout row = Ui.row(this);
            row.setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
            for (int i = r * cols; i < r * cols + cols; i++) {
                View v = i < show.size() ? tile(show.get(i), false) : new View(this);
                row.addView(v, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f));
            }
            grid.addView(row);
        }
        if (show.isEmpty()) {
            TextView hint = Ui.text(this, "No tiles yet. Tap Edit tiles below to add some.", 18, Ui.MUTED, false);
            hint.setGravity(Gravity.CENTER);
            grid.addView(hint, 0);
        }
        right.addView(grid);
    }

    private View tile(final String entry, boolean hero) {
        boolean small = !hero && HomeTiles.load(this).size() > 4;
        LinearLayout box = Ui.column(this);
        box.setGravity(Gravity.CENTER);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(Ui.CARD);
        bg.setCornerRadius(Ui.dp(this, 22));
        box.setBackground(bg);
        int s = Ui.dp(this, hero ? 120 : small ? 52 : 64);
        Drawable d = hero ? getDrawable(R.drawable.ic_carplay) : HomeTiles.icon(this, entry);
        if (d != null) {
            ImageView icon = new ImageView(this);
            icon.setImageDrawable(d);
            box.addView(icon, new LinearLayout.LayoutParams(s, s));
        } else {
            // Quick action: a round badge with a short sign in it.
            TextView badge = Ui.text(this, HomeTiles.glyph(entry), small ? 20 : 24, Ui.BG, true);
            badge.setGravity(Gravity.CENTER);
            GradientDrawable round = new GradientDrawable();
            round.setShape(GradientDrawable.OVAL);
            round.setColor(Ui.ACCENT);
            badge.setBackground(round);
            box.addView(badge, new LinearLayout.LayoutParams(s, s));
        }
        final String name = hero ? "CarPlay" : HomeTiles.label(this, entry);
        TextView label = Ui.text(this, name, hero ? 26 : small ? 16 : 19, Ui.TEXT, true);
        label.setGravity(Gravity.CENTER);
        label.setMaxLines(1);
        label.setEllipsize(android.text.TextUtils.TruncateAt.END);
        label.setPadding(Ui.dp(this, 6), Ui.dp(this, hero ? 16 : 8), Ui.dp(this, 6), 0);
        box.addView(label);
        if (hero) {
            carplayLine = Ui.text(this, "", 17, Ui.MUTED, false);
            carplayLine.setGravity(Gravity.CENTER);
            carplayLine.setPadding(0, Ui.dp(this, 6), 0, 0);
            box.addView(carplayLine);
        }
        box.setOnClickListener(v -> HomeTiles.run(this, entry));
        Ui.press(box, 22);
        box.setOnLongClickListener(v -> { editMenu(hero ? null : entry); return true; });
        // Margins come from a wrapper so the weight set by the caller still applies.
        android.widget.FrameLayout wrap = new android.widget.FrameLayout(this);
        int m = Ui.dp(this, 7);
        wrap.setPadding(m, m, m, m);
        wrap.addView(box, new android.widget.FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        return wrap;
    }

    // ---- arranging the tiles ----------------------------------------------------------------

    /** Long press on a tile (entry) or the Edit tiles button (null). */
    private void editMenu(final String entry) {
        final List<String> tiles = HomeTiles.load(this);
        final int at = entry == null ? -1 : tiles.indexOf(entry);
        final List<String> names = new ArrayList<>();
        final List<Runnable> does = new ArrayList<>();
        if (at >= 0) {
            if (at > 0) { names.add("Move earlier"); does.add(() -> { tiles.remove(at); tiles.add(at - 1, entry); saved(tiles, "Moved"); }); }
            if (at < tiles.size() - 1) { names.add("Move later"); does.add(() -> { tiles.remove(at); tiles.add(at + 1, entry); saved(tiles, "Moved"); }); }
            names.add("Remove this tile"); does.add(() -> { tiles.remove(at); saved(tiles, "Removed. Add it back any time with Edit tiles."); });
        }
        names.add("Add a tile"); does.add(this::addPicker);
        names.add("Back to the starting tiles"); does.add(() -> { HomeTiles.reset(this); fillTiles(); toast("Starting tiles are back"); });
        new android.app.AlertDialog.Builder(this)
                .setTitle(at >= 0 ? HomeTiles.label(this, entry) : "Home screen tiles")
                .setAdapter(bigRows(names), (d, which) -> does.get(which).run())
                .setNegativeButton("Close", null)
                .show();
    }

    /** Menu rows big enough to hit from the driver's seat. */
    private android.widget.ListAdapter bigRows(List<String> names) {
        return new android.widget.ArrayAdapter<String>(this, android.R.layout.simple_list_item_1, names) {
            @Override public View getView(int pos, View old, ViewGroup parent) {
                TextView t = (TextView) super.getView(pos, old, parent);
                t.setTextSize(21);
                t.setMinHeight(Ui.dp(HomeActivity.this, 62));
                t.setPadding(Ui.dp(HomeActivity.this, 26), 0, Ui.dp(HomeActivity.this, 26), 0);
                return t;
            }
        };
    }

    private void saved(List<String> tiles, String say) {
        HomeTiles.save(this, tiles);
        fillTiles();
        toast(say);
    }

    private void toast(String s) {
        android.widget.Toast.makeText(this, s, android.widget.Toast.LENGTH_SHORT).show();
    }

    /** Quick actions first, then every app with an icon, minus what is already on the screen. */
    private void addPicker() {
        final List<String> tiles = HomeTiles.load(this);
        if (tiles.size() >= HomeTiles.MAX) {
            toast("The screen is full (" + HomeTiles.MAX + " tiles). Remove one first.");
            return;
        }
        final List<String> entries = new ArrayList<>();
        final List<String> names = new ArrayList<>();
        for (String[] a : HomeTiles.ACTIONS) {
            String e = "act:" + a[0];
            if (!tiles.contains(e)) { entries.add(e); names.add("Quick: " + a[1]); }
        }
        PackageManager pm = getPackageManager();
        Intent q = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
        List<String[]> apps = new ArrayList<>();
        try {
            for (android.content.pm.ResolveInfo ri : pm.queryIntentActivities(q, 0)) {
                String pkg = ri.activityInfo.packageName;
                String e = "app:" + pkg;
                if (tiles.contains(e) || CarPlayRecovery.CARLINK.equals(pkg) || getPackageName().equals(pkg)) continue;
                boolean dup = false;
                for (String[] x : apps) if (x[0].equals(e)) dup = true;
                if (!dup) apps.add(new String[] {e, HomeTiles.label(this, e)});
            }
        } catch (Exception ignored) {
        }
        java.util.Collections.sort(apps, (x, y) -> x[1].compareToIgnoreCase(y[1]));
        for (String[] x : apps) { entries.add(x[0]); names.add(x[1]); }
        new android.app.AlertDialog.Builder(this)
                .setTitle("Add a tile")
                .setAdapter(bigRows(names), (d, which) -> {
                    tiles.add(entries.get(which));
                    saved(tiles, "Added " + names.get(which).replace("Quick: ", ""));
                })
                .setNegativeButton("Close", null)
                .show();
    }

    private TextView[] soundPills;

    private void showSound() {
        if (soundPills == null) return;
        int on = -1;
        try { on = Equalizer.mode(this); } catch (Throwable ignored) { }
        for (int i = 0; i < soundPills.length; i++) {
            GradientDrawable bg = new GradientDrawable();
            bg.setColor(i == on ? Ui.ACCENT : Ui.CARD);
            bg.setCornerRadius(Ui.dp(this, 16));
            soundPills[i].setBackground(bg);
            soundPills[i].setTextColor(i == on ? 0xFF000000 : Ui.TEXT);
        }
    }

    private void pickSound(final int which) {
        final Context app = getApplicationContext();
        new Thread(() -> {
            String problem;
            try { problem = Equalizer.setMode(app, which); } catch (Throwable t) { problem = "Could not change the sound."; }
            final String say = problem;
            ui.post(() -> {
                showSound();
                toast(say != null ? say : which == Equalizer.MODE_PODCAST
                        ? "Podcast: voice in step with the picture, equalizer off"
                        : Equalizer.MODE_NAMES[which] + " sound on");
            });
        }, "sound-mode").start();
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
        Ui.press(b, 18);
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
        BackVeto.allow();   // a launch asked for by us or the driver
        Intent i = getPackageManager().getLaunchIntentForPackage(pkg);
        if (i != null) startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
    }
}
