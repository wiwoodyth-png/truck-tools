package com.woody.trucktools;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Talks to an ELM327 style OBD2 adapter over any pair of streams, and turns its text replies into
 * numbers. No Android classes here, so the parser runs in a plain Java test with canned replies
 * (app/test/obd). ObdLog owns the Bluetooth side and the report file.
 *
 * Only read requests are ever sent: mode 01 (live values), 03 and 07 (stored and pending codes),
 * 09 02 (VIN). Nothing is cleared or written to the truck (mode 04 is never sent).
 */
final class Obd {
    private Obd() {}

    static final double NONE = Double.NaN;

    // Mode 01 values this app reads.
    static final int RPM = 0x0C, SPEED = 0x0D, COOLANT = 0x05, INTAKE = 0x0F, LOAD = 0x04,
            MAF = 0x10, STFT1 = 0x06, LTFT1 = 0x07, STFT2 = 0x08, LTFT2 = 0x09, VOLTS = 0x42,
            FUEL_RATE = 0x5E, ODOMETER = 0xA6;

    /** The column order of the report (see truck-tools-reports site/README.md). */
    static final String HEADER =
            "time,rpm,speed_mph,coolant_f,intake_f,load_pct,maf_gps,stft1,ltft1,stft2,ltft2,volts,fuel_rate_gph";
    static final int[] COLUMNS = {RPM, SPEED, COOLANT, INTAKE, LOAD, MAF, STFT1, LTFT1, STFT2, LTFT2,
            VOLTS, FUEL_RATE};

    /**
     * The data bytes of every answer in an adapter reply, one byte array per control unit that
     * answered. Copes with spaces on or off, the echo of the request, "SEARCHING...", and the
     * numbered lines of a long (multi frame) answer ("0: 49 02 01 ...", "1: ...").
     */
    static List<int[]> frames(String reply) {
        List<int[]> out = new ArrayList<>();
        if (reply == null) return out;
        StringBuilder multi = null;
        for (String raw : reply.split("[\r\n]+")) {
            String line = raw.trim().toUpperCase(Locale.US);
            if (line.isEmpty()) continue;
            int colon = line.indexOf(':');
            if (colon >= 0 && colon <= 2) {              // "0: 49 02 01 31 47 31"
                String hex = line.substring(colon + 1).replace(" ", "");
                if (!isHex(hex)) continue;
                if (line.charAt(0) == '0' && colon == 1 && multi != null && multi.length() > 0) {
                    out.add(bytes(multi.toString()));    // a second unit's long answer starts
                    multi = new StringBuilder();
                }
                if (multi == null) multi = new StringBuilder();
                multi.append(hex);
                continue;
            }
            String hex = line.replace(" ", "");
            if (!isHex(hex) || hex.length() < 4 || hex.length() % 2 != 0) continue; // length line, words
            out.add(bytes(hex));
        }
        if (multi != null && multi.length() >= 2) out.add(bytes(multi.toString()));
        return out;
    }

