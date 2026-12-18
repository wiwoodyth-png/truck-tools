package com.woody.trucktools;

import android.app.ActivityManager;
import android.content.Context;
import android.content.Intent;
import android.os.Binder;
import android.os.Handler;
import android.os.IBinder;
import android.os.IInterface;
import android.os.Looper;
import android.os.Parcel;
import android.os.Process;
import android.os.RemoteException;
import android.util.Log;

import java.lang.reflect.Method;
import java.util.List;

/**
 * Stops Back from finishing Car Link without ever touching the key or the focus.
 *
 * Android 8.1's ActivityManagerService.finishActivity asks a registered IActivityController
 * "may the activity below come forward?" (activityResuming) before it finishes anything, and
 * leaves the activity alone when the answer is no. This class is that controller. It says no
 * only while BackGuard has armed it (CarPlay connected and Car Link in front), then shows Home,
 * which pauses Car Link and keeps the session, exactly like the Home button.
 *
 * Rules this class keeps, because the system calls it while holding its own lock:
 *   - every answer is given from memory (volatile flags); it never calls back into the system
 *     from the callback, which would deadlock;
 *   - every other question gets the stock answer (start: yes, crash: normal dialog, not
 *     responding: normal handling), so nothing else on the unit behaves differently;
 *   - if this app dies the system drops the controller by itself at its next question.
 *
 * The system only asks when another activity exists in the same group of screens, so a blank
 * "anchor" screen of ours (AnchorActivity) is kept at the bottom of that group.
 *
 * The interface is part of Android but not of the public kit, so it is spoken by number here,
 * the same way Toolkit speaks to the seller's service. Checked on the Android 8.1 emulator.
 */
final class BackVeto extends Binder implements IInterface {
    private static final String TAG = "TruckTools.Back";
    private static final String DESCRIPTOR = "android.app.IActivityController";
    // Order of the methods in Android 8.1's IActivityController.aidl.
    private static final int T_STARTING = 1, T_RESUMING = 2, T_CRASHED = 3, T_EARLY_ANR = 4, T_ANR = 5, T_SYSTEM_ANR = 6;

    private static final Handler main = new Handler(Looper.getMainLooper());
    private static BackVeto registered;
    private static volatile boolean armed;
    /** Stay-put (0.15.0): while true, Car Link may not bring itself to the front. */
    private static volatile boolean stay;
    private static volatile long allowUntil, lastStay;
    static final String CARLINK_PKG = "com.syu.carlink";

    /**
     * Talk to text or Siri on the iPhone makes Car Link start its own screen over whatever is
     * shown (seen on the truck, 17 and 18 Dec 2026: START of com.syu.carlink from its own uid).
     * While CarPlay is connected and Car Link is not in front, BackGuard sets this and the
     * controller answers "no" to a start of Car Link, unless one of our own screens asked for
     * it in the last few seconds (allow()). The sound is not touched. Coming back through the
     * recent apps list is not a start and always works.
     */
    static void stay(boolean on) {
        stay = on && registered != null;
    }

    /** One of our screens is about to open an app on the driver's tap: let Car Link through. */
    static void allow() {
        allowUntil = android.os.SystemClock.elapsedRealtime() + 5000;
    }

    static long lastStay() {
        return lastStay;
    }
    private static volatile long armedAt, lastVeto;
    private static boolean refused;
    private static long lastAnchor, lastSet;
    private static Context app;

    private BackVeto() {
        attachInterface(this, DESCRIPTOR);
    }

    @Override public IBinder asBinder() { return this; }

    /** Only the system build may register a controller. */
    static boolean usable() {
        return !refused && Process.myUid() == Process.SYSTEM_UID;
    }

    /** Called by BackGuard on the main thread, a few times a second. */
    static void arm(Context c, boolean on) {
        if (on && !armed) armedAt = System.currentTimeMillis();
        armed = on && registered != null;
    }

    /** Registers or removes the controller to match the switch. Main thread. */
    static void keep(Context c, boolean want) {
        keep(c, want, want);
    }

    /** anchor: only the Back method needs the blank screen at the bottom of the stack. */
    static void keep(Context c, boolean want, boolean anchor) {
        app = c.getApplicationContext();
        if (want && registered == null && usable()) {
            BackVeto v = new BackVeto();
            if (set(v)) {
                registered = v;
                lastSet = System.currentTimeMillis();
                Log.i(TAG, "controller registered: Back will not finish Car Link while CarPlay is connected");
            } else {
                refused = true;
            }
        } else if (!want && registered != null) {
            armed = false;
            set(null);
            registered = null;
            Log.i(TAG, "controller removed");
        }
        if (want && registered != null) {
            // The slot holds one controller for the whole unit. If a test tool ever took it, take
            // it back: registering the same object again is harmless.
            long now = System.currentTimeMillis();
            if (now - lastSet > 30_000) {
                lastSet = now;
                set(registered);
            }
            if (anchor) anchor();
        }
    }

