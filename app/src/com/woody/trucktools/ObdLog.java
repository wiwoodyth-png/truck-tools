package com.woody.trucktools;

import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothSocket;
import android.content.Context;
import android.content.SharedPreferences;
import android.provider.Settings;
import android.util.Log;

import com.woody.trucktools.remote.Reporter;

import java.io.Closeable;
import java.io.File;
import java.io.FileWriter;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * Engine log. While a trip is running and a Bluetooth OBD2 adapter (ELM327 kind) is paired with
 * the unit, reads engine speed, road speed, temperatures, fuel trims and trouble codes every few
 * seconds and queues an obd-<stamp>.txt report next to the trip report, in the format the
 * diagnostics site expects (truck-tools-reports, site/README.md).
 *
 * With no adapter paired this class does nothing at all: no thread, no Bluetooth call beyond
 * reading the list of paired devices. It only ever reads from the truck (see Obd).
 *
 * The adapter is the paired device whose name looks like an OBD adapter, or the one whose address
 * is in the global setting trucktools_obd_mac. A Wi-Fi adapter or a test server can be named in
 * trucktools_obd_tcp as host:port. Off switch: settings put global trucktools_obd 0.
 */
final class ObdLog {
    private static final String TAG = "TruckTools";
    private static final UUID SPP = UUID.fromString("00001101-0000-1000-8000-00805F9B34FB");
    private static final Pattern NAMES = Pattern.compile(
            "(?i).*(obd|elm|v-?link|veepeak|vgate|icar|konnwei|scan ?tool|bluedriver|carista|panlong|bafx).*");
    private static final long EVERY_MS = 5000;
    private static final long[] TRY_AFTER_MS = {5_000, 40_000, 120_000, 300_000};
    private static final long MAX_BYTES = 1_500_000;

    private static volatile ObdLog running;
    private static volatile String status = "";

    private final Context ctx;
    private final String tripStamp;
    private final Thread thread;
    private volatile boolean stop;
    private volatile Closeable link;
    private File file;
    private String vin = "", codes = "", pending = "", odo = "", adapterLine = "";
    private int rows;

    private ObdLog(Context ctx, String tripStamp) {
        this.ctx = ctx.getApplicationContext();
        this.tripStamp = tripStamp;
        this.thread = new Thread(this::work, "obd-log");
    }

