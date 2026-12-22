package com.woody.trucktools;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.location.Location;
import android.location.LocationListener;
import android.location.LocationManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.util.Log;

/**
 * Sets the screen level from the sun's height every minute.
 *
 * It sends the same command the stock brightness slider sends (main module, cmd 10, 0..100),
 * so it works inside whatever min/max the backlight range is set to. The stock system may
 * jump to its own day or night level when the headlights change, so the level is sent again
 * right after any headlight change, and once a minute regardless.
 *
 * Manual override: if the brightness changes and it was not us (the pull-down slider, the stock
 * sidebar, the stock settings), auto brightness holds off and leaves that level alone until the
 * truck is turned off (screen off, or the unit sleeping for 5+ minutes), then follows the sun
 * again. The level changes the stock system makes on its own when the headlights switch are
 * ignored, and so is the echo of our own command.
 */
public class AutoBrightnessService extends Service {

    static final String TAG = "TruckTools";
    private static final long TICK_MS = 60_000;
    private static final int REMOTE_EVERY_TICKS = 30;
    private static final long LOCATION_EVERY_MS = 30 * 60_000;
    private static final int NOTE_ID = 1;

    /** Last values, for the main screen to show. */
    static volatile double lastElevation = Double.NaN;
    static volatile int lastSentLevel = -1;
    /** True while the person's own brightness choice is being respected. */
    static volatile boolean manualHold;
    static volatile int manualLevel = -1;

    private long lastSentAt, lastLampChangeAt, lastTickAt;
    private boolean sawFirstLevel;
    private Toolkit.Registration levelReg;
    private android.content.BroadcastReceiver screenOff;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private Toolkit toolkit;
    private boolean steerReset;
    private Prefs settings;
    private Toolkit.Registration lampReg;
    private int lastLamp = -1;
    private WheelButtons wheel;
    private TripLog trips;

    static void start(Context c) {
        Intent i = new Intent(c, AutoBrightnessService.class);
        if (Build.VERSION.SDK_INT >= 26) c.startForegroundService(i); else c.startService(i);
    }

    static void stop(Context c) {
        c.stopService(new Intent(c, AutoBrightnessService.class));
    }

    @Override
    public void onCreate() {
        super.onCreate();
        settings = new Prefs(this);
        startForeground(NOTE_ID, buildNotification());
        // First start of a version that has the home screen: switch it on once. After that Woody's
        // choice in Truck Tools stands (and a crash loop switches it back off by itself).
        final android.content.SharedPreferences hp = HomeSetup.prefs(this);
        if (!hp.getBoolean("offered", false)) {
            new Thread(() -> {
                HomeSetup.turnOn(getApplicationContext());
                hp.edit().putBoolean("offered", true).commit();
            }, "home-setup").start();
        } else {
            new Thread(() -> HomeSetup.keep(getApplicationContext()), "home-keep").start();
        }
        CarPlayWatchdog.start(this);   // fixes CarPlay by itself; never restarts the unit (off switch in the app)
        EdgeStrip.start(this);   // swipe down from the top edge opens our controls (off switch in the app)
        BackGuard.start(this);   // Back on CarPlay goes Home (off switch in the app)
        WheelKeys.start(this);   // own wheel button reader, only when switched on (Settings)
        CarPlayConnect.start(this);   // our own "connecting" screen over Car Link's waiting screen
        toolkit = new Toolkit(this);
        toolkit.setConnectionListener(new Toolkit.ConnectionListener() {
            @Override
            public void onConnectionChanged(boolean connected) {
                if (connected && !steerReset) {
                    // Once per start (boot or app start): make sure the wheel is not left in the
                    // MCU's learning (detect) mode, where its buttons stop controlling the radio.
                    // The stock learning screen sends exactly this when it closes.
                    steerReset = true;
                    toolkit.cmd(Toolkit.MODULE_STEER, Fyt.STEER_C_DETECT, 0);
                    android.util.Log.i("TruckTools", "steering wheel detect mode switched off at start");
                }
                if (connected) apply(true);
            }
        });
        toolkit.bind();
        wheel = new WheelButtons(this);
        wheel.start(toolkit);
        trips = new TripLog(this);
        trips.start();
        watchNetwork();
        wifiBackOn("start");
        watchUnit();
        lampReg = toolkit.register(Toolkit.MODULE_MAIN, Fyt.MAIN_U_LAMPLET, new Toolkit.Listener() {
            @Override
            public void onUpdate(int module, int code, int[] ints) {
                int lamp = ints != null && ints.length > 0 ? ints[0] : -1;
                if (lamp != lastLamp) {
                    lastLamp = lamp;
                    lastLampChangeAt = System.currentTimeMillis();
                    // Let the stock day/night switch finish, then put our level back.
                    handler.postDelayed(new Runnable() {
                        @Override public void run() { apply(true); }
                    }, 1500);
                }
            }
        });
        levelReg = toolkit.register(Toolkit.MODULE_MAIN, Fyt.MAIN_U_BRIGHT_LEVEL, new Toolkit.Listener() {
            @Override
            public void onUpdate(int module, int code, int[] ints) {
                if (ints == null || ints.length == 0) return;
                onLevelReported(ints[0]);
            }
        });
        screenOff = new android.content.BroadcastReceiver() {
            @Override public void onReceive(Context c, Intent i) { endManualHold("screen off"); if (trips != null) trips.end("screen off"); }
        };
        registerReceiver(screenOff, new android.content.IntentFilter(Intent.ACTION_SCREEN_OFF));
        requestLocation();
        handler.post(tick);
    }