    private static boolean set(BackVeto v) {
        try {
            Object am = ActivityManager.class.getMethod("getService").invoke(null);
            Class<?> type = Class.forName(DESCRIPTOR);
            Object controller = null;
            if (v != null) {
                controller = Class.forName(DESCRIPTOR + "$Stub").getMethod("asInterface", IBinder.class).invoke(null, v);
            }
            Method m = am.getClass().getMethod("setActivityController", type, boolean.class);
            m.invoke(am, controller, false);
            return true;
        } catch (Throwable t) {
            Throwable c = t.getCause() != null ? t.getCause() : t;
            Log.w(TAG, "the unit refused the controller: " + c);
            return false;
        }
    }

    /**
     * Makes sure our blank anchor screen exists, but only while one of our own screens is in
     * front, so opening it never flashes over anything else.
     */
    private static void anchor() {
        long now = System.currentTimeMillis();
        if (AnchorActivity.alive || now - lastAnchor < 15_000) return;
        try {
            ActivityManager am = (ActivityManager) app.getSystemService(Context.ACTIVITY_SERVICE);
            List<ActivityManager.RunningTaskInfo> t = am.getRunningTasks(1);
            if (t.isEmpty() || t.get(0).topActivity == null
                    || !app.getPackageName().equals(t.get(0).topActivity.getPackageName())) return;
            lastAnchor = now;
            app.startActivity(new Intent(app, AnchorActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK
                    | Intent.FLAG_ACTIVITY_NO_ANIMATION | Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS));
        } catch (Throwable e) {
            Log.w(TAG, "anchor not started: " + e);
        }
    }

    @Override
    protected boolean onTransact(int code, Parcel data, Parcel reply, int flags) throws RemoteException {
        switch (code) {
            case INTERFACE_TRANSACTION:
                reply.writeString(DESCRIPTOR);
                return true;
            case T_STARTING: {          // boolean activityStarting(Intent, String pkg)
                data.enforceInterface(DESCRIPTOR);
                boolean no = false;
                if (stay) {
                    try {
                        if (data.readInt() != 0) Intent.CREATOR.createFromParcel(data);
                        String pkg = data.readString();
                        no = CARLINK_PKG.equals(pkg) && android.os.SystemClock.elapsedRealtime() > allowUntil;
                    } catch (Throwable t) {
                        no = false;
                    }
                }
                if (no) {
                    lastStay = System.currentTimeMillis();
                    Log.i(TAG, "Car Link wanted to come to the front by itself: kept where it is");
                }
                reply.writeNoException();
                reply.writeInt(no ? 0 : 1);
                return true;
            }
            case T_RESUMING: {          // boolean activityResuming(String pkg)
                data.enforceInterface(DESCRIPTOR);
                String below = data.readString();
                boolean veto = armed && System.currentTimeMillis() - armedAt > 300;
                Log.i(TAG, "system asks: may " + below + " come forward? " + (veto ? "no (CarPlay stays)" : "yes"));
                reply.writeNoException();
                reply.writeInt(veto ? 0 : 1);
                if (veto) {
                    lastVeto = System.currentTimeMillis();
                    main.post(BackVeto::goHome);
                }
                return true;
            }
            case T_CRASHED:             // boolean appCrashed(...): true = the normal crash handling
                data.enforceInterface(DESCRIPTOR);
                reply.writeNoException();
                reply.writeInt(1);
                return true;
            case T_EARLY_ANR:           // int: 0 = carry on as usual
            case T_ANR:
                data.enforceInterface(DESCRIPTOR);
                reply.writeNoException();
                reply.writeInt(0);
                return true;
            case T_SYSTEM_ANR:          // int: -1 = let the system's own watchdog decide
                data.enforceInterface(DESCRIPTOR);
                reply.writeNoException();
                reply.writeInt(-1);
                return true;
            default:
                return super.onTransact(code, data, reply, flags);
        }
    }

    private static void goHome() {
        Log.i(TAG, "Back on CarPlay: Car Link kept alive, going Home instead");
        try {
            app.startActivity(new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        } catch (Throwable t) {
            Log.w(TAG, "could not go Home", t);
        }
    }

    /** For the status page: when Back was last turned into Home, or 0. */
    static long lastVeto() {
        return lastVeto;
    }
}
