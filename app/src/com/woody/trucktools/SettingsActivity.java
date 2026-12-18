package com.woody.trucktools;

import android.app.Activity;
import android.app.AlertDialog;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.wifi.WifiInfo;
import android.net.wifi.WifiManager;
import android.os.Build;
import android.os.Bundle;
import android.os.StatFs;
import android.os.SystemClock;
import android.provider.Settings;
import android.text.format.DateFormat;
import android.view.Gravity;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.TimeZone;

/**
 * Our own Settings page: one screen of big rows, each showing its state and opening the right
 * place. It reuses what the app already has (equalizer, brightness, steering test, boot picture,
 * updates) and sends Wi-Fi to Android's own panel. Everything the seller's settings can do is
 * still one tap away on the last row, so nothing is lost if a row here falls short.
 */
public class SettingsActivity extends Activity {
    static final String SELLER = "com.syu.settings", SELLER_BT = "com.syu.bt", SELLER_STEER = "com.syu.steer";
    private static final String[][] ZONES = {
            {"Pacific (Los Angeles)", "America/Los_Angeles"},
            {"Mountain (Denver)", "America/Denver"},
            {"Arizona (Phoenix)", "America/Phoenix"},
            {"Central (Chicago)", "America/Chicago"},
            {"Eastern (New York)", "America/New_York"},
            {"Alaska (Anchorage)", "America/Anchorage"},
            {"Hawaii (Honolulu)", "Pacific/Honolulu"},
    };

