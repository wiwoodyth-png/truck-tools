# Truck Tools

An Android app for the FYT head unit in Woody's 2013 Tundra, and the over-the-air channel it
updates itself from. After one USB install, everything arrives over wifi or the phone hotspot.

## What it does (as of 0.7.0, 16 Dec 2026)

The program is called Bubbie Truck on screen. Package and repo keep the name Truck Tools.

- **Updates itself, and asks first.** About every 30 minutes on any network it reads
  `channel/manifest.json`, checks the signature, downloads a newer version and waits for Woody to
  tap Install now. A second small app, Rescue, reinstalls it if an update ever breaks it.
- **Remote commands and reports.** The manifest can carry one-time commands (status report, logs,
  a shell command, steering snapshot, settings, app install). Results and any crash go to a
  private reports repo.
- **Own home screen and control center**, with the seller's home screen kept as the fallback.
- **CarPlay care.** Reads the real link state from the core service, keeps Back from ending
  CarPlay, shows its own connecting screen, offers Restart CarPlay (never reboots by itself), and
  says so when a USB stick is in the way.
- **Equalizer** in its own look, driving the seller's sound effect, with Reset.
- **Trips**, **brightness from the sun**, **steering wheel** button test and call/track keys.
- **Apps**: installs apps on command (Aurora Store for the rest).

`CLAUDE.md` is the runbook and holds the facts learned from the seller's code and the truck.

## How the trust works

| Piece | Key | Where it lives |
|---|---|---|
| APK signature | public AOSP platform key | anywhere (it is public); lets the app run as the system user and install its own updates |
| `channel/manifest.json.sig` | Woody's update key (RSA) | private key in the project's key folder, original on Woody's Mac; never in this repo |
| Report token | sealed with the device secret | secret only in the USB build and on the unit |

The truck runs nothing it has not verified: a manifest must be signed by the update key, and the
APK must match the SHA-256 inside that signed manifest. GitHub access alone cannot push an update.
The report token can only write to `truck-tools-reports` and cannot touch this repo.

## Layout

- `app/` — source, `build.sh` (no Gradle), `tools/publish.py`, `tools/seal.py`, tests
- `channel/` — what the truck reads: `manifest.json`, `manifest.json.sig`, `apk/`
- `INSTALL.md` — the one-time USB install