    private android.net.ConnectivityManager.NetworkCallback netCallback;
    private volatile long lastNetCheckAt;

    /**
     * Woody's rule: sync the moment any network connects (his hotspot in the truck), instead of
     * waiting up to 30 minutes for the next scheduled check. At most one extra check a minute.
     */
    private void watchNetwork() {
        try {
            android.net.ConnectivityManager cm = (android.net.ConnectivityManager) getSystemService(CONNECTIVITY_SERVICE);
            netCallback = new android.net.ConnectivityManager.NetworkCallback() {
                @Override public void onAvailable(android.net.Network n) {
                    long now = System.currentTimeMillis();
                    if (now - lastNetCheckAt < 60_000) return;
                    lastNetCheckAt = now;
                    Log.i(TAG, "network connected: checking in");
                    com.woody.trucktools.remote.RemoteJob.runSoon(getApplicationContext());
                }
            };
            cm.registerDefaultNetworkCallback(netCallback);
        } catch (Throwable t) {
            Log.w(TAG, "network watch failed", t);
        }
    }

    /**
     * CarPlay link, phone call and ignition, as the core service reports them (see UnitState).
     * Ignition off ends the trip and the manual brightness hold; ignition on (or waking from
     * sleep) switches Wi-Fi back on, makes sure our home screen is still the default and checks
     * in. The registrations live as long as the service; unbind() drops them.
     */
    private void watchUnit() {
        FlashLog.start(this, toolkit);   // read-only recorder for the flashing hunt
        toolkit.register(Toolkit.MODULE_MAIN, Fyt.MAIN_U_CARLINK, new Toolkit.Listener() {
            @Override public void onUpdate(int m, int c, int[] ints) {
                try { UnitState.onLink(AutoBrightnessService.this, ints); } catch (Throwable t) { Log.w(TAG, "link update failed", t); }
            }
        });
        toolkit.register(Fyt.MODULE_BT, Fyt.BT_U_PHONE_STATE, new Toolkit.Listener() {
            @Override public void onUpdate(int m, int c, int[] ints) {
                if (ints != null && ints.length > 0) UnitState.btPhone = ints[0];
            }
        });
        Toolkit.Listener power = new Toolkit.Listener() {
            @Override public void onUpdate(int m, int code, int[] ints) {
                if (ints == null || ints.length == 0) return;
                try {
                    boolean on = ints[0] == 1;
                    if (code == Fyt.MAIN_U_ACC_ON) {
                        if (UnitState.acc == ints[0]) return;
                        boolean first = UnitState.acc < 0;
                        UnitState.acc = ints[0];
                        if (first) return; // the starting value, not a change
                    }
                    Log.i(TAG, (code == Fyt.MAIN_U_ACC_ON ? "ignition " : "unit awake ") + (on ? "on" : "off"));
                    if (code == Fyt.MAIN_U_ACC_ON) FlashLog.ignition(on);
                    if (!on) {
                        endManualHold("ignition off");
                        if (trips != null) trips.end("ignition off");
                        // One check-in while the Wi-Fi is still up, so a parked truck sends the
                        // trip and picks up commands. It holds no wake lock and starts nothing
                        // the core service would wait for, so it cannot delay the sleep; if the
                        // unit sleeps first, the check simply runs at the next ignition on.
                        // Off: settings put global trucktools_checkin_at_off 0.
                        if (code == Fyt.MAIN_U_ACC_ON && android.provider.Settings.Global.getInt(
                                getContentResolver(), "trucktools_checkin_at_off", 1) != 0) {
                            com.woody.trucktools.remote.RemoteJob.runSoon(getApplicationContext());
                        }
                    } else {
                        wifiBackOn("ignition on");
                        new Thread(new Runnable() {
                            @Override public void run() { HomeSetup.keep(getApplicationContext()); }
                        }, "home-keep").start();
                        com.woody.trucktools.remote.RemoteJob.runSoon(getApplicationContext());
                    }
                } catch (Throwable t) {
                    Log.w(TAG, "power update failed", t);
                }
            }
        };
        toolkit.register(Toolkit.MODULE_MAIN, Fyt.MAIN_U_ACC_ON, power);
        toolkit.register(Toolkit.MODULE_MAIN, Fyt.MAIN_U_SLEEP_WAKE, power);
    }