    private final List<Runnable> refreshers = new ArrayList<>();
    private LinearLayout left, right;
    private int count;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(Ui.BG);
        LinearLayout root = Ui.column(this);
        int pad = Ui.dp(this, 20);
        root.setPadding(pad, pad, pad, pad);
        root.addView(Ui.text(this, "Settings", 30, Ui.TEXT, true));
        LinearLayout cols = Ui.row(this);
        cols.setGravity(Gravity.TOP);
        cols.setPadding(0, Ui.dp(this, 12), 0, 0);
        left = Ui.column(this);
        right = Ui.column(this);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1);
        lp.rightMargin = Ui.dp(this, 12);
        cols.addView(left, lp);
        cols.addView(right, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        root.addView(cols);
        scroll.addView(root);
        setContentView(scroll);

        row("Wi-Fi", this::wifiLine, this::openWifi);
        row("Bluetooth", this::btLine, this::openBluetooth);
        row("Phone (our own screen, new)", () -> "Dial pad and calls over Bluetooth. Not yet tried on the truck",
                () -> startActivity(new Intent(this, PhoneActivity.class)));
        row("Radio (our own screen, being fixed)", () -> "Did not drive the tuner on the truck yet. The Radio tile opens the seller's radio",
                () -> startActivity(new Intent(this, RadioActivity.class)));
        row("Sound and equalizer", () -> "Presets, bass, middle and treble for the JBL speakers",
                () -> startActivity(new Intent(this, EqActivity.class)));
        row("Screen brightness", () -> new Prefs(this).autoOn()
                        ? "Automatic: day level by day, night level after sunset"
                        : "Manual. Automatic day and night is off",
                () -> startActivity(new Intent(this, MainActivity.class)));
        row("Microphone", () -> "Which microphone the unit listens to, and its sensitivity (seller's switches, new here)",
                this::chooseMic);
        row("Date and time", this::clockLine, this::chooseClock);
        row("Steering wheel buttons", () -> "Button test, wiring check, our own button reader and learning",
                this::chooseSteering);
        row("CarPlay helpers", this::carPlayLine, this::chooseCarPlay);
        row("Boot picture", () -> "The picture shown when the unit powers on",
                () -> startActivity(new Intent(this, BootPictureActivity.class)));
        row("Engine reader (OBD2)", () -> ObdLog.status(this), this::chooseObd);
        row("Updates", () -> "Bubbie Truck " + BuildInfo.version(this),
                () -> startActivity(new Intent(this, UpdatesActivity.class)));
        row("Files", () -> "Unit storage and USB sticks: play, install an app file, delete",
                () -> startActivity(new Intent(this, FilesActivity.class)));
        row("Truck status", () -> "Memory, storage, Wi-Fi, CarPlay, versions and switches on one page",
                () -> startActivity(new Intent(this, StatusActivity.class)));
        row("About this unit", this::aboutLine, this::showAbout);
        row("All seller settings", () -> has(SELLER) ? "The original settings app, for anything not here"
                        : "The seller's settings app is not on this unit: opens Android's settings",
                this::openSeller);
    }

    @Override
    protected void onResume() {
        super.onResume();
        refresh();
    }

    private void refresh() {
        for (Runnable r : refreshers) r.run();
    }

    private interface Line { String get(); }

    private void row(String title, final Line line, final Runnable tap) {
        LinearLayout card = Ui.card(this);
        card.setMinimumHeight(Ui.dp(this, 92));
        card.addView(Ui.text(this, title, 22, Ui.TEXT, true));
        final TextView sub = Ui.text(this, "", 15, Ui.MUTED, false);
        sub.setPadding(0, Ui.dp(this, 4), 0, 0);
        card.addView(sub);
        card.setOnClickListener(v -> {
            try {
                tap.run();
            } catch (Throwable t) {
                say("That did not open (" + t.getMessage() + ").");
            }
        });
        Ui.press(card, 12);
        refreshers.add(() -> {
            try {
                sub.setText(line.get());
            } catch (Throwable t) {
                sub.setText("");
            }
        });
        (count++ % 2 == 0 ? left : right).addView(card);
    }

    // ---- Wi-Fi and Bluetooth ---------------------------------------------------------------

    private String wifiLine() {
        WifiManager w = (WifiManager) getApplicationContext().getSystemService(WIFI_SERVICE);
        if (w == null) return "Not available";
        if (!w.isWifiEnabled()) return "Off. Updates and reports wait until it is on";
        WifiInfo i = w.getConnectionInfo();
        String ssid = i == null ? null : i.getSSID();
        if (i == null || i.getNetworkId() == -1 || ssid == null || ssid.contains("unknown")) return "On, not connected";
        return "Connected to " + ssid.replace("\"", "");
    }

    private void openWifi() {
        if (!open(new Intent(Settings.ACTION_WIFI_SETTINGS))) openSeller();
    }

    private String btLine() {
        try {
            BluetoothAdapter a = BluetoothAdapter.getDefaultAdapter();
            if (a == null) return "Not available";
            if (!a.isEnabled()) return "Off";
            StringBuilder b = new StringBuilder();
            for (BluetoothDevice d : a.getBondedDevices()) {
                String n = d.getName();
                b.append(b.length() > 0 ? ", " : "").append(n != null ? n : d.getAddress());
            }
            return b.length() == 0 ? "On, no phone paired" : "On. Paired: " + b;
        } catch (Throwable t) {
            return "State unknown";
        }
    }

    /** Pairing lives in the seller's phone app on this unit; Android's page is the fallback. */
    private void openBluetooth() {
        Intent i = getPackageManager().getLaunchIntentForPackage(SELLER_BT);
        if (i != null && open(i)) return;
        if (!open(new Intent(Settings.ACTION_BLUETOOTH_SETTINGS))) openSeller();
    }

    // ---- Date and time ---------------------------------------------------------------------

    private String clockLine() {
        TimeZone tz = TimeZone.getDefault();
        return DateFormat.getTimeFormat(this).format(new Date()) + ", "
                + DateFormat.format("EEE d MMM yyyy", new Date()) + ". " + tz.getDisplayName(
                tz.inDaylightTime(new Date()), TimeZone.LONG, Locale.US);
    }

    private void chooseClock() {
        final boolean h24 = DateFormat.is24HourFormat(this);
        final List<String> labels = new ArrayList<>();
        String now = TimeZone.getDefault().getID();
        for (String[] z : ZONES) labels.add((z[1].equals(now) ? "● " : "") + z[0]);
        labels.add(h24 ? "Use a 12 hour clock" : "Use a 24 hour clock");
        labels.add("Android's date and time page");
        new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle("Time zone")
                .setItems(labels.toArray(new String[0]), (d, which) -> {
                    if (which < ZONES.length) setZone(ZONES[which][1]);
                    else if (which == ZONES.length) {
                        try {
                            Settings.System.putString(getContentResolver(), Settings.System.TIME_12_24, h24 ? "12" : "24");
                        } catch (Throwable t) {
                            say("The unit refused the change.");
                        }
                        refresh();
                    } else if (!open(new Intent(Settings.ACTION_DATE_SETTINGS))) openSeller();
                }).show();
    }

    private void setZone(final String id) {
        SharedPreferences sp = getSharedPreferences("clock", MODE_PRIVATE);
        if (!sp.contains("original")) sp.edit().putString("original", TimeZone.getDefault().getID()).apply();
        try {
            ((android.app.AlarmManager) getSystemService(ALARM_SERVICE)).setTimeZone(id);
        } catch (Throwable t) {
            say("Failed: the unit refused the change (" + t.getMessage() + ").");
            return;
        }
        left.postDelayed(() -> {
            refresh();
            say(id.equals(TimeZone.getDefault().getID()) ? "Done: the clock is on " + TimeZone.getDefault().getDisplayName() + "."
                    : "Failed: the time zone did not change.");
        }, 1200);
    }

    // ---- Steering, CarPlay, engine reader --------------------------------------------------

    private void chooseSteering() {
        final boolean seller = has(SELLER_STEER);
        List<String> items = new ArrayList<>();
        items.add("Guided button test");
        items.add("Live readings");
        items.add("Wheel wiring check");
        items.add(WheelKeys.on(this) ? "Our own button reader: ON (tap to switch off)"
                : "Our own button reader: OFF (tap to switch on; it also works with headlights on)");
        items.add("Learn the four buttons (headlights off)");
        if (seller) items.add("The seller's learning screen (not for Next and Previous)");
        new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle("Steering wheel buttons")
                .setItems(items.toArray(new String[0]), (d, which) -> {
                    if (which == 0) startActivity(new Intent(this, WizardActivity.class));
                    else if (which == 1) startActivity(new Intent(this, DiagActivity.class));
                    else if (which == 2) startActivity(new Intent(this, WiringActivity.class));
                    else if (which == 3) {
                        boolean now = !WheelKeys.on(this);
                        WheelKeys.set(this, now);
                        android.widget.Toast.makeText(this, now
                                ? "Own button reader on. Give it 5 seconds, then try the wheel buttons."
                                : "Own button reader off. The unit's learned buttons are back.",
                                android.widget.Toast.LENGTH_LONG).show();
                    } else if (which == 4) startActivity(new Intent(this, WheelLearnActivity.class));
                    else launch(SELLER_STEER);
                }).show();
    }

    private String carPlayLine() {
        return "Back keeps CarPlay alive: " + (BackGuard.wanted(this) ? "on" : "off")
                + ". Connecting screen: " + (CarPlayConnect.wanted(this) ? "on" : "off");
    }

    private void chooseCarPlay() {
        final boolean guard = BackGuard.wanted(this), screen = CarPlayConnect.wanted(this);
        final boolean stay = BackGuard.stayWanted(this);
        new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle("CarPlay helpers")
                .setItems(new String[]{
                        (guard ? "Turn off" : "Turn on") + ": Back acts as Home on the CarPlay screen",
                        (screen ? "Turn off" : "Turn on") + ": our connecting screen over Car Link",
                        (stay ? "Turn off" : "Turn on") + ": CarPlay stays in the background during talk to text and Siri",
                        "Restart CarPlay now"}, (d, which) -> {
                    if (which == 0) BackGuard.set(this, !guard);
                    else if (which == 1) {
                        try {
                            Settings.Global.putInt(getContentResolver(), "trucktools_connect_screen", screen ? 0 : 1);
                        } catch (Throwable t) {
                            say("The unit refused the change.");
                        }
                    } else if (which == 2) {
                        try {
                            Settings.Global.putInt(getContentResolver(), BackGuard.STAY, stay ? 0 : 1);
                        } catch (Throwable t) {
                            say("The unit refused the change.");
                        }
                    } else startActivity(new Intent(this, ControlCenterActivity.class).putExtra("run", "carplay"));
                    refresh();
                }).show();
    }

    /**
     * The seller's three microphone settings (read from com.syu.settings, 18 Dec 2026; not yet
     * tried on the truck): main update 172 = the external ("back") microphone switch, changed
     * with main cmd 172 [0 or 1]; main update 107 = microphone type (0 front, 1 rear; shown only);
     * Bluetooth update 32 = microphone sensitivity, changed with Bluetooth cmd 23 and the text
     * "0" or "1". Woody: callers cannot hear him on the two clip-on microphones. Each tap is one
     * reversible switch; nothing else is touched.
     */
    private void chooseMic() {
        final Toolkit tk = new Toolkit(this);
        final int[] v = {-1, -1, -1};
        tk.register(Toolkit.MODULE_MAIN, 172, (m, c, ints) -> { if (ints != null && ints.length > 0) v[0] = ints[0]; });
        tk.register(Toolkit.MODULE_MAIN, 107, (m, c, ints) -> { if (ints != null && ints.length > 0) v[1] = ints[0]; });
        tk.register(Fyt.MODULE_BT, 32, (m, c, ints) -> { if (ints != null && ints.length > 0) v[2] = ints[0]; });
        if (!tk.bind()) {
            say("The unit's core service is not on this unit.");
            return;
        }
        final AlertDialog d = new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle("Microphone")
                .setMessage("Reading the unit…")
                .setPositiveButton("Close", null)
                .setNeutralButton("Switch external microphone", null)
                .setNegativeButton("Switch sensitivity", null)
                .setOnDismissListener(x -> tk.unbind())
                .create();
        d.show();
        final android.os.Handler h = new android.os.Handler(android.os.Looper.getMainLooper());
        final Runnable show = new Runnable() {
            @Override public void run() {
                if (!d.isShowing()) return;
                d.setMessage("External (clip-on) microphone: " + (v[0] < 0 ? "not reported" : v[0] == 1 ? "ON" : "OFF")
                        + "\nMicrophone type: " + (v[1] < 0 ? "not reported" : v[1] == 0 ? "front (in the unit)" : "rear (" + v[1] + ")")
                        + "\nSensitivity: " + (v[2] < 0 ? "not reported" : v[2] == 0 ? "normal" : "high")
                        + "\n\nIf callers cannot hear you: switch one thing, make a test call or use Siri, "
                        + "and switch it back if it is worse. With CarPlay the iPhone always uses the "
                        + "car's microphone; that cannot be changed.");
                h.postDelayed(this, 700);
            }
        };
        h.postDelayed(show, 700);
        d.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener(x -> {
            if (v[0] < 0) { say("The unit did not report this switch."); return; }
            tk.cmd(Toolkit.MODULE_MAIN, 172, v[0] == 0 ? 1 : 0);
        });
        d.getButton(AlertDialog.BUTTON_NEGATIVE).setOnClickListener(x -> {
            if (v[2] < 0) { say("The unit did not report the sensitivity."); return; }
            tk.cmdFull(Fyt.MODULE_BT, 23, null, null, new String[]{v[2] != 0 ? "0" : "1"});
        });
    }

    private void chooseObd() {
        final boolean on = ObdLog.enabled(this);
        String where = ObdLog.target(this);
        String text = (where == null
                ? "No OBD2 adapter is paired, so nothing runs.\n\nTo use one: plug a Bluetooth ELM327 adapter into the "
                + "port under the dash, pair it on the Bluetooth page (its name usually has OBD in it, PIN 1234 or 0000), "
                + "and drive. Each trip then gets an engine log on the diagnostics site."
                : "Adapter: " + where + ".\n\nWhile a trip runs, engine speed, temperatures, fuel trims and trouble codes "
                + "are read every 5 seconds and sent with the trip.")
                + "\n\nIt only reads. It never clears codes or changes anything on the truck.";
        new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle("Engine reader (OBD2)")
                .setMessage(text)
                .setPositiveButton("Close", null)
                .setNeutralButton(on ? "Switch it off" : "Switch it on", (d, w) -> {
                    try {
                        Settings.Global.putInt(getContentResolver(), "trucktools_obd", on ? 0 : 1);
                        if (on) ObdLog.end();
                    } catch (Throwable t) {
                        say("The unit refused the change.");
                    }
                    refresh();
                }).show();
    }

    // ---- About -----------------------------------------------------------------------------

    private String aboutLine() {
        return "Bubbie Truck " + BuildInfo.version(this) + ", Android " + Build.VERSION.RELEASE
                + ", " + freeLine();
    }

    private String freeLine() {
        try {
            StatFs s = new StatFs(getFilesDir().getPath());
            return String.format(Locale.US, "%.1f GB free of %.1f GB",
                    s.getAvailableBytes() / 1e9, s.getTotalBytes() / 1e9);
        } catch (Throwable t) {
            return "storage unknown";
        }
    }

    private void showAbout() {
        String rescue = versionOf("com.woody.trucktools.rescue");
        long up = SystemClock.elapsedRealtime() / 60000;
        String text = "Bubbie Truck " + BuildInfo.version(this) + " (build " + versionCode(getPackageName()) + ")\n"
                + "Rescue " + (rescue == null ? "not installed" : rescue) + "\n"
                + "Android " + Build.VERSION.RELEASE + " (level " + Build.VERSION.SDK_INT + "), security patch "
                + Build.VERSION.SECURITY_PATCH + "\n"
                + "Unit " + Build.MANUFACTURER + " " + Build.MODEL + ", serial " + serial() + "\n"
                + "Seller build " + Build.DISPLAY + "\n"
                + "Storage " + freeLine() + "\n"
                + "On for " + (up / 60) + " h " + (up % 60) + " min\n"
                + UnitState.line();
        new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle("About this unit").setMessage(text).setPositiveButton("Close", null).show();
    }

    private static String serial() {
        try {
            String s = Build.getSerial();
            if (s != null && !s.isEmpty() && !"unknown".equals(s)) return s;
        } catch (Throwable ignored) {
        }
        return Build.SERIAL;
    }

    private String versionOf(String pkg) {
        try {
            return getPackageManager().getPackageInfo(pkg, 0).versionName;
        } catch (Exception e) {
            return null;
        }
    }

    private int versionCode(String pkg) {
        try {
            return getPackageManager().getPackageInfo(pkg, 0).versionCode;
        } catch (Exception e) {
            return 0;
        }
    }

    // ---- opening things --------------------------------------------------------------------

    private boolean has(String pkg) {
        return getPackageManager().getLaunchIntentForPackage(pkg) != null;
    }

    private boolean open(Intent i) {
        try {
            if (i.resolveActivity(getPackageManager()) == null) return false;
            startActivity(i);
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    private void launch(String pkg) {
        Intent i = getPackageManager().getLaunchIntentForPackage(pkg);
        if (i == null || !open(i)) say("That screen is not on this unit.");
    }

    private void openSeller() {
        Intent i = getPackageManager().getLaunchIntentForPackage(SELLER);
        if (i != null && open(i)) return;
        if (!open(new Intent(Settings.ACTION_SETTINGS))) say("No settings app answered.");
    }

    private void say(String s) {
        Toast.makeText(this, s, Toast.LENGTH_LONG).show();
    }
}