    private static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences("obd", Context.MODE_PRIVATE);
    }

    /** One line for the Settings screen. */
    static String status(Context c) {
        if (!enabled(c)) return "Switched off";
        if (running != null && !status.isEmpty()) return status;
        String where = target(c);
        if (where == null) return "No OBD2 adapter paired. Nothing runs until one is.";
        String last = prefs(c).getString("last", "");
        return "Adapter: " + where + (last.isEmpty() ? ". No engine data read yet." : ". Last: " + last);
    }

    static boolean enabled(Context c) {
        return Settings.Global.getInt(c.getContentResolver(), "trucktools_obd", 1) != 0;
    }

    /** The adapter this unit would use, as text, or null when there is none. Starts nothing. */
    static String target(Context c) {
        String tcp = Settings.Global.getString(c.getContentResolver(), "trucktools_obd_tcp");
        if (tcp != null && tcp.contains(":")) return tcp;
        BluetoothDevice d = device(c);
        if (d == null) return null;
        String n = null;
        try {
            n = d.getName();
        } catch (Exception ignored) {
        }
        return n != null ? n : d.getAddress();
    }

    private static BluetoothDevice device(Context c) {
        try {
            BluetoothAdapter a = BluetoothAdapter.getDefaultAdapter();
            if (a == null || !a.isEnabled()) return null;
            String mac = Settings.Global.getString(c.getContentResolver(), "trucktools_obd_mac");
            for (BluetoothDevice d : a.getBondedDevices()) {
                if (mac != null && mac.equalsIgnoreCase(d.getAddress())) return d;
            }
            for (BluetoothDevice d : a.getBondedDevices()) {
                String n = d.getName();
                if (n != null && NAMES.matcher(n).matches()) return d;
            }
        } catch (Throwable t) {
            Log.w(TAG, "obd: cannot read paired devices: " + t);
        }
        return null;
    }

    /** A trip started. Does nothing unless an adapter is paired. */
    static synchronized void begin(Context c, String tripStamp) {
        try {
            recover(c);
            if (running != null || !enabled(c) || target(c) == null) return;
            ObdLog l = new ObdLog(c, tripStamp);
            running = l;
            status = "Looking for the adapter";
            l.thread.start();
        } catch (Throwable t) {
            Log.w(TAG, "obd begin failed", t);
        }
    }

    /** The trip ended: stop reading and queue what was read. Safe to call any time. */
    static synchronized void end() {
        ObdLog l = running;
        if (l == null) return;
        running = null;
        l.stop = true;
        close(l.link);
        l.thread.interrupt();
    }

    /** Queues engine logs left behind by a power cut. Called when the service starts. */
    static void recover(Context c) {
        File[] left = dir(c).listFiles();
        if (left == null) return;
        for (File f : left) {
            ObdLog l = running;
            if (l != null && f.equals(l.file)) continue;
            try {
                if (f.length() > 0 && f.getName().endsWith(".part")) {
                    String name = f.getName().replace(".part", ".txt");
                    new Reporter(c).queue(name, new String(java.nio.file.Files.readAllBytes(f.toPath()), "UTF-8")
                            + "\n(ended by power off, recovered at next start)\n");
                }
            } catch (Throwable t) {
                Log.w(TAG, "obd recover failed", t);
            }
            f.delete();
        }
    }

    private static File dir(Context c) {
        File d = new File(c.getFilesDir(), "obd");
        if (!d.isDirectory()) d.mkdirs();
        return d;
    }

    private static void close(Closeable c) {
        try {
            if (c != null) c.close();
        } catch (Exception ignored) {
        }
    }

    private void work() {
        long began = System.currentTimeMillis();
        try {
            for (int attempt = 0; attempt < TRY_AFTER_MS.length && !stop; attempt++) {
                sleepUntil(began + TRY_AFTER_MS[attempt]);
                if (stop) break;
                try {
                    session();
                } catch (Throwable t) {
                    status = "Adapter not answering (" + t.getMessage() + ")";
                    Log.i(TAG, "obd: " + t);
                } finally {
                    close(link);
                    link = null;
                }
                if (rows > 0) break;              // it worked and then ended (trip over or link lost)
            }
        } finally {
            finish();
            if (running == this) running = null;
        }
    }

    private void sleepUntil(long t) {
        long d = t - System.currentTimeMillis();
        if (d <= 0) return;
        try {
            Thread.sleep(d);
        } catch (InterruptedException ignored) {
        }
    }

    private void session() throws Exception {
        InputStream in;
        OutputStream out;
        String tcp = Settings.Global.getString(ctx.getContentResolver(), "trucktools_obd_tcp");
        if (tcp != null && tcp.contains(":")) {
            Socket s = new Socket();
            link = s;
            int colon = tcp.lastIndexOf(':');
            s.connect(new InetSocketAddress(tcp.substring(0, colon), Integer.parseInt(tcp.substring(colon + 1))), 8000);
            in = s.getInputStream();
            out = s.getOutputStream();
            adapterLine = tcp;
        } else {
            BluetoothDevice d = device(ctx);
            if (d == null) throw new java.io.IOException("adapter no longer paired");
            BluetoothSocket s = d.createInsecureRfcommSocketToServiceRecord(SPP);
            link = s;
            s.connect();
            in = s.getInputStream();
            out = s.getOutputStream();
            adapterLine = d.getName() + " " + d.getAddress();
        }
        Obd.Elm elm = new Obd.Elm(in, out);
        elm.setUp();
        adapterLine += " (" + elm.adapter + ")";
        status = "Adapter connected, waiting for the engine";
        while (!stop && !elm.findTruck()) {
            Thread.sleep(15_000);     // key on, engine computer still asleep, or adapter not plugged in
        }
        if (stop) return;
        vin = elm.vin();
        codes = join(elm.codes(3));
        pending = join(elm.codes(7));
        double o = elm.read(Obd.ODOMETER);
        odo = Obd.cell(o, 0);
        SimpleDateFormat clock = new SimpleDateFormat("HH:mm:ss", Locale.US);
        file = new File(dir(ctx), "obd-" + tripStamp + ".part");
        write(header() + "\n" + Obd.HEADER + "\n", false);
        while (!stop && file.length() < MAX_BYTES) {
            long t = System.currentTimeMillis();
            String row = elm.row(clock.format(new Date(t)));
            if (row.replace(",", "").length() <= 8) {       // only the time: the engine went quiet
                if (!elm.findTruck()) break;
                continue;
            }
            write(row + "\n", true);
            rows++;
            status = "Reading the engine (" + rows + " readings this trip)";
            sleepUntil(t + EVERY_MS);
        }
    }

    private String header() {
        return "OBD " + tripStamp + "\n"
                + "trip trip-" + tripStamp + "\n"
                + "vin " + vin + "\n"
                + (odo.isEmpty() ? "" : "odometer_mi " + odo + "\n")
                + "codes " + (codes.isEmpty() ? "none" : codes) + "\n"
                + "pending " + (pending.isEmpty() ? "none" : pending) + "\n"
                + "adapter " + adapterLine + "\n"
                + "read by Bubbie Truck " + BuildInfo.version(ctx)
                + "; fuel_rate_gph is worked out from air flow when the engine does not report it\n";
    }

    private static String join(List<String> l) {
        StringBuilder b = new StringBuilder();
        for (String s : l) b.append(b.length() > 0 ? "," : "").append(s);
        return b.toString();
    }

    private void write(String s, boolean append) {
        try (FileWriter w = new FileWriter(file, append)) {
            w.write(s);
        } catch (Exception e) {
            Log.w(TAG, "obd write failed: " + e);
        }
    }

    private void finish() {
        try {
            if (file == null || !file.isFile()) return;
            if (rows > 0) {
                String text = new String(java.nio.file.Files.readAllBytes(file.toPath()), "UTF-8");
                new Reporter(ctx).queue("obd-" + tripStamp + ".txt", text);
                String line = new SimpleDateFormat("EEE d MMM h:mm a", Locale.US).format(new Date())
                        + ", " + rows + " readings, codes " + (codes.isEmpty() ? "none" : codes)
                        + (pending.isEmpty() ? "" : ", pending " + pending);
                prefs(ctx).edit().putString("last", line).putString("vin", vin).apply();
                Log.i(TAG, "obd log queued: " + line);
            }
            file.delete();
        } catch (Throwable t) {
            Log.w(TAG, "obd finish failed", t);
        }
    }
}