    /**
     * Wi-Fi is the only way updates, reports and Rescue reach the truck. The Wi-Fi switch in the
     * control center therefore works like a manual brightness level: it holds for this drive, and
     * Wi-Fi comes back on by itself the next time the truck starts.
     */
    private void wifiBackOn(String why) {
        try {
            android.net.wifi.WifiManager w = (android.net.wifi.WifiManager)
                    getApplicationContext().getSystemService(WIFI_SERVICE);
            if (w != null && !w.isWifiEnabled()) {
                w.setWifiEnabled(true);
                Log.i(TAG, "Wi-Fi switched back on (" + why + ")");
            }
        } catch (Throwable t) {
            Log.w(TAG, "could not switch Wi-Fi on", t);
        }
    }

    /** Called whenever the core service reports the brightness level. */
    private void onLevelReported(int level) {
        long now = System.currentTimeMillis();
        if (!sawFirstLevel) { sawFirstLevel = true; return; }        // the starting value
        if (Math.abs(level - lastSentLevel) <= 1) return;            // our own command
        if (now - lastSentAt < 3000) return;                          // still settling after ours
        if (now - lastLampChangeAt < 5000) return;                    // stock day/night switch
        if (!settings.autoOn()) return;
        manualHold = true;
        manualLevel = level;
        Log.i(TAG, "manual brightness " + level + "; holding until the truck turns off");
    }

    static void endManualHold(String why) {
        if (manualHold) Log.i(TAG, "back to sun brightness (" + why + ")");
        manualHold = false;
        manualLevel = -1;
    }

    /** From the main screen: stop holding the manual level and follow the sun now. */
    static void resumeSun(Context c) {
        endManualHold("asked on screen");
        start(c);
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        apply(true);
        return START_STICKY;
    }

