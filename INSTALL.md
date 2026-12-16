# Truck Tools 0.2.0: the one and only USB install

About 15 minutes in the truck, engine running, parked. After this, every update and every test
result travels over wifi.

## On the stick

- `TruckTools-0.2.0.apk`: the app.
- `TruckTools-Rescue.apk`: a small helper that can reinstall Truck Tools over wifi if an update
  ever breaks it.
- `Plan-B/TruckTools-0.2.0-planB.apk`: only if the unit refuses the first one (step 3).

## In the truck

### 1. Brightness range (2 minutes)

1. Open **Settings**, then **Factory settings**, and enter **3368**.
2. Tap the **backlight current adjustment** button. If it asks for a second password, enter
   **3368**; if that is refused, **5768**.
3. Set the minimum to **5** and the maximum to **80**, then save.

### 2. Connect the head unit to your phone's hotspot (once; it remembers)

1. On the iPhone: **Settings → Personal Hotspot → Allow Others to Join** on.
2. On the head unit: **Settings → Wi-Fi**, tap your iPhone's name, enter the hotspot password.
   CarPlay over the cable keeps working at the same time.

### 3. Install the apps

1. If the old Truck Tools 0.1.0 is on the unit, uninstall it first (hold its icon, Uninstall).
2. Plug the USB stick into the empty USB cable.
3. Open the **File Manager** app, tap **USB1** (or USB2), tap `TruckTools-0.2.0.apk`, tap
   **Install**. If it says installs from this source are blocked, tap **Settings**, turn on
   **Allow from this source**, go back and tap **Install**.
4. Then tap `TruckTools-Rescue.apk` and **Install** it the same way.
5. Open **Truck Tools Rescue** once from the app list, then go back. That is all it needs.

**If step 3 says "App not installed":** the unit refused the system version. Use the backup
instead: open the **Plan-B** folder on the stick, install `TruckTools-0.2.0-planB.apk`, and skip
the Rescue app (it cannot install either). Everything else is the same, with one difference:
when an update arrives, Android asks first. The first time, tap **Settings**, turn on **Allow
from this source**, go back, and tap **Install**. After that, each update is just **Install**.

### 4. Check it reached the internet

1. Open **Truck Tools**, scroll down, tap **Updates and remote**, then **Check now**.
2. It should say **Up to date** and **Remote reports: on**. Claude now gets a check-in report
   and a snapshot of your steering wheel setup automatically.

### 5. Guided button test (3 minutes)

1. Back on the main screen, tap **Guided button test**.
2. Headlights off, tap **start**. When it says **PRESS AND HOLD**, hold that button until it
   says let go. It goes through all 8 buttons.
3. At halfway, turn the headlights on and tap **continue**. Same 8 buttons.
4. Done. The results go to Claude on their own. You can remove the USB stick.

### 6. Turn on auto brightness

On the main screen, turn on **Auto brightness from the sun**. Set the **day** and **night**
sliders to the levels you like; it remembers them. If you change brightness from the pull-down,
it keeps your choice until the truck is turned off.

That's it. Leave the hotspot on when you drive and the truck will pick up updates by itself.
