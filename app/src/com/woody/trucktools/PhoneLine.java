package com.woody.trucktools;

import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothProfile;
import android.content.Context;
import android.util.Log;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;

/**
 * The hands-free phone link, through Android's own car-kit service.
 *
 * Seen on the truck (reports of 16 Dec 2026): this unit runs the standard Android Bluetooth stack
 * with HeadsetClientService and PbapClientService, the same parts Android Automotive uses. Their
 * API (android.bluetooth.BluetoothHeadsetClient) is part of Android 8.1 but hidden from the public
 * kit, so it is reached by name here. Every call is guarded: if a method is missing on this unit
 * the screen says so and the seller's phone app remains one tap away.
 *
 * Not yet proven on the truck: that the seller's sound routing follows a call started this way
 * exactly as it follows a call started on the phone itself.
 */
final class PhoneLine implements BluetoothProfile.ServiceListener {
    static final String TAG = "TruckTools";
    static final int HEADSET_CLIENT = 16;   // BluetoothProfile.HEADSET_CLIENT
    static final String ACTION_CALL = "android.bluetooth.headsetclient.profile.action.AG_CALL_CHANGED";
    static final String ACTION_LINK = "android.bluetooth.headsetclient.profile.action.CONNECTION_STATE_CHANGED";
    static final String ACTION_EVENT = "android.bluetooth.headsetclient.profile.action.AG_EVENT";
    static final String CLASS = "android.bluetooth.BluetoothHeadsetClient";
    static final String CALL_CLASS = "android.bluetooth.BluetoothHeadsetClientCall";

    // BluetoothHeadsetClientCall states.
    static final int ACTIVE = 0, HELD = 1, DIALING = 2, ALERTING = 3, INCOMING = 4, WAITING = 5,
            HELD_BY_RESPONSE = 6, TERMINATED = 7, NO_CALL = -1;

    /** One call as the phone reports it. */
    static final class Call {
        final int state;
        final String number;
        final Object raw;

        Call(int state, String number, Object raw) {
            this.state = state;
            this.number = number == null ? "" : number;
            this.raw = raw;
        }
    }

    interface Ready { void changed(); }

    private final Context ctx;
    private final Ready ready;
    private BluetoothProfile proxy;
    private boolean asked;
    String problem = "";

    PhoneLine(Context c, Ready r) {
        ctx = c.getApplicationContext();
        ready = r;
    }

    /** What the screen should say for a call state. */
    static String stateName(int s) {
        switch (s) {
            case ACTIVE: return "On a call";
            case HELD:
            case HELD_BY_RESPONSE: return "On hold";
            case DIALING: return "Calling";
            case ALERTING: return "Ringing there";
            case INCOMING:
            case WAITING: return "Incoming call";
            default: return "";
        }
    }

    /** Digits, plus, star and hash only: what may be sent to the phone to dial. */
    static String clean(String typed) {
        StringBuilder b = new StringBuilder();
        if (typed == null) return "";
        for (char c : typed.toCharArray()) {
            if ((c >= '0' && c <= '9') || c == '*' || c == '#' || (c == '+' && b.length() == 0)) b.append(c);
        }
        return b.toString();
    }

    /** "(916) 555-0123" for a plain US number, otherwise the digits as typed. */
    static String pretty(String n) {
        String d = clean(n);
        if (d.length() == 11 && d.startsWith("1")) d = d.substring(1);
        else if (d.length() == 12 && d.startsWith("+1")) d = d.substring(2);
        if (d.length() == 10 && d.indexOf('*') < 0 && d.indexOf('#') < 0 && d.indexOf('+') < 0) {
            return "(" + d.substring(0, 3) + ") " + d.substring(3, 6) + "-" + d.substring(6);
        }
        return clean(n);
    }

    /**
     * Names every hidden method this class needs that is missing on this unit. Empty means all
     * are there. Runs without Bluetooth, so the emulator can check it.
     */
    static String missing() {
        StringBuilder b = new StringBuilder();
        try {
            Class<?> hc = Class.forName(CLASS), call = Class.forName(CALL_CLASS);
            Object[][] want = {
                    {hc, "dial", new Class[]{BluetoothDevice.class, String.class}},
                    {hc, "acceptCall", new Class[]{BluetoothDevice.class, int.class}},
                    {hc, "rejectCall", new Class[]{BluetoothDevice.class}},
                    {hc, "terminateCall", new Class[]{BluetoothDevice.class, call}},
                    {hc, "getCurrentCalls", new Class[]{BluetoothDevice.class}},
                    {hc, "sendDTMF", new Class[]{BluetoothDevice.class, byte.class}},
                    {hc, "getConnectedDevices", new Class[]{}},
                    {call, "getState", new Class[]{}},
                    {call, "getNumber", new Class[]{}},
            };
            for (Object[] w : want) {
                try {
                    ((Class<?>) w[0]).getMethod((String) w[1], (Class<?>[]) w[2]);
                } catch (NoSuchMethodException e) {
                    b.append(b.length() > 0 ? ", " : "").append((String) w[1]);
                }
            }
        } catch (Throwable t) {
            return "the hands-free service (" + t + ")";
        }
        return b.toString();
    }

