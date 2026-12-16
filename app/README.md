# Truck Tools

A small Android app for Woody's FYT head unit (2013 Tundra). Version 0.1.0, 15 Dec 2026.

- Auto brightness from the sun's height (GPS, NOAA solar position), sent as the same command
  the stock brightness slider uses (main module, cmd 10, 0 to 100). Reapplied after every
  headlight change.
- Steering wheel diagnostics: the six raw button lines live, headlight state, the learned table,
  and recording to CSV. It turns the MCU's detect mode on while open and off on leaving or on a
  crash. Read-only: it never writes the learned table.

Talks to `com.syu.ms` through its open toolkit service; see `claude/tundra-head-unit-findings.md`
in the Ideas project for the contract. Signed with its own key (`keys/`), not the platform key:
nothing in 0.1.0 needs system rights.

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