    private static boolean isHex(String s) {
        if (s.isEmpty()) return false;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (!((c >= '0' && c <= '9') || (c >= 'A' && c <= 'F'))) return false;
        }
        return true;
    }

    private static int[] bytes(String hex) {
        int[] b = new int[hex.length() / 2];
        for (int i = 0; i < b.length; i++) b[i] = Integer.parseInt(hex.substring(2 * i, 2 * i + 2), 16);
        return b;
    }

    /** The data bytes after "41 pid" from the first unit that answered, or null. */
    static int[] data(String reply, int pid) {
        for (int[] f : frames(reply)) {
            if (f.length >= 3 && f[0] == 0x41 && f[1] == pid) {
                int[] d = new int[f.length - 2];
                System.arraycopy(f, 2, d, 0, d.length);
                return d;
            }
        }
        return null;
    }

    /** One mode 01 value in the report's units (mph, Fahrenheit, percent, g/s, volts, gal/h). */
    static double value(String reply, int pid) {
        int[] d = data(reply, pid);
        if (d == null) return NONE;
        switch (pid) {
            case RPM: return d.length < 2 ? NONE : (d[0] * 256 + d[1]) / 4.0;
            case SPEED: return d[0] * 0.621371;
            case COOLANT:
            case INTAKE: return (d[0] - 40) * 9 / 5.0 + 32;
            case LOAD: return d[0] * 100 / 255.0;
            case MAF: return d.length < 2 ? NONE : (d[0] * 256 + d[1]) / 100.0;
            case STFT1:
            case LTFT1:
            case STFT2:
            case LTFT2: return (d[0] - 128) * 100 / 128.0;
            case VOLTS: return d.length < 2 ? NONE : (d[0] * 256 + d[1]) / 1000.0;
            case FUEL_RATE: return d.length < 2 ? NONE : (d[0] * 256 + d[1]) / 20.0 * 0.264172;
            case ODOMETER:
                return d.length < 4 ? NONE
                        : (((long) d[0] << 24) | (d[1] << 16) | (d[2] << 8) | d[3]) / 10.0 * 0.621371;
            default: return NONE;
        }
    }

    /** Gallons per hour worked out from air flow, for engines that do not report fuel rate. */
    static double fuelFromMaf(double mafGps) {
        if (Double.isNaN(mafGps)) return NONE;
        return mafGps / 14.7 / 2819.0 * 3600;   // 14.7 parts air to 1 fuel, 2819 g per gallon
    }

    /**
     * Which of the 32 values after {@code base} the engine supports, from the answer to
     * 01 00 / 01 20 / 01 40 / 01 60 / 01 80 / 01 A0. Every unit that answered counts.
     */
    static void supported(String reply, int base, Set<Integer> into) {
        for (int[] f : frames(reply)) {
            if (f.length < 6 || f[0] != 0x41 || f[1] != base) continue;
            for (int i = 0; i < 32; i++) {
                if ((f[2 + i / 8] & (0x80 >> (i % 8))) != 0) into.add(base + i + 1);
            }
        }
    }

    /**
     * Trouble codes from a mode 03 (stored) or 07 (pending) answer. {@code can} says the truck
     * speaks CAN, where a count byte follows the 43 / 47; older protocols have none.
     */
    static List<String> codes(String reply, int mode, boolean can) {
        Set<String> out = new LinkedHashSet<>();
        int head = 0x40 + mode;
        for (int[] f : frames(reply)) {
            if (f.length < 1 || f[0] != head) continue;
            int from = can ? 2 : 1;
            for (int i = from; i + 1 < f.length; i += 2) {
                if (f[i] == 0 && f[i + 1] == 0) continue;
                out.add(code(f[i], f[i + 1]));
            }
        }
        return new ArrayList<>(out);
    }

    static String code(int a, int b) {
        return "PCBU".charAt(a >> 6) + String.format(Locale.US, "%d%X%02X", (a >> 4) & 3, a & 15, b);
    }

    /** The 17 character VIN from a 09 02 answer (one long answer, or five short ones), or "". */
    static String vin(String reply) {
        StringBuilder b = new StringBuilder();
        for (int[] f : frames(reply)) {
            if (f.length < 4 || f[0] != 0x49 || f[1] != 0x02) continue;
            for (int i = 3; i < f.length; i++) {       // f[2] is a count or a line number
                if (f[i] >= 0x30 && f[i] <= 0x5A) b.append((char) f[i]);
            }
            if (b.length() >= 17) break;               // a second unit repeating it is not needed
        }
        String v = b.toString();
        if (v.length() > 17) v = v.substring(v.length() - 17);
        return v.length() == 17 ? v : "";
    }

    /** True when the adapter said the engine computer is not answering (key off, not plugged in). */
    static boolean noTruck(String reply) {
        String r = reply == null ? "" : reply.toUpperCase(Locale.US);
        return r.contains("UNABLE") || r.contains("NO DATA") || r.contains("ERROR") || r.contains("STOPPED")
                || r.contains("?") || frames(reply).isEmpty();
    }

    static String cell(double v, int decimals) {
        return Double.isNaN(v) ? "" : String.format(Locale.US, "%." + decimals + "f", v);
    }

    /** One adapter on a pair of streams. Every call blocks; use from a worker thread. */
    static final class Elm {
        private final InputStream in;
        private final OutputStream out;
        final Set<Integer> pids = new LinkedHashSet<>();
        boolean can = true;
        String adapter = "", protocol = "";

        Elm(InputStream in, OutputStream out) {
            this.in = in;
            this.out = out;
        }

        /** Sends one line and returns everything up to the adapter's ">" prompt. */
        String ask(String cmd, long timeoutMs) throws IOException {
            while (in.available() > 0) in.read();      // drop anything left over
            out.write((cmd + "\r").getBytes("US-ASCII"));
            out.flush();
            StringBuilder b = new StringBuilder();
            long end = System.currentTimeMillis() + timeoutMs;
            while (System.currentTimeMillis() < end) {
                if (in.available() <= 0) {
                    try {
                        Thread.sleep(15);
                    } catch (InterruptedException e) {
                        throw new IOException("stopped");
                    }
                    continue;
                }
                int c = in.read();
                if (c < 0) throw new IOException("adapter closed");
                if (c == '>') return b.toString();
                if (c != 0) b.append((char) c);
            }
            throw new IOException("no answer to " + cmd + " (" + b.toString().trim() + ")");
        }

        /** Resets the adapter and sets the plain reply style the parser expects. */
        void setUp() throws IOException {
            adapter = lastLine(ask("ATZ", 6000));
            ask("ATE0", 2000);
            ask("ATL0", 2000);
            ask("ATH0", 2000);
            ask("ATS1", 2000);
            ask("ATAT1", 2000);
            ask("ATSP0", 2000);
        }

        /** Finds the engine computer. False when the truck does not answer (key off). */
        boolean findTruck() throws IOException {
            String r = ask("0100", 12000);
            if (data(r, 0) == null) return false;
            pids.clear();
            supported(r, 0x00, pids);
            for (int base = 0x20; base <= 0xA0 && pids.contains(base); base += 0x20) {
                supported(ask(String.format("01%02X", base), 4000), base, pids);
            }
            String p = lastLine(ask("ATDPN", 2000)).replace("A", "");
            protocol = p;
            can = !(p.equals("1") || p.equals("2") || p.equals("3") || p.equals("4") || p.equals("5"));
            return true;
        }

        double read(int pid) throws IOException {
            if (!pids.contains(pid)) return NONE;
            return value(ask(String.format("01%02X", pid), 3000), pid);
        }

        String vin() throws IOException {
            return Obd.vin(ask("0902", 5000));
        }

        List<String> codes(int mode) throws IOException {
            return Obd.codes(ask(String.format("%02X", mode), 5000), mode, can);
        }

        /** One line of the report table. Empty cells for what the engine does not report. */
        String row(String time) throws IOException {
            StringBuilder b = new StringBuilder(time);
            double maf = NONE;
            for (int pid : COLUMNS) {
                double v = read(pid);
                if (pid == MAF) maf = v;
                if (pid == FUEL_RATE && Double.isNaN(v)) v = fuelFromMaf(maf);
                int dec = pid == RPM || pid == SPEED || pid == COOLANT || pid == INTAKE ? 0
                        : pid == FUEL_RATE ? 2 : 1;
                b.append(',').append(cell(v, dec));
            }
            return b.toString();
        }

        private static String lastLine(String s) {
            String last = "";
            for (String l : s.split("[\r\n]+")) if (!l.trim().isEmpty()) last = l.trim();
            return last;
        }
    }
}
