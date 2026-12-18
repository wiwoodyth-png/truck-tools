package com.woody.trucktools;

import android.app.Activity;
import android.app.ActivityManager;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.net.wifi.WifiInfo;
import android.net.wifi.WifiManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.StatFs;
import android.os.SystemClock;
import android.provider.Settings;
import android.text.format.DateUtils;
import android.view.Gravity;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import com.woody.trucktools.remote.RemoteConfig;
import com.woody.trucktools.remote.Reporter;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileReader;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * "Truck status": everything worth knowing about the unit on one page, read fresh every few
 * seconds. Read-only: nothing here changes a setting.
 *
 * Memory comes from MemAvailable in /proc/meminfo. The total the unit advertises (4 GB) is
 * written by the seller and is not real, so the page shows what is free and says so.
 */
public class StatusActivity extends Activity {
    private final Handler handler = new Handler();
    private final Map<String, TextView> cards = new LinkedHashMap<>();
    private LinearLayout left, right;

    private final Runnable tick = new Runnable() {
        @Override public void run() {
            fill();
            handler.postDelayed(this, 3000);
        }
    };

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(Ui.BG);
        LinearLayout root = Ui.column(this);
        int pad = Ui.dp(this, 20);
        root.setPadding(pad, pad, pad, pad);
        root.addView(Ui.text(this, "Truck status", 30, Ui.TEXT, true));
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
        for (String t : new String[]{"CarPlay and phone", "Memory", "Wi-Fi", "Storage",
                "Updates and reports", "Versions", "Switches", "Unit"}) card(t);
    }

    private void card(String title) {
        LinearLayout c = Ui.card(this);
        c.addView(Ui.text(this, title, 20, Ui.TEXT, true));
        TextView body = Ui.text(this, "", 16, Ui.MUTED, false);
        body.setPadding(0, Ui.dp(this, 6), 0, 0);
        body.setLineSpacing(Ui.dp(this, 3), 1f);
        c.addView(body);
        cards.put(title, body);
        (cards.size() % 2 == 1 ? left : right).addView(c);
    }

    @Override
    protected void onResume() {
        super.onResume();
        handler.post(tick);
    }

    @Override
    protected void onPause() {
        super.onPause();
        handler.removeCallbacks(tick);
    }

    private void fill() {
        set("CarPlay and phone", carPlay());
        set("Memory", memory());
        set("Wi-Fi", wifi());
        set("Storage", storage());
        set("Updates and reports", updates());
        set("Versions", versions());
        set("Switches", switches());
        set("Unit", unit());
    }

    private void set(String card, String text) {
        try {
            cards.get(card).setText(text);
        } catch (Throwable ignored) {
        }
    }

    /** The whole page as text, for a report. */
    static String text(StatusActivity a) {
        return "CarPlay and phone\n" + a.carPlay() + "\n\nMemory\n" + a.memory() + "\n\nWi-Fi\n" + a.wifi()
                + "\n\nStorage\n" + a.storage() + "\n\nUpdates and reports\n" + a.updates()
                + "\n\nVersions\n" + a.versions() + "\n\nSwitches\n" + a.switches() + "\n\nUnit\n" + a.unit();
    }

    // ---- the lines -------------------------------------------------------------------------

    static String linkName(int s) {
        switch (s) {
            case 5: return "Connected";
            case 3: return "Not connected (idle)";
            case 4: return "Connecting";
            case 6:
            case 7: return "Handshake with the iPhone";
            case -1: return "Not heard from the unit's core service yet";
            default: return "State " + s;
        }
    }

    static String phoneName(int s) {
        switch (s) {
            case 0: return "No phone connected";
            case 1: return "Connecting";
            case 2: return "Phone connected, no call";
            case 3: return "Dialing";
            case 4: return "Ringing";
            case 5: return "On a call";
            case 6: return "Pairing";
            case 7: return "Conference call";
            case -1: return "Not heard from the unit's core service yet";
            default: return "State " + s;
        }
    }

    private String carPlay() {
        StringBuilder b = new StringBuilder();
        b.append("CarPlay: ").append(linkName(UnitState.linkState)).append('\n');
        b.append("Bluetooth phone: ").append(phoneName(UnitState.btPhone)).append('\n');
        try {
            BluetoothAdapter a = BluetoothAdapter.getDefaultAdapter();
            if (a == null) b.append("Bluetooth: not available\n");
            else if (!a.isEnabled()) b.append("Bluetooth: off\n");
            else {
                StringBuilder names = new StringBuilder();
                for (BluetoothDevice d : a.getBondedDevices()) {
                    names.append(names.length() > 0 ? ", " : "").append(d.getName() != null ? d.getName() : d.getAddress());
                }
                b.append("Paired: ").append(names.length() == 0 ? "nothing" : names).append('\n');
            }
        } catch (Throwable t) {
            b.append("Bluetooth: state unknown\n");
        }
        b.append("Ignition: ").append(UnitState.acc == 1 ? "on" : UnitState.acc == 0 ? "off" : "not heard yet").append('\n');
        String usb = CarPlayRecovery.usbDevices().trim();
        b.append("On the USB port: ");
        if (usb.isEmpty()) b.append("nothing");
        else if (usb.contains(" iphone")) b.append("the iPhone");
        else if (usb.contains(" storage")) b.append("a stick (CarPlay cannot connect while it is in)");
        else b.append(usb.replace("\n", "; "));
        return b.toString();
    }

    /** kB values from /proc/meminfo by name. */
    static Map<String, Long> meminfo(String text) {
        Map<String, Long> m = new LinkedHashMap<>();
        for (String l : text.split("\n")) {
            int c = l.indexOf(':');
            if (c < 0) continue;
            String v = l.substring(c + 1).trim().split(" ")[0];
            try {
                m.put(l.substring(0, c).trim(), Long.parseLong(v));
            } catch (NumberFormatException ignored) {
            }
        }
        return m;
    }

    private String memory() {
        Map<String, Long> m = meminfo(read("/proc/meminfo"));
        Long avail = m.get("MemAvailable"), total = m.get("MemTotal"), swapT = m.get("SwapTotal"), swapF = m.get("SwapFree");
        StringBuilder b = new StringBuilder();
        if (avail != null) b.append(String.format(Locale.US, "Free for apps right now: %d MB%n", avail / 1024));
        ActivityManager.MemoryInfo mi = new ActivityManager.MemoryInfo();
        try {
            ((ActivityManager) getSystemService(ACTIVITY_SERVICE)).getMemoryInfo(mi);
            b.append(mi.lowMemory ? "Android says memory is LOW\n"
                    : String.format(Locale.US, "Android starts closing apps below %d MB%n", mi.threshold / 1048576));
        } catch (Throwable ignored) {
        }
        if (swapT != null && swapT > 0 && swapF != null) {
            b.append(String.format(Locale.US, "Swap in use: %d of %d MB%n", (swapT - swapF) / 1024, swapT / 1024));
        }
        if (total != null) {
            b.append(String.format(Locale.US, "The unit claims %d MB in total", total / 1024));
            if (total == 4194304L) b.append(". That exact 4 GB figure is written by the seller and is not real");
        }
        return b.toString().trim();
    }

    private String wifi() {
        try {
            WifiManager w = (WifiManager) getApplicationContext().getSystemService(WIFI_SERVICE);
            if (w == null) return "Not available";
            if (!w.isWifiEnabled()) return "Off. Updates and reports wait until it is on";
            WifiInfo i = w.getConnectionInfo();
            if (i == null || i.getNetworkId() == -1) return "On, not connected";
            int rssi = i.getRssi(), bars = WifiManager.calculateSignalLevel(rssi, 5);
            int ip = i.getIpAddress();
            return "Connected to " + String.valueOf(i.getSSID()).replace("\"", "") + "\n"
                    + "Signal: " + bars + " of 4 bars (" + rssi + " dBm), " + i.getLinkSpeed() + " Mbps\n"
                    + String.format(Locale.US, "Address: %d.%d.%d.%d", ip & 255, (ip >> 8) & 255, (ip >> 16) & 255, (ip >> 24) & 255);
        } catch (Throwable t) {
            return "State unknown";
        }
    }

    private String storage() {
        StringBuilder b = new StringBuilder();
        List<String[]> parts = new ArrayList<>();
        parts.add(new String[]{"Apps and data", "/data"});
        parts.add(new String[]{"Android system", "/system"});
        parts.add(new String[]{"Cache", "/cache"});
        parts.add(new String[]{"Seller extras", "/oem"});
        List<File> roots = FilesActivity.roots();
        for (int i = 1; i < roots.size(); i++) parts.add(new String[]{"Stick " + roots.get(i).getName(), roots.get(i).getPath()});
        for (String[] p : parts) {
            try {
                if (!new File(p[1]).isDirectory()) continue;
                StatFs s = new StatFs(p[1]);
                if (s.getTotalBytes() <= 0) continue;
                b.append(p[0]).append(": ").append(FilesActivity.size(s.getAvailableBytes())).append(" free of ")
                        .append(FilesActivity.size(s.getTotalBytes())).append('\n');
            } catch (Throwable ignored) {
            }
        }
        return b.toString().trim();
    }

    private String updates() {
        RemoteConfig rc = new RemoteConfig(this);
        Reporter r = new Reporter(this);
        long last = rc.lastCheck();
        StringBuilder b = new StringBuilder();
        b.append("Last check: ").append(last == 0 ? "never" : DateUtils.getRelativeTimeSpanString(last,
                System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS)).append('\n');
        b.append(rc.lastStatus()).append('\n');
        b.append("Reports: ").append(r.canUpload() ? "on" : "off (no upload key on the unit yet)")
                .append(", ").append(r.queued()).append(" waiting to send\n");
        int hold = Settings.Global.getInt(getContentResolver(), "trucktools_rescue_stuck_min", 180);
        b.append(hold > 180 ? "An update is waiting for your Install tap (Rescue is holding back)"
                : "No update is waiting");
        String ch = Settings.Global.getString(getContentResolver(), "trucktools_channel");
        if (ch != null && !ch.isEmpty()) b.append("\nTest channel in use: ").append(ch);
        return b.toString();
    }

    private String version(String pkg) {
        try {
            android.content.pm.PackageInfo i = getPackageManager().getPackageInfo(pkg, 0);
            return i.versionName + " (" + i.versionCode + ")" + (i.applicationInfo.enabled ? "" : ", switched off");
        } catch (Exception e) {
            return "not installed";
        }
    }

    private String versions() {
        return "Bubbie Truck: " + version(getPackageName()) + "\n"
                + "Rescue: " + version("com.woody.trucktools.rescue") + "\n"
                + "Car Link (CarPlay): " + version("com.syu.carlink") + "\n"
                + "Core service (ms): " + version("com.syu.ms") + "\n"
                + "Android " + Build.VERSION.RELEASE + ", security patch " + Build.VERSION.SECURITY_PATCH + "\n"
                + "Seller build: " + Build.DISPLAY;
    }

    private String onOff(String key, int def) {
        return Settings.Global.getInt(getContentResolver(), key, def) != 0 ? "on" : "off";
    }

    private String switches() {
        String home = HomeSetup.currentHome(this);
        return "Our home screen: " + (HomeSetup.isOn(this) ? "on" : "off (" + home + ")") + "\n"
                + "Automatic brightness: " + (new Prefs(this).autoOn() ? "on" : "off") + "\n"
                + "Back keeps CarPlay alive: " + (BackGuard.wanted(this) ? "on" : "off") + "\n"
                + "CarPlay connecting screen: " + (CarPlayConnect.wanted(this) ? "on" : "off") + "\n"
                + "Automatic CarPlay recovery: " + onOff(CarPlayWatchdog.SWITCH, 1) + "\n"
                + "Pull-down edge strip: " + onOff(EdgeStrip.SWITCH, 1) + "\n"
                + "Engine reader (OBD2): " + (ObdLog.enabled(this) ? "on" : "off") + ", " + ObdLog.status(this);
    }

    private String unit() {
        long up = SystemClock.elapsedRealtime() / 60000;
        String temp = read("/sys/class/thermal/thermal_zone0/temp").trim();
        String t = "";
        try {
            double v = Double.parseDouble(temp);
            if (v > 1000) v /= 1000;
            if (v > 0 && v < 150) t = String.format(Locale.US, "%nChip temperature: %.0f °C (%.0f °F)", v, v * 9 / 5 + 32);
        } catch (Exception ignored) {
        }
        String load = read("/proc/loadavg").trim();
        int sp = load.indexOf(' ');
        return "On for " + (up / 60) + " h " + (up % 60) + " min\n"
                + "Clock: " + android.text.format.DateFormat.format("EEE d MMM yyyy, h:mm a", new java.util.Date())
                + " (" + java.util.TimeZone.getDefault().getID() + ")"
                + (sp > 0 ? "\nLoad: " + load.substring(0, sp) + " (above 3 means the chip is busy)" : "")
                + t;
    }

    static String read(String path) {
        StringBuilder b = new StringBuilder();
        try (BufferedReader r = new BufferedReader(new FileReader(path))) {
            String l;
            while ((l = r.readLine()) != null && b.length() < 20000) b.append(l).append('\n');
        } catch (Throwable ignored) {
        }
        return b.toString();
    }
}
