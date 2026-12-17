package com.woody.trucktools;

import android.content.Context;
import android.media.AudioManager;
import android.os.SystemClock;
import android.telephony.TelephonyManager;
import android.util.Log;
import android.view.InputDevice;
import android.view.KeyCharacterMap;
import android.view.KeyEvent;

import java.lang.reflect.Method;
import java.text.SimpleDateFormat;
import java.util.ArrayDeque;
import java.util.Date;
import java.util.Locale;

/**
 * Our own steering wheel actions (0.5.0).
 *
 * The core service forwards a button's function code to every app registered for main update
 * 133 when that code is above 30000 (the stock apps use the same path for their own codes). The
 * steering table is pointed at these codes by a remote toolkit command, never by this class:
 *
 *   30001  Next:     answer while a call rings, otherwise next track
 *   30002  Previous: hang up while a call rings or is under way, otherwise previous track
 *
 * Holding Next for Siri needs no code here: the stock code 576 does it (long-click function).
 *
 * FYT's low function codes are plain Android key codes (Next 87, Previous 88, Call 5, End 6), so
 * the actions are sent as key events, the same thing the stock service sends for those codes.
 *
 * Every update 133 is also kept in a short list (newest last) so a report shows exactly which
 * codes arrived: that is how the custom-code path is proven on the truck before anything relies
 * on it. Nothing here may crash the service it lives in.
 */
public final class WheelButtons {
    static final String TAG = "TruckTools";
    static final int MAIN_U_KEY = 133;
    static final int CODE_NEXT_SMART = 30001;
    static final int CODE_PREV_SMART = 30002;

    private static final int KEEP = 60;
    private static final ArrayDeque<String> seen = new ArrayDeque<>();

    private final Context ctx;
    private Toolkit.Registration reg;
    private Toolkit toolkit;

    WheelButtons(Context ctx) {
        this.ctx = ctx.getApplicationContext();
    }

    void start(Toolkit toolkit) {
        this.toolkit = toolkit;
        reg = toolkit.register(Toolkit.MODULE_MAIN, MAIN_U_KEY, new Toolkit.Listener() {
            @Override
            public void onUpdate(int module, int code, int[] ints) {
                try {
                    onKey(ints);
                } catch (Throwable t) {
                    Log.w(TAG, "wheel button action failed", t);
                    remember("error " + t);
                }
            }
        });
    }

    void stop(Toolkit toolkit) {
        toolkit.unregister(reg);
        reg = null;
    }

    /** For reports: the codes heard on update 133, oldest first. */
    public static String recent() {
        synchronized (seen) {
            if (seen.isEmpty()) return "(no wheel codes heard since Truck Tools started)\n";
            StringBuilder b = new StringBuilder();
            for (String s : seen) b.append(s).append('\n');
            return b.toString();
        }
    }

    private void onKey(int[] ints) {
        int fn = ints != null && ints.length > 0 ? ints[0] : -1;
        boolean ringing = ringing();
        boolean inCall = !ringing && inCall();
        String did;
        switch (fn) {
            case CODE_NEXT_SMART:
                did = ringing ? "answer" : "next track";
                press(ringing ? Fyt.KEY_CALL : Fyt.KEY_NEXT, ringing ? KeyEvent.KEYCODE_CALL : KeyEvent.KEYCODE_MEDIA_NEXT);
                break;
            case CODE_PREV_SMART:
                did = ringing || inCall ? "hang up" : "previous track";
                press(ringing || inCall ? Fyt.KEY_END : Fyt.KEY_PREV,
                        ringing || inCall ? KeyEvent.KEYCODE_ENDCALL : KeyEvent.KEYCODE_MEDIA_PREVIOUS);
                break;
            default:
                did = "not ours";
        }
        remember(java.util.Arrays.toString(ints) + " ringing=" + ringing + " inCall=" + inCall
                + " bt=" + UnitState.btPhone + " link=" + UnitState.linkState + " -> " + did);
    }

