# Truck Tools (app)

The Android app for Woody's FYT head unit (2013 Tundra), shown on screen as Bubbie Truck.
What it does is listed in the top-level `README.md`; how to publish and what is known about the
unit is in `CLAUDE.md`.

It talks to the seller's core service `com.syu.ms` through its open toolkit service (codes in
`src/com/woody/trucktools/Fyt.java`). The system build is signed with the public AOSP platform
key and runs as the system user; plan B (`FLAVOR=b`) is signed with its own key and runs as a
normal app. Test stand-ins for the seller's apps are in `test/fakems` and `test/fakecarlink`.

## Build

No Gradle. Needs JDK 17+, platform 27 (`android-8.1.0/`) and build-tools 36.1 from
dl.google.com. Build-tools 34's d8 crashes on JDK 21 class files.

    TT_KS_PASS="$(cat keys/keystore-password.txt)" ./build.sh <sdk dir> keys/trucktools.keystore TruckTools.apk

Keep `keys/`. An update signed with a different key will not install over this one.

## Tests

- `test/SunTest.java`: solar elevation against solstice noon heights and SF sunrise and sunset,
  plus the brightness curve. All pass.
- `test/fakems/`: a stand-in for `com.syu.ms` with the same Binder contract and fake data. On an
  Android 8.1 emulator (1024x600) the app connected, registered for updates, sent brightness and
  reapplied it 1.5 s after each fake headlight change, showed live lines and the learned table,
  turned detect mode on and off, and recorded CSV after the permission dialog.
- Not tested: the real unit. The command codes come from the stock apps' own code paths, but
  whether the real MCU honours them is checked on the truck.
