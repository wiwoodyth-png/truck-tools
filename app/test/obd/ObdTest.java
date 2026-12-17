package com.woody.trucktools;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

/**
 * Plain Java check of the OBD2 reply parser with canned ELM327 replies.
 * Run: app/test/obd/run.sh
 */
public class ObdTest {
    static int failed, passed;

    static void eq(String what, Object want, Object got) {
        if (String.valueOf(want).equals(String.valueOf(got))) { passed++; return; }
        failed++;
        System.out.println("FAIL " + what + ": want " + want + " got " + got);
    }

    static void near(String what, double want, double got) {
        if (Math.abs(want - got) < 0.05) { passed++; return; }
        failed++;
        System.out.println("FAIL " + what + ": want " + want + " got " + got);
    }

    /** A scripted adapter: answers each request line from a table, like an ELM327 would. */
    static final class FakeElm {
        final Map<String, String> answers = new HashMap<>();
        final StringBuilder asked = new StringBuilder();
        private final StringBuilder line = new StringBuilder();
        private final java.util.ArrayDeque<Integer> pending = new java.util.ArrayDeque<>();

        final OutputStream out = new OutputStream() {
            @Override public void write(int b) {
                if (b != '\r') { line.append((char) b); return; }
                String cmd = line.toString();
                line.setLength(0);
                asked.append(cmd).append(' ');
                String a = answers.containsKey(cmd) ? answers.get(cmd) : (cmd.startsWith("AT") ? "OK" : "NO DATA");
                for (char c : ("\r" + a + "\r\r>").toCharArray()) pending.add((int) c);
            }
        };
        final InputStream in = new InputStream() {
            @Override public int read() { return pending.isEmpty() ? -1 : pending.poll(); }
            @Override public int available() { return pending.size(); }
        };
    }