    private static void remember(String line) {
        String t = new SimpleDateFormat("HH:mm:ss", Locale.US).format(new Date());
        synchronized (seen) {
            seen.addLast(t + " " + line);
            while (seen.size() > KEEP) seen.removeFirst();
        }
        Log.i(TAG, "wheel " + line);
    }

    /**
     * True while a phone call rings. Guessed, not yet seen on the truck: FYT's Bluetooth phone
     * may not tell Android about calls, so both Android's call state and the audio mode are
     * checked. If neither works on the unit, this becomes a reading from the Bluetooth module.
     */
    private boolean ringing() {
        // The core service's own Bluetooth phone state, when it has reported one.
        if (UnitState.btPhone >= 0 && UnitState.ringing()) return true;
        try {
            TelephonyManager tm = (TelephonyManager) ctx.getSystemService(Context.TELEPHONY_SERVICE);
            if (tm != null && tm.getCallState() == TelephonyManager.CALL_STATE_RINGING) return true;
        } catch (Throwable ignored) {
        }
        try {
            AudioManager am = (AudioManager) ctx.getSystemService(Context.AUDIO_SERVICE);
            if (am != null && am.getMode() == AudioManager.MODE_RINGTONE) return true;
        } catch (Throwable ignored) {
        }
        return false;
    }

    /** True during a phone call (not ringing). Same guess and checks as ringing(). */
    private boolean inCall() {
        if (UnitState.btPhone >= 0 && UnitState.inCall()) return true;
        try {
            TelephonyManager tm = (TelephonyManager) ctx.getSystemService(Context.TELEPHONY_SERVICE);
            if (tm != null && tm.getCallState() == TelephonyManager.CALL_STATE_OFFHOOK) return true;
        } catch (Throwable ignored) {
        }
        try {
            AudioManager am = (AudioManager) ctx.getSystemService(Context.AUDIO_SERVICE);
            if (am != null && am.getMode() == AudioManager.MODE_IN_CALL) return true;
        } catch (Throwable ignored) {
        }
        return false;
    }

    /**
     * Presses a button the way the wheel itself does: the function code goes to the core service
     * (main cmd 133), which routes it to whatever is playing or calling, CarPlay included. Only
     * if the core service cannot be reached does it fall back to a plain Android key event.
     */
    private void press(int fytCode, int androidKey) {
        Toolkit t = toolkit;
        if (t != null && t.cmd(Toolkit.MODULE_MAIN, Fyt.MAIN_C_KEY, fytCode)) return;
        key(androidKey);
    }

    /** One key press, sent as the system user. Falls back to the input command. */
    private void key(int keyCode) {
        if (inject(keyCode)) return;
        try {
            Runtime.getRuntime().exec(new String[] {"input", "keyevent", String.valueOf(keyCode)});
        } catch (Exception e) {
            Log.w(TAG, "key " + keyCode + " failed", e);
        }
    }

    private static boolean inject(int keyCode) {
        try {
            Class<?> im = Class.forName("android.hardware.input.InputManager");
            Object inst = im.getMethod("getInstance").invoke(null);
            Method m = im.getMethod("injectInputEvent", android.view.InputEvent.class, int.class);
            long now = SystemClock.uptimeMillis();
            for (int action : new int[] {KeyEvent.ACTION_DOWN, KeyEvent.ACTION_UP}) {
                KeyEvent e = new KeyEvent(now, now, action, keyCode, 0, 0,
                        KeyCharacterMap.VIRTUAL_KEYBOARD, 0, 0, InputDevice.SOURCE_KEYBOARD);
                // 0 = INJECT_INPUT_EVENT_MODE_ASYNC
                if (!(Boolean) m.invoke(inst, e, 0)) return false;
            }
            return true;
        } catch (Throwable t) {
            return false;
        }
    }
}