    /** Asks Android for the hands-free service. Safe to call again. */
    void open() {
        if (proxy != null || asked) return;
        try {
            BluetoothAdapter a = BluetoothAdapter.getDefaultAdapter();
            if (a == null) { problem = "This unit reports no Bluetooth."; return; }
            if (!a.isEnabled()) { problem = "Bluetooth is off."; return; }
            String m = missing();
            if (!m.isEmpty()) { problem = "This unit lacks " + m + "."; return; }
            asked = a.getProfileProxy(ctx, this, HEADSET_CLIENT);
            problem = asked ? "" : "This unit has no hands-free service.";
        } catch (Throwable t) {
            problem = "The hands-free service did not answer (" + t.getMessage() + ").";
        }
    }

    void close() {
        try {
            BluetoothAdapter a = BluetoothAdapter.getDefaultAdapter();
            if (a != null && proxy != null) a.closeProfileProxy(HEADSET_CLIENT, proxy);
        } catch (Throwable ignored) {
        }
        proxy = null;
        asked = false;
    }

    @Override public void onServiceConnected(int profile, BluetoothProfile p) {
        proxy = p;
        ready.changed();
    }

    @Override public void onServiceDisconnected(int profile) {
        proxy = null;
        asked = false;
        ready.changed();
    }

    boolean ready() {
        return proxy != null;
    }

    /** The phone connected for calls, or null. */
    BluetoothDevice phone() {
        try {
            if (proxy == null) return null;
            List<BluetoothDevice> l = proxy.getConnectedDevices();
            return l == null || l.isEmpty() ? null : l.get(0);
        } catch (Throwable t) {
            return null;
        }
    }

    String phoneName() {
        BluetoothDevice d = phone();
        if (d == null) return null;
        String n = null;
        try {
            n = d.getName();
        } catch (Throwable ignored) {
        }
        return n != null ? n : d.getAddress();
    }

    private Object call(String name, Class<?>[] types, Object... args) throws Exception {
        Method m = proxy.getClass().getMethod(name, types);
        return m.invoke(proxy, args);
    }

    /** The calls the phone has right now; the first is the one to show. */
    List<Call> calls() {
        List<Call> out = new ArrayList<>();
        BluetoothDevice d = phone();
        if (d == null) return out;
        try {
            Object l = call("getCurrentCalls", new Class[]{BluetoothDevice.class}, d);
            if (l instanceof List) {
                for (Object c : (List<?>) l) {
                    int s = (Integer) c.getClass().getMethod("getState").invoke(c);
                    if (s == TERMINATED) continue;
                    out.add(new Call(s, (String) c.getClass().getMethod("getNumber").invoke(c), c));
                }
            }
        } catch (Throwable t) {
            Log.w(TAG, "phone: calls failed: " + t);
        }
        return out;
    }

    boolean dial(String number) {
        BluetoothDevice d = phone();
        String n = clean(number);
        if (d == null || n.isEmpty()) return false;
        try {
            return call("dial", new Class[]{BluetoothDevice.class, String.class}, d, n) != null;
        } catch (Throwable t) {
            Log.w(TAG, "phone: dial failed: " + t);
            return false;
        }
    }

    boolean answer() {
        return flag("acceptCall", new Class[]{BluetoothDevice.class, int.class}, phone(), 0);
    }

    boolean reject() {
        return flag("rejectCall", new Class[]{BluetoothDevice.class}, phone());
    }

    boolean hangUp() {
        List<Call> c = calls();
        try {
            return flag("terminateCall", new Class[]{BluetoothDevice.class, Class.forName(CALL_CLASS)},
                    phone(), c.isEmpty() ? null : c.get(0).raw);
        } catch (Throwable t) {
            return false;
        }
    }

    /** A keypad tone during a call (bank menus). */
    boolean tone(char key) {
        return flag("sendDTMF", new Class[]{BluetoothDevice.class, byte.class}, phone(), (byte) key);
    }

    private boolean flag(String name, Class<?>[] types, Object... args) {
        if (args[0] == null) return false;
        try {
            return Boolean.TRUE.equals(call(name, types, args));
        } catch (Throwable t) {
            Log.w(TAG, "phone: " + name + " failed: " + t);
            return false;
        }
    }
}
