# Truck Tools 0.1.0: putting it on the head unit

About 15 minutes in the truck, engine running. You need a USB stick (the one you used for the
update is fine).

## Before you go out

1. Copy `TruckTools-0.1.0.apk` from this folder onto the USB stick.

## In the truck

### A. Fix the brightness range first (2 minutes, no app needed)

1. Open **Settings**, then **Factory settings**, and enter **3368**.
2. Tap the **backlight current adjustment** button. It asks for a second password: try
   **3368**, and if that is refused, **5768**.
3. Set the minimum to **5** and the maximum to **80**, then save.

### B. Install the app

1. Plug the USB stick into either USB cable.
2. Open the **File Manager** app, tap **USB1** (or USB2), and tap `TruckTools-0.1.0.apk`.
3. Tap **Install**. If it says installs from this source are blocked, tap **Settings**, turn on
   **Allow from this source**, go back and tap **Install** again.
4. Open **Truck Tools** from the app list. Tap **Allow** when it asks for location.
5. The line under the title should say **Connected to head unit**. If it does not, take a photo
   of the screen.

### C. Record the steering wheel buttons (5 minutes)

1. In Truck Tools, tap **Open diagnostics**. (The wheel may not control the radio while this
   screen is open. It goes back to normal when you leave it.)
2. Headlights **off**. Tap **Record to file** and tap **Allow** if asked.
3. Press and hold each button for about one second, with a two-second gap, in this order:
   Vol +, Vol -, Seek up, Seek down, Mode, Phone (answer), Hang up, Voice.
4. Turn the headlights **on** and press the same buttons in the same order.
5. Tap **Stop recording**, then press Back.

### D. Turn on auto brightness

On the main screen, turn on **Auto brightness from the sun**. The day and night sliders set how
bright it gets at noon and after dark.

### E. Bring the recording home

1. In **File Manager**, open **Internal**, then the **TruckTools** folder.
2. Select both files (`wheel-....csv` and `learned-....txt`), tap **Copy**, open **USB1**, and
   tap **Paste**.
3. At home, drop the two files into the `Claude Head Unit` folder on your Mac and tell Claude.

If the files are not in Internal/TruckTools, they are in Internal/Android/data/com.woody.trucktools/files.
