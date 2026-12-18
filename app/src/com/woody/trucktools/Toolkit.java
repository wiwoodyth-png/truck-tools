package com.woody.trucktools;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.os.Binder;
import android.os.Handler;
import android.os.IBinder;
import android.os.IInterface;
import android.os.Looper;
import android.os.Parcel;
import android.os.RemoteException;
import android.util.Log;
import android.util.SparseArray;

import java.util.ArrayList;
import java.util.List;

/**
 * Talks to the FYT core service (com.syu.ms) the same way the stock apps do.
 *
 * The contract was read out of the stock apps (com.syu.steer, com.syu.settings):
 *   bind action "com.syu.ms.toolkit" in package "com.syu.ms"
 *   IRemoteToolkit   1 getRemoteModule(int) -> IBinder
 *   IRemoteModule    1 cmd(int, int[], float[], String[])   oneway
 *                    2 get(int, int[], float[], String[]) -> int flag, then int[], float[], String[]
 *                    3 register(IModuleCallback, int code, int 1)   oneway
 *                    4 unregister(IModuleCallback, int code)        oneway
 *   IModuleCallback  1 update(int code, int[], float[], String[])
 *
 * Written by hand against raw Binder transactions so there is no AIDL step in the build.
 * Every callback is delivered on the main thread.
 */
public final class Toolkit implements ServiceConnection {

    public static final int MODULE_MAIN = 0;
    public static final int MODULE_SOUND = 4;
    public static final int MODULE_STEER = 10;

    private static final String TAG = "TruckTools";
    private static final String D_TOOLKIT = "com.syu.ipc.IRemoteToolkit";
    private static final String D_MODULE = "com.syu.ipc.IRemoteModule";
    private static final String D_CALLBACK = "com.syu.ipc.IModuleCallback";

    public interface Listener {
        /** code and ints exactly as the core service sent them. ints may be null. */
        void onUpdate(int module, int code, int[] ints);
    }

    /** Also receives the float and string parts of an update (module_dump needs them). */
    public interface FullListener extends Listener {
        void onUpdateFull(int module, int code, int[] ints, float[] flts, String[] strs);
    }

    public interface ConnectionListener {
        void onConnectionChanged(boolean connected);
    }

    private final Context context;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final SparseArray<IBinder> modules = new SparseArray<>();
    // Commands run on a worker thread while callbacks arrive on the main thread: both touch this list.
    private final List<Registration> registrations = new java.util.concurrent.CopyOnWriteArrayList<>();
    private volatile IBinder toolkit;
    private boolean wantBound;
    private ConnectionListener connectionListener;

    public Toolkit(Context context) {
        this.context = context.getApplicationContext();
    }

    public void setConnectionListener(ConnectionListener l) {
        connectionListener = l;
    }

    public boolean isConnected() {
        return toolkit != null && toolkit.isBinderAlive();
    }

    /** Returns false when com.syu.ms is not installed (not an FYT unit). */
    public boolean bind() {
        wantBound = true;
        Intent i = new Intent("com.syu.ms.toolkit");
        i.setPackage("com.syu.ms");
        try {
            return context.bindService(i, this, Context.BIND_AUTO_CREATE);
        } catch (SecurityException e) {
            Log.w(TAG, "bind refused", e);
            return false;
        }
    }

    public void unbind() {
        wantBound = false;
        for (Registration r : new ArrayList<>(registrations)) {
            unregister(r);
        }
        try {
            context.unbindService(this);
        } catch (IllegalArgumentException ignored) {
            // was never bound
        }
        toolkit = null;
        synchronized (modules) { modules.clear(); }
    }

    @Override
    public void onServiceConnected(ComponentName name, IBinder service) {
        toolkit = service;
        synchronized (modules) { modules.clear(); }
        for (Registration r : registrations) {
            sendRegister(r, true);
        }
        if (connectionListener != null) connectionListener.onConnectionChanged(true);
    }

    @Override
    public void onServiceDisconnected(ComponentName name) {
        toolkit = null;
        synchronized (modules) { modules.clear(); }
        if (connectionListener != null) connectionListener.onConnectionChanged(false);
        if (wantBound) {
            main.postDelayed(new Runnable() {
                @Override
                public void run() {
                    if (wantBound && toolkit == null) bind();
                }
            }, 1000);
        }
    }

    // ---- commands ------------------------------------------------------------------

    /** Sends a command. Silently does nothing while disconnected. */
    public boolean cmd(int module, int code, int... ints) {
        return cmdFull(module, code, ints, null, null);
    }

