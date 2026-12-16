# Truck Tools: how to work on it

Read README.md first. This file is the runbook for any session that publishes an update, sends
a command to the truck, or reads what the truck sent.

## Golden rule: never break the updater

The only way back from an update that breaks `RemoteJob` / `UpdateManager` / the service is a
USB stick, and Woody has said USB is a last resort. Before publishing any update:

1. Build the channel APK and run the emulator test in `app/README.md` (fake `com.syu.ms` from
   `app/test/fakems`, local channel via `adb shell settings put global trucktools_channel
   http://10.0.2.2:8000/`).
2. Prove on the emulator that the NEW build can itself update to a build after it (publish
   code N+1 locally, see it install with no prompt). An update that cannot update again is not
   shippable.
3. Then publish to `channel/` and push.

## Keys (never in this repo)

On Woody's Mac in `~/Downloads/Claude Head Unit/TruckTools/keys/`:
`update-key.pem` (signs manifests), `platform.pk8` + `platform.x509.pem` (public AOSP platform
key, signs APKs), `device-secret.bin` (USB build only), `report-token.sealed`.
Stage them from the Mac when the session is linked to it. Never commit them.

## Publish an update

```
cd app
VERSION_CODE=<n> VERSION_NAME=<x.y.z> ./build.sh <sdk> channel ../out-channel.apk
python3 -I tools/publish.py --channel ../channel --key <keys>/update-key.pem \
    --apk ../out-channel.apk --code <n> --name <x.y.z> --notes "..." \
    --commands <commands.json> --token-sealed "$(cat <keys>/report-token.sealed)"
```
Always pass `--token-sealed` so a freshly installed unit can switch reports on. The SDK is
platform 27 plus build-tools 36.1 from dl.google.com (34's d8 crashes on JDK 21 classes).

## Send a command without a new version

Republish the manifest with the same version code and a commands file. Each command needs a new
unique `id`; ids already run are ignored. Ops: `report`, `logs`, `shell` (args.cmd, args.seconds
up to 300), `swc_table` (args.seconds), `settings` (args.day, args.night, args.auto), `noop`.
The truck picks commands up within about 30 minutes, or straight away when the app is opened.

## Read what the truck sent

Private repo `wiwoodyth-png/truck-tools-reports`, folder `reports/<unit serial>/`. Files:
`online-v<code>-*.txt` (first check-in of each version), `<command id>-<op>.txt`,
`crash-*.txt`, `button-test-*.txt` (guided test with a summary table and raw 100 ms samples),
`wheel-*-recording.txt` (live readings recordings), `install-failed-*.txt`.

## Head unit facts

FYT, Spreadtrum SC7731E (`sp7731e_1h10`), real Android 8.1 (API 27) shown as "14". Core
service `com.syu.ms` exposes `com.syu.ms.toolkit` with no permission. Codes the app uses are in
`app/src/com/woody/trucktools/Fyt.java`. Full audit: `claude/tundra-head-unit-findings.md` in
Woody's Ideas project.