    public static void main(String[] a) throws Exception {
        // Single values, spaces on and off, with echo and SEARCHING noise.
        near("rpm", 1726.0, Obd.value("41 0C 1A F8", Obd.RPM));
        near("rpm no spaces", 1726.0, Obd.value("410C1AF8", Obd.RPM));
        near("rpm with echo", 1726.0, Obd.value("010C\r41 0C 1A F8\r\r", Obd.RPM));
        near("rpm after searching", 850.0, Obd.value("SEARCHING...\r41 0C 0D 48\r", Obd.RPM));
        near("rpm two units answer", 1726.0, Obd.value("41 0C 1A F8\r41 0C 1A F0\r", Obd.RPM));
        near("speed 55 km/h in mph", 34.2, Obd.value("41 0D 37", Obd.SPEED));
        near("coolant 87 C in F", 188.6, Obd.value("41 05 7F", Obd.COOLANT));
        near("intake 22 C in F", 71.6, Obd.value("41 0F 3E", Obd.INTAKE));
        near("load", 32.5, Obd.value("41 04 53", Obd.LOAD));
        near("maf", 9.8, Obd.value("41 10 03 D4", Obd.MAF));
        near("stft +1.6", 1.6, Obd.value("41 06 82", Obd.STFT1));
        near("ltft -3.1", -3.1, Obd.value("41 07 7C", Obd.LTFT1));
        near("volts", 14.2, Obd.value("41 42 37 78", Obd.VOLTS));
        near("fuel rate 4 L/h in gal/h", 1.06, Obd.value("41 5E 00 50", Obd.FUEL_RATE));
        near("odometer 123456.7 km in mi", 76712.4, Obd.value("41 A6 00 12 D6 87", Obd.ODOMETER));
        eq("no data", true, Double.isNaN(Obd.value("NO DATA", Obd.RPM)));
        eq("wrong pid", true, Double.isNaN(Obd.value("41 0D 37", Obd.RPM)));
        eq("unable", true, Double.isNaN(Obd.value("SEARCHING...\rUNABLE TO CONNECT", Obd.RPM)));
        eq("garbage", true, Double.isNaN(Obd.value("41 0C 1", Obd.RPM)));
        eq("short", true, Double.isNaN(Obd.value("41 0C 1A", Obd.RPM)));
        eq("null", true, Double.isNaN(Obd.value(null, Obd.RPM)));
        near("fuel from maf 9.8 g/s", 0.85, Obd.fuelFromMaf(9.8));

        // Supported list: BE 1F A8 13 -> 01,03,04,05,06,07,0C,0D,0E,0F,10,11,13,15,1C,1F,20
        Set<Integer> s = new LinkedHashSet<>();
        Obd.supported("41 00 BE 1F A8 13", 0, s);
        eq("supports rpm", true, s.contains(0x0C));
        eq("supports maf", true, s.contains(0x10));
        eq("no pid 02", false, s.contains(0x02));
        eq("next page", true, s.contains(0x20));
        eq("count", 17, s.size());

        // Codes. CAN has a count byte; old protocols do not.
        eq("can two codes", "[P0171, P0420]", Obd.codes("43 02 01 71 04 20", 3, true));
        eq("can none", "[]", Obd.codes("43 00", 3, true));
        eq("can no data", "[]", Obd.codes("NO DATA", 3, true));
        eq("can long answer", "[P0171, P0420, P0300, C0035]",
                Obd.codes("00A\r0: 43 04 01 71 04 20\r1: 03 00 40 35 00 00 00\r", 3, true));
        eq("can two units", "[P0171, U0100]", Obd.codes("43 01 01 71\r43 01 C1 00\r", 3, true));
        eq("old protocol", "[P0133, P0171]", Obd.codes("43 01 33 01 71 00 00", 3, false));
        eq("pending", "[P0300]", Obd.codes("47 01 03 00", 7, true));
        eq("pending ignores stored", "[]", Obd.codes("43 01 03 00", 7, true));
        eq("body code", "B1234", Obd.code(0x92, 0x34));

        // VIN, long CAN answer and five short old-protocol lines.
        eq("vin can", "5TFDW5F11DX123456", Obd.vin(
                "014\r0: 49 02 01 35 54 46\r1: 44 57 35 46 31 31 44\r2: 58 31 32 33 34 35 36\r"));
        eq("vin old", "5TFDW5F11DX123456", Obd.vin("49 02 01 00 00 00 35\r49 02 02 54 46 44 57\r"
                + "49 02 03 35 46 31 31\r49 02 04 44 58 31 32\r49 02 05 33 34 35 36\r"));
        eq("vin none", "", Obd.vin("NO DATA"));

        // A whole session against a scripted adapter.
        FakeElm f = new FakeElm();
        f.answers.put("ATZ", "\r\rELM327 v1.5");
        f.answers.put("ATDPN", "A6");
        f.answers.put("0100", "SEARCHING...\r41 00 BE 1F A8 13");
        f.answers.put("0120", "41 20 80 00 00 01");
        f.answers.put("0140", "41 40 40 00 00 00");
        f.answers.put("010C", "41 0C 16 A8");
        f.answers.put("010D", "41 0D 37");
        f.answers.put("0105", "41 05 7F");
        f.answers.put("010F", "41 0F 3E");
        f.answers.put("0104", "41 04 53");
        f.answers.put("0110", "41 10 03 D4");
        f.answers.put("0106", "41 06 82");
        f.answers.put("0107", "41 07 84");
        f.answers.put("0142", "41 42 37 78");
        f.answers.put("0902", "014\r0: 49 02 01 35 54 46\r1: 44 57 35 46 31 31 44\r2: 58 31 32 33 34 35 36");
        f.answers.put("03", "43 02 01 71 04 20");
        f.answers.put("07", "47 01 03 00");
        Obd.Elm elm = new Obd.Elm(f.in, f.out);
        elm.setUp();
        eq("adapter name", "ELM327 v1.5", elm.adapter);
        eq("found truck", true, elm.findTruck());
        eq("is can", true, elm.can);
        eq("vin", "5TFDW5F11DX123456", elm.vin());
        eq("stored", "[P0171, P0420]", elm.codes(3));
        eq("pending", "[P0300]", elm.codes(7));
        // stft2/ltft2 (08, 09) are not in this engine's list, 5E neither: fuel comes from air flow.
        eq("row", "08:01:15,1450,34,189,72,32.5,9.8,1.6,3.1,,,14.2,0.85", elm.row("08:01:15"));
        eq("never clears codes", false, f.asked.toString().contains(" 04 "));

        // Key off: the adapter cannot reach the engine.
        FakeElm off = new FakeElm();
        off.answers.put("0100", "SEARCHING...\rUNABLE TO CONNECT");
        Obd.Elm e2 = new Obd.Elm(off.in, off.out);
        e2.setUp();
        eq("key off", false, e2.findTruck());

        // Old protocol truck (ISO 9141): no count byte in the code answer.
        FakeElm old = new FakeElm();
        old.answers.put("0100", "41 00 BE 1F A8 10");
        old.answers.put("ATDPN", "A3");
        old.answers.put("03", "43 01 33 01 71 00 00");
        Obd.Elm e3 = new Obd.Elm(old.in, old.out);
        e3.setUp();
        e3.findTruck();
        eq("old protocol not can", false, e3.can);
        eq("old protocol codes", "[P0133, P0171]", e3.codes(3));

        System.out.println(passed + " passed, " + failed + " failed");
        if (failed > 0) System.exit(1);
    }
}
