package com.syu.ms;

import android.app.Service;
import android.content.Intent;
import android.os.*;
import android.util.Log;
import java.util.*;

/** Test double for the FYT core service: same Binder contract, fake data, logs every call. */
public class FakeToolkitService extends Service {
    static final String T = "FakeMs";
    final Handler h = new Handler(Looper.getMainLooper());
    final Map<String, List<IBinder>> regs = new HashMap<>();
    final Map<Integer, Binder> modules = new HashMap<>();
    int lamp = 0, level = 60; boolean detect = false; int tickN = 0;

    final Binder toolkit = new Binder() {
        @Override protected boolean onTransact(int code, Parcel d, Parcel r, int f) throws RemoteException {
            if (code != 1) return super.onTransact(code, d, r, f);
            d.enforceInterface("com.syu.ipc.IRemoteToolkit");
            int id = d.readInt();
            Log.i(T, "getRemoteModule " + id);
            r.writeNoException();
            r.writeStrongBinder(module(id));
            return true;
        }
    };

    Binder module(final int id) {
        Binder b = modules.get(id);
        if (b != null) return b;
        b = new Binder() {
            @Override protected boolean onTransact(int code, Parcel d, Parcel r, int f) throws RemoteException {
                d.enforceInterface("com.syu.ipc.IRemoteModule");
                if (code == 1) {
                    int c = d.readInt(); int[] ints = d.createIntArray(); d.createFloatArray(); d.createStringArray();
                    Log.i(T, "cmd module=" + id + " code=" + c + " ints=" + Arrays.toString(ints));
                    onCmd(id, c, ints);
                    return true;
                } else if (code == 3) {
                    IBinder cb = d.readStrongBinder(); int uc = d.readInt(); int now = d.readInt();
                    Log.i(T, "register module=" + id + " code=" + uc + " now=" + now);
                    list(id, uc).add(cb);
                    if (now == 1) sendCurrent(id, uc, cb);
                    return true;
                } else if (code == 4) {
                    IBinder cb = d.readStrongBinder(); int uc = d.readInt();
                    Log.i(T, "unregister module=" + id + " code=" + uc);
                    list(id, uc).remove(cb);
                    return true;
                }
                return super.onTransact(code, d, r, f);
            }
        };
        modules.put(id, b);
        return b;
    }

    List<IBinder> list(int m, int c) {
        String k = m + "/" + c;
        List<IBinder> l = regs.get(k);
        if (l == null) { l = new ArrayList<>(); regs.put(k, l); }
        return l;
    }

    // ---- fake tuner (module 1), enough for the radio screen ----
    int rFreq = 8750, rBand = 65536, rArea = 3, rFmKeep = 8750, rAmKeep = 522;
    int rStep() { return rFreq >= 6400 ? (rArea == 0 ? 20 : 5) : (rArea == 0 ? 10 : 9); }
    void rSet(int f) {
        boolean fm = rBand >= 65536;
        int lo = fm ? (rArea == 0 ? 8750 : 8750) : (rArea == 0 ? 530 : 522), hi = fm ? (rArea == 0 ? 10790 : 10800) : (rArea == 0 ? 1710 : 1620);
        if (f > hi) f = lo; if (f < lo) f = hi;
        rFreq = f; if (fm) rFmKeep = f; else rAmKeep = f;
        broadcast(1, 1, rFreq);
    }
    void radioCmd(int c, int[] ints) {
        int a = ints != null && ints.length > 0 ? ints[0] : 0;
        if (c == 13 && ints != null && ints.length > 1 && ints[0] == 1) rSet(ints[1]);   // the relay path drops any other first value
        if (c == 3) rSet(rFreq + rStep());
        if (c == 4) rSet(rFreq - rStep());
        if (c == 5 || c == 6) {
            final int dir = c == 5 ? 1 : -1;
            broadcast(1, 22, 1);
            h.postDelayed(new Runnable() { public void run() { rSet(rFreq + dir * rStep() * 12); broadcast(1, 22, 0); broadcast(1, 21, 1); } }, 1200);
        }
        if (c == 11) { boolean toFm = a == -3 || a >= 65536 || (a == -1 && rBand < 65536); rBand = toFm ? 65536 : 0; rSet(toFm ? rFmKeep : rAmKeep); broadcast(1, 0, rBand); }
        if (c == 12) { rArea = a; broadcast(1, 2, rArea); rSet(rBand >= 65536 ? (a == 0 ? 8810 : 8750) : (a == 0 ? 530 : 522)); }
    }