    @Override
    public void onDestroy() {
        handler.removeCallbacksAndMessages(null);
        try {
            ((LocationManager) getSystemService(LOCATION_SERVICE)).removeUpdates(locationListener);
        } catch (SecurityException ignored) {
        }
        toolkit.unregister(lampReg);
        toolkit.unregister(levelReg);
        wheel.stop(toolkit);
        trips.stop();
        try {
            if (netCallback != null) ((android.net.ConnectivityManager) getSystemService(CONNECTIVITY_SERVICE)).unregisterNetworkCallback(netCallback);
        } catch (Exception ignored) {
        }
        try { unregisterReceiver(screenOff); } catch (Exception ignored) {}
        toolkit.unbind();
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    private final Runnable tick = new Tick();

    // Named classes rather than anonymous ones in field initialisers: d8 8.2 crashes on those.
    private final class Tick implements Runnable {
        private int ticks;

        @Override
        public void run() {
            long now = System.currentTimeMillis();
            // A long gap between ticks means the unit slept (truck off): forget the manual level.
            if (lastTickAt != 0 && now - lastTickAt > 5 * 60_000) {
                endManualHold("unit slept");
                wifiBackOn("unit slept");
            }
            lastTickAt = now;
            apply(false);
            // Backup for the scheduled job: check the update channel every 30 minutes from here
            // too (first time one minute after start), in case the unit's job scheduler holds
            // the job back.
            if (ticks % REMOTE_EVERY_TICKS == 1) {
                new Thread(new Runnable() {
                    @Override public void run() {
                        try {
                            com.woody.trucktools.remote.RemoteJob.cycle(getApplicationContext(), null);
                        } catch (Throwable t) {
                            Log.w(TAG, "remote cycle from service failed", t);
                        }
                    }
                }, "remote-cycle-svc").start();
            }
            ticks++;
            handler.postDelayed(this, TICK_MS);
        }
    }

    private void apply(boolean force) {
        if (!settings.autoOn()) return; // the service keeps running for updates and reports
        if (manualHold) return;          // the person chose a level; leave it until truck off
        double elev = Sun.elevation(System.currentTimeMillis(), settings.lat(), settings.lon());
        int level = Sun.level(elev, settings.nightLevel(), settings.dayLevel(), -6, 10);
        lastElevation = elev;
        if (force || level != lastSentLevel) {
            if (toolkit.cmd(Toolkit.MODULE_MAIN, Fyt.MAIN_C_BRIGHT_LEVEL, level)) {
                lastSentLevel = level;
                lastSentAt = System.currentTimeMillis();
                Log.i(TAG, String.format("sun %.1f deg -> level %d", elev, level));
            }
        }
    }

    // ---- location ------------------------------------------------------------------

    private void requestLocation() {
        if (checkSelfPermission(android.Manifest.permission.ACCESS_FINE_LOCATION)
                != PackageManager.PERMISSION_GRANTED) {
            return; // stays on the last fix, or San Francisco
        }
        LocationManager lm = (LocationManager) getSystemService(LOCATION_SERVICE);
        try {
            for (String provider : lm.getProviders(true)) {
                Location l = lm.getLastKnownLocation(provider);
                if (l != null && l.getTime() > settings.fixTime()) save(l);
            }
            if (lm.isProviderEnabled(LocationManager.GPS_PROVIDER)) {
                lm.requestLocationUpdates(LocationManager.GPS_PROVIDER, LOCATION_EVERY_MS, 5000f,
                        locationListener, Looper.getMainLooper());
            }
        } catch (SecurityException | IllegalArgumentException e) {
            Log.w(TAG, "location unavailable", e);
        }
    }

    private void save(Location l) {
        settings.setFix(l.getLatitude(), l.getLongitude(), l.getTime());
    }

    private final LocationListener locationListener = new Fix();

    private final class Fix implements LocationListener {
        @Override public void onLocationChanged(Location l) { save(l); }
        @Override public void onStatusChanged(String p, int s, Bundle b) {}
        @Override public void onProviderEnabled(String p) {}
        @Override public void onProviderDisabled(String p) {}
    }

    // ---- notification --------------------------------------------------------------

    private Notification buildNotification() {
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        Notification.Builder b;
        if (Build.VERSION.SDK_INT >= 26) {
            nm.createNotificationChannel(new NotificationChannel(
                    "auto", "Bubbie Truck", NotificationManager.IMPORTANCE_MIN));
            b = new Notification.Builder(this, "auto");
        } else {
            b = new Notification.Builder(this).setPriority(Notification.PRIORITY_MIN);
        }
        PendingIntent open = PendingIntent.getActivity(this, 0,
                new Intent(this, MainActivity.class), PendingIntent.FLAG_UPDATE_CURRENT);
        return b.setSmallIcon(R.drawable.ic_sun)
                .setContentTitle("Bubbie Truck running")
                .setContentText("Brightness and updates")
                .setContentIntent(open)
                .setOngoing(true)
                .build();
    }
}
