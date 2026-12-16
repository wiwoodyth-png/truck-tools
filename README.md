# Truck Tools

An Android app for the FYT head unit in Woody's 2013 Tundra, and the over-the-air channel it
updates itself from. After one USB install, everything arrives over wifi or the phone hotspot.

## What it does (0.2.0)

- **Updates itself.** About every 30 minutes on any network it reads `channel/manifest.json`,
  checks the signature, and installs a newer version with no prompt.
- **Remote commands and reports.** The manifest can carry one-time commands (status report,
  logs, a shell command, steering wheel snapshot, settings). Results and any crash go to a
  private reports repo.
- **Brightness from the sun**, with day and night levels, and a manual override from the
  pull-down that holds until the truck is turned off.
- **Steering wheel**: a guided button test (every button, headlights off and on, results sent
  automatically) and live readings of the six button lines.

## How the trust works

| Piece | Key | Where it lives |
|---|---|---|
| APK signature | public AOSP platform key | anywhere (it is public); lets the app run as the system user and install its own updates |
| `channel/manifest.json.sig` | Woody's update key (RSA) | private key on Woody's Mac only |
| Report token | sealed with the device secret | secret only in the USB build and on the unit |

The truck runs nothing it has not verified: a manifest must be signed by the update key, and the
APK must match the SHA-256 inside that signed manifest. GitHub access alone cannot push an update.
The report token can only write to `truck-tools-reports` and cannot touch this repo.

## Layout

- `app/` — source, `build.sh` (no Gradle), `tools/publish.py`, `tools/seal.py`, tests
- `channel/` — what the truck reads: `manifest.json`, `manifest.json.sig`, `apk/`
- `INSTALL.md` — the one-time USB install