    void onCmd(int m, int c, int[] ints) {
        if (m == 1) radioCmd(c, ints);
        if (m == 0 && c == 10 && ints != null && ints.length > 0) { level = ints[0]; broadcast(0, 31, level); }
        if (m == 10 && c == 2 && ints != null && ints.length > 0) { detect = ints[0] == 1; if (detect) h.post(stream); }
    }

    void sendCurrent(int m, int c, IBinder cb) {
        if (m == 0 && c == 4) send(cb, 4, lamp);
        if (m == 0 && c == 31) send(cb, 31, level);
        if (m == 0 && c == 50) send(cb, 50, 1);
        if (m == 0 && c == 182) send(cb, 182, 0, 3);
        if (m == 2 && c == 9) send(cb, 9, 2);
        if (m == 1 && c == 0) send(cb, 0, rBand);
        if (m == 1 && c == 1) send(cb, 1, rFreq);
        if (m == 1 && c == 2) send(cb, 2, rArea);
        if (m == 1 && c == 21) send(cb, 21, 0);
        if (m == 1 && c == 22) send(cb, 22, 0);
        if (m == 10 && c == 1) { send(cb, 1, 3, 0); send(cb, 1, 4, 0); send(cb, 1, 5, 0); send(cb, 1, 6, 0); send(cb, 1, 0, 50); }
    }

    void broadcast(int m, int c, int... ints) {
        for (IBinder cb : new ArrayList<>(list(m, c))) send(cb, c, ints);
    }

    void send(IBinder cb, int code, int... ints) {
        Parcel p = Parcel.obtain();
        try {
            p.writeInterfaceToken("com.syu.ipc.IModuleCallback");
            p.writeInt(code); p.writeIntArray(ints); p.writeFloatArray(null); p.writeStringArray(null);
            cb.transact(1, p, null, IBinder.FLAG_ONEWAY);
        } catch (RemoteException e) { Log.w(T, "callback dead"); }
        finally { p.recycle(); }
    }

    final Runnable stream = new Runnable() { public void run() {
        if (!detect) return;
        tickN++;
        int[] idle = {213, 255, 234, 255, 253, 255};
        for (int ch = 0; ch < 6; ch++) {
            int v = idle[ch];
            if (ch == 0 && (tickN / 5) % 2 == 1) v = lamp == 1 ? 12 : 3; // a button press, shifted by lights
            broadcast(10, 3, ch, v);
        }
        h.postDelayed(this, 200);
    }};

    final Runnable lampToggle = new Runnable() { public void run() {
        lamp = 1 - lamp; Log.i(T, "lamp now " + lamp); broadcast(0, 4, lamp);
        h.postDelayed(this, 8000);
    }};

    /** Test hook: adb shell am broadcast -a com.syu.ms.FAKE_KEY --ei code 30001 sends main update 133. */
    final android.content.BroadcastReceiver fakeKey = new android.content.BroadcastReceiver() {
        @Override public void onReceive(android.content.Context c, Intent i) {
            int code = i.getIntExtra("code", 0);
            Log.i(T, "fake wheel key " + code);
            broadcast(0, 133, code);
        }
    };

    /** Test hook: am broadcast -a com.syu.ms.FAKE_UPDATE --ei module 0 --ei code 182 --eia ints 0,5 */
    final android.content.BroadcastReceiver fakeUpdate = new android.content.BroadcastReceiver() {
        @Override public void onReceive(android.content.Context c, Intent i) {
            int[] ints = i.getIntArrayExtra("ints");
            Log.i(T, "fake update " + i.getIntExtra("module", 0) + "/" + i.getIntExtra("code", 0) + " " + Arrays.toString(ints));
            broadcast(i.getIntExtra("module", 0), i.getIntExtra("code", 0), ints);
        }
    };

    @Override public void onCreate() {
        super.onCreate();
        registerReceiver(fakeUpdate, new android.content.IntentFilter("com.syu.ms.FAKE_UPDATE"));
        h.postDelayed(lampToggle, 8000);
        registerReceiver(fakeKey, new android.content.IntentFilter("com.syu.ms.FAKE_KEY"));
    }
    @Override public IBinder onBind(Intent i) { Log.i(T, "bind " + i.getAction()); return toolkit; }
}