    /** Sends a command with all three parts. Silently does nothing while disconnected. */
    public boolean cmdFull(int module, int code, int[] ints, float[] flts, String[] strs) {
        IBinder m = module(module);
        if (m == null) return false;
        Parcel data = Parcel.obtain();
        Parcel reply = Parcel.obtain();
        try {
            data.writeInterfaceToken(D_MODULE);
            data.writeInt(code);
            data.writeIntArray(ints);
            data.writeFloatArray(flts);
            data.writeStringArray(strs);
            m.transact(1, data, reply, IBinder.FLAG_ONEWAY);
            return true;
        } catch (RemoteException e) {
            Log.w(TAG, "cmd " + module + "/" + code + " failed", e);
            return false;
        } finally {
            reply.recycle();
            data.recycle();
        }
    }

    /**
     * Asks a module for a stored value and waits for the answer (a few milliseconds; do not call
     * it in a tight loop on the main thread). Returns the int part, or null when the module has
     * no answer for that code, or while disconnected.
     * Steering module (read from com.syu.ms, 18 Dec 2026): get(0, [i]) is saved table entry i
     * (0..49), get(1, [ch]) the last value the MCU sent for wheel input ch (0..5). Neither needs
     * detect mode, but the MCU decides when it sends new input values.
     */
    public int[] get(int module, int code, int... ints) {
        IBinder m = module(module);
        if (m == null) return null;
        Parcel data = Parcel.obtain();
        Parcel reply = Parcel.obtain();
        try {
            data.writeInterfaceToken(D_MODULE);
            data.writeInt(code);
            data.writeIntArray(ints);
            data.writeFloatArray(null);
            data.writeStringArray(null);
            m.transact(2, data, reply, 0);
            reply.readException();
            if (reply.readInt() == 0) return null;
            return reply.createIntArray();
        } catch (RemoteException | RuntimeException e) {
            Log.w(TAG, "get " + module + "/" + code + " failed: " + e);
            return null;
        } finally {
            reply.recycle();
            data.recycle();
        }
    }

    // ---- updates -------------------------------------------------------------------

    /** A handle so a caller can stop listening. */
    public static final class Registration {
        final int module;
        final int code;
        final Callback binder;

        Registration(int module, int code, Callback binder) {
            this.module = module;
            this.code = code;
            this.binder = binder;
        }
    }

    public Registration register(int module, int code, Listener listener) {
        Registration r = new Registration(module, code, new Callback(module, listener));
        registrations.add(r);
        sendRegister(r, true);
        return r;
    }

    public void unregister(Registration r) {
        if (r == null) return;
        registrations.remove(r);
        sendRegister(r, false);
    }

    private void sendRegister(Registration r, boolean on) {
        IBinder m = module(r.module);
        if (m == null) return;
        Parcel data = Parcel.obtain();
        Parcel reply = Parcel.obtain();
        try {
            data.writeInterfaceToken(D_MODULE);
            data.writeStrongBinder(r.binder);
            data.writeInt(r.code);
            if (on) {
                data.writeInt(1); // 1 = also send the current value now
                m.transact(3, data, reply, IBinder.FLAG_ONEWAY);
            } else {
                m.transact(4, data, reply, IBinder.FLAG_ONEWAY);
            }
        } catch (RemoteException e) {
            Log.w(TAG, "register " + r.module + "/" + r.code + " failed", e);
        } finally {
            reply.recycle();
            data.recycle();
        }
    }

    private IBinder module(int id) {
        IBinder cached;
        synchronized (modules) { cached = modules.get(id); }
        if (cached != null && cached.isBinderAlive()) return cached;
        IBinder t = toolkit;
        if (t == null) return null;
        Parcel data = Parcel.obtain();
        Parcel reply = Parcel.obtain();
        try {
            data.writeInterfaceToken(D_TOOLKIT);
            data.writeInt(id);
            t.transact(1, data, reply, 0);
            reply.readException();
            IBinder m = reply.readStrongBinder();
            if (m != null) synchronized (modules) { modules.put(id, m); }
            return m;
        } catch (RemoteException | RuntimeException e) {
            Log.w(TAG, "getRemoteModule " + id + " failed", e);
            return null;
        } finally {
            reply.recycle();
            data.recycle();
        }
    }

    /** Our side of IModuleCallback. */
    final class Callback extends Binder implements IInterface {
        private final int module;
        private final Listener listener;

        Callback(int module, Listener listener) {
            this.module = module;
            this.listener = listener;
            attachInterface(this, D_CALLBACK);
        }

        @Override
        public IBinder asBinder() {
            return this;
        }

        @Override
        protected boolean onTransact(int code, Parcel data, Parcel reply, int flags)
                throws RemoteException {
            if (code != 1) return super.onTransact(code, data, reply, flags);
            data.enforceInterface(D_CALLBACK);
            final int updateCode = data.readInt();
            final int[] ints = data.createIntArray();
            final float[] flts = data.createFloatArray();
            final String[] strs = data.createStringArray();
            main.post(new Runnable() {
                @Override
                public void run() {
                    if (listener instanceof FullListener) {
                        ((FullListener) listener).onUpdateFull(module, updateCode, ints, flts, strs);
                    } else {
                        listener.onUpdate(module, updateCode, ints);
                    }
                }
            });
            return true;
        }
    }
}
