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

Steps 1 and 2 run unattended with `app/test/run-update-tests.sh <old.apk> --new <new.apk> --new-b
<new-b.apk>` (old = what the truck runs, for example the 0.6.2 file in the USB kit). It boots the
tt27 emulator if needed, installs the old build, takes old to new and new to next (built from the
tree as code + 1) through the Install button, checks the Rescue hold (held while waiting, 180
after), a stick-style `install -r`, plan B, and that Bubbie Truck never crashed. PASS or FAIL per
step, exit code 0 only when all pass, about 10 minutes. Without `--new` it builds new from the tree.

## Three apps on the unit

- **Truck Tools, system build** (platform key, runs as the system user, installs updates silently).
- **Truck Tools, plan B** (`FLAVOR=b`, own key `trucktools.keystore`, normal app): only if the unit
  refused the system build. It downloads `apkAlt`, and the driver taps Install for each update.
  Every publish must include both (`--apk` and `--apk-alt`).
- **Truck Tools Rescue** (`app/rescue/`, platform key, never updated): reads the same channel
  hourly and installs the system build if Truck Tools is missing or has been behind for 3+ hours.
  Truck Tools wakes it on every check (Android holds alarms back from never-opened apps). If a
  bad update ever bricks Truck Tools' updater, publish a fixed higher version and Rescue installs
  it within about 4 hours, or straight away if Woody opens Rescue and taps Fix.
  Known limits (audit, 16 Dec 2026): versions before 0.6.1 release the one-week Rescue hold only
  after the NEW version's first good check, so a version that is broken at start leaves Rescue
  waiting a week (Fix still works at once); from 0.6.1 the old version releases the hold before it
  installs. Rescue re-arms its alarm on every wake, so it really checks about every 5 minutes
  while the unit is on. If Truck Tools is ever uninstalled, Rescue reinstalls it but it stays
  asleep until opened and has lost the device secret (reports stay off): never uninstall it.

## Keys (never in this repo)

In the project files folder `truck-tools-keys/` (since 16 Dec 2026; copy into `app/keys/`, which
is gitignored, to build and sign), with the originals on Woody's Mac in
`~/Downloads/Claude Head Unit/TruckTools/keys/`:
`update-key.pem` (signs manifests), `platform.pk8` + `platform.x509.pem` (public AOSP platform
key, signs APKs), `device-secret.bin` (USB build only), `report-token.sealed`.
Stage them from the Mac when the session is linked to it. Never commit them.

## Publish an update

```
cd app
VERSION_CODE=<n> VERSION_NAME=<x.y.z> ./build.sh <sdk> channel ../out-channel.apk
FLAVOR=b VERSION_CODE=<n> VERSION_NAME=<x.y.z> ./build.sh <sdk> channel ../out-channel-b.apk
python3 -I tools/publish.py --channel ../channel --key <keys>/update-key.pem \
    --apk ../out-channel.apk --apk-alt ../out-channel-b.apk --code <n> --name <x.y.z> --notes "..." \
    --commands <commands.json> --token-sealed "$(cat <keys>/report-token.sealed)"
```
`publish.py` refuses to write a channel when the APK's real version code differs from `--code`
(the truck would reinstall it at every check), when plan B is missing (`--no-alt` to override on
purpose), when the code is lower than the live one, or when `--key` is not the key the app trusts.
`--check-only` runs those checks and writes nothing. Build from a pushed commit, and rerun the
emulator test on the exact build that will be published.
Always pass `--token-sealed` so a freshly installed unit can switch reports on. The SDK is
platform 27 plus build-tools 36.1 from dl.google.com (34's d8 crashes on JDK 21 classes).

## Send a command without a new version

Republish the manifest with the same version code and a commands file. Each command needs a new
unique `id`; ids already run are ignored. Ops: `report`, `logs`, `shell` (args.cmd, args.seconds
up to 300), `swc_table` (args.seconds), `settings` (args.day, args.night, args.auto), `noop`.
From 0.3.0: `toolkit` (args.module, args.cmd, args.ints, args.strs, args.listen, args.seconds up
to 30: one command to com.syu.ms with the updates heard around it) and `module_dump`
(args.modules, args.maxCode, args.seconds: read-only snapshot of every update code).
From 0.6.0: `install_app` (args.url: https or a path under the channel such as
`apps/AuroraStore-4.8.5.apk`, args.sha256, args.package, optional args.splits [{url, sha256}],
args.allowInstalls: lets that app install others without the unknown-sources screen) and
`uninstall_app` (args.package). Both refuse com.woody.*, com.syu.*, com.fyt.*, com.android.*,
com.google.android.* and system-image apps, so they cannot touch the updater. Silent on the system
build; plan B shows Android's prompt. Send them in a republish AFTER the truck reports
`online-v6` (an older build marks them run and answers "unknown op"). Ready file:
`commands/apps-after-060.json` (Aurora Store plus a DRM and storage check).
From 0.11.0 (send only after the truck reports `online-v19` or later): `pull` (args.path file or
folder, args.maxMb default 40 up to 300, args.match: zipped and uploaded to the reports repo as
`<id>-pull.zip.001`, `.002` ... in 3 MB parts; `cat` them in order to get the zip; the text report
lists files, skips and the zip's sha256), `push` (args.path plus args.b64, or args.url with
args.sha256; an existing file is first copied to `<path>.bak-bubbie`), `session` (args.minutes:
lengthens a running Remote session, 0 ends it; cannot start one) and `say` (args.text: shown on
the unit's screen, use it to tell Woody you are done). Remote session: Woody taps the button on
the Updates screen; for 60 minutes the unit checks every 20 seconds and reads the manifest through
api.github.com, which has no cache, so a republish arrives in seconds. First batch for the first
session: `commands/2026-12-17-live-session.json`. Woody's rule for remote work (17 Dec 2026): full
access, but nothing that can brick it: no reflash, no partition writes, leave the updater alone.
From 0.13.0 (send only after `online-v23` or later): `swc_record` (args.seconds up to 120: the six
raw wheel inputs every 100 ms with the lights state; uses detect mode, so the wheel buttons do
nothing while it runs; learns and saves nothing). `swc_table` only reads the saved table.
From 0.14.0 (code 25; send only after `online-v25` or later): `swc_record` leaves detect mode
off by default and reads the inputs with the steer module's `get(1, [input])`, so the wheel
buttons keep working; `args.detect` true gives the old behaviour. Its summary line says whether
anything moved: if nothing moved although a button was pressed, the MCU sends inputs only in
detect mode.
Rules learned in the live session of 17 Dec 2026: never start a screen or send a key remotely
while Woody is in CarPlay without telling him first; the unit has no `awk`; its logcat is flooded
by ` Gps ` lines (filter them out); a large `pull` blocks every later command until it is done;
on the neighbor's Wi-Fi (where the truck parks) keep traffic small.
`--commands` run on every version; `--more-commands` only on 0.3.0+, so a manifest that upgrades
an older build can carry commands for the new one. Commands run BEFORE an install in the same
check, so commands that need a new version must go in `--more-commands` or a later republish.
raw.githubusercontent.com caches for up to 5 minutes: a republish reaches the truck 0 to 5
minutes later.

## Updates ask first (0.3.0 and later)

A newer version downloads and verifies by itself, then waits on the Updates screen (and a
notification) for Woody to tap Install now. While it waits, Truck Tools sets the global setting
`trucktools_rescue_stuck_min` to 43200 (30 days; 10080 before 0.9.0) so Rescue does not install it behind his back, and back to
180 afterwards. `publish.py --force` sets a signed `force` flag that installs without asking:
emergencies only (a broken prompt must never trap a fix). Plan B always asks (Android's prompt).
The truck picks commands up within about 30 minutes, or straight away when the app is opened.

## Read what the truck sent

Private repo `wiwoodyth-png/truck-tools-reports`, folder `reports/<unit serial>/`. Files:
`online-v<code>-*.txt` (first check-in of each version), `<command id>-<op>.txt`,
`crash-*.txt`, `button-test-*.txt` (guided test with a summary table and raw 100 ms samples),
`wheel-*-recording.txt` (live readings recordings), `install-failed-*.txt`.

## Head unit facts

FYT, Spreadtrum SC7731E (`sp7731e_1h10`), real Android 8.1 (API 27) shown as "14". Home screen
(0.4.0): `cmd package set-home-activity <component>` (Android 8.1 has no `pm set-home-activity`);
installing a second home app clears Android's choice, so Truck Tools sets it right after install. Core
service `com.syu.ms` exposes `com.syu.ms.toolkit` with no permission. Codes the app uses are in
`app/src/com/woody/trucktools/Fyt.java`. Full audit: `claude/tundra-head-unit-findings.md` in
Woody's Ideas project.

Facts read from the seller's code on 16 Dec 2026 (decompiled, not yet seen on the truck; the
app records them in every report so the first drives confirm or correct them):
- CarPlay link: `com.syu.ms` main update 182 = `[mode, state]`, state 5 connected, 3 idle, 4
  linking, 6/7 handshake. `sys.carlink.type` is 1 while connected. `sys.fyt.carplay` and the log
  line `lscarplay_wait_disconnect` do NOT mean a session is up.
- Clean CarPlay disconnect: start service action `com.syu.carlink.disconnect` in `com.syu.carlink`.
- Phone: Bluetooth module 2 update 9 (2 idle, 3 dialing, 4 ringing, 5 talking). Main cmd 133
  `[code]` presses a key the vendor way (5 call, 6 end, 87 next, 88 previous).
- Ignition: main update 50 (ACC on/off), 43 (sleep/wake). At sleep ms force-stops other apps
  except ones with a HOME activity; the framework falls back to `ro.fyt.launcher` when no default
  home is saved, so the app re-sets its home at ignition on.
- Steering table lives in the MCU; reading it needs detect mode on (`cmd(2,[1])`); `cmd(3)` WIPES
  it. Equalizer on this unit is the software effect fed by `persist.fyt.ValueForEQ` (15 values)
  and re-applied by action `com.syu.flashEQ`; the chip sound commands do nothing here.
- Never send main cmd 38 (factory reset). The seller's update zip wipes data (`twipe_data`).
- Seen on the truck 16 Dec 2026 (0.6.2): main update 182 works (4, 6, 7, then 5). A USB stick on
  the one USB port takes the iPhone's place and ends CarPlay; no recovery step can help.
- Home: the framework uses the normal resolver (saved default first, `ro.fyt.launcher` only as
  fallback), but the stock launcher's boot task stays in the home stack and "go home" brings it
  back. Fix: HomeActivity has its own task affinity and `HomeSetup.claim` force-stops the old
  launcher (the seller's launcher chooser does the same). Leave launcher74 installed and enabled.
- Back on the CarPlay screen finishes Car Link, whose onDestroy stops the session (Home only
  pauses it). The unit's Back is an injected key, which accessibility key filters never see, so
  `BackGuard` holds focus with a 1 pixel window while Car Link is in front and linked and turns
  Back into Home. Off: global setting `trucktools_back_guard` 0. Test app: `app/test/fakecarlink`.
- Steering learning (module 10): `cmd(2,[1])` detect on, hold the wheel button (update 2 leaves
  50), `cmd(1,[slot])` assigns it, `cmd(4)` saves, `cmd(2,[0])` off. Slots: 1 mode, 2 mute, 3 vol
  up, 4 vol down, 5 previous, 6 next, 8 answer, 9 hang up, 10 play/pause. Seller's screen:
  `com.syu.steer/.Launch`. `cmd(3)` and `cmd(5,[3])` wipe.
- `logcat -t N -s tags` cuts to the last N lines before filtering: pipe through grep instead.
- Radio (read from the seller's code, not yet run on the truck): radio is module 1. Main cmd 0
  `[1]` makes radio the sound source, `[0]` lets go. Radio cmd 13 `[3, freq]` tunes (FM in 10 kHz
  units, 8750 = 87.5 MHz), 3/4 step, 5/6 seek, 11 `[band]` (27 FM1, 30 AM1), 12 `[area]`
  (0 USA, 2 Europe, 3 Eastern Europe; the truck reported 3). Updates: 0 band, 1 frequency,
  2 area, 21 stereo, 22 seek state, 26 station name. Seller's screen: `com.syu.radio/.Launch`.
- Seller apps that may be switched off with `pm disable-user --user 0 <pkg>` (undo: `pm enable`):
  `com.syu.market` (store, cleartext updater, reports app starts), unused launcher skins
  `com.android.launcher4/5/8/14/22`, and, after checking the names on the unit, the gallery, tv,
  guide, one-key-navi and Tima apps. One at a time, reboot between. NEVER: `com.android.launcher74`,
  `com.syu.ms`, `.us`, `.ss`, `.eq`, `.carlink`, `.ps`, `.canbus`, `.bt`, `.radio`, `.frontvideo`,
  `.steer`, `.settings`, `com.fyt.screenbutton`, SystemUI.
- Bluetooth (seen in the truck's reports, 16 Dec 2026): the unit runs the standard Android stack
  (`sys.fyt.bluetooth_type` 0) with `HeadsetClientService`, `PbapClientService` and
  `A2dpSinkService`, so paired devices, hands-free calls and serial (SPP) links go through normal
  Android APIs. `PhoneActivity` uses the hidden `android.bluetooth.BluetoothHeadsetClient`
  (profile 16) by reflection; all its methods exist on API 27 (checked on the emulator), but no
  call has been made on the truck yet, so the Phone tile should stay on `com.syu.bt` until one
  test call (dial, answer, hang up, sound in the speakers) passes. With CarPlay connected the
  iPhone has no Bluetooth phone link, so the screen is for times without CarPlay.
- Engine log (0.10.0): `ObdLog` starts with each trip only when a paired device's name looks like
  an OBD2 adapter (or its address is in global `trucktools_obd_mac`, or `trucktools_obd_tcp` holds
  host:port for a Wi-Fi adapter or the test server). It sends read requests only (modes 01, 03,
  07, 09; never 04) and queues `obd-<trip stamp>.txt` in the format of the reports repo's
  `site/README.md`. Off: `settings put global trucktools_obd 0`. Parser check with canned
  replies: `app/test/obd/run.sh`. No adapter has been on the truck yet.
- Seller's phone codes (read from `com.syu.bt` FinalBt / Ipc_New on 17 Dec 2026, not run on the
  truck; kept as the fallback if `PhoneActivity`'s Android path fails a truck call). Bluetooth is
  module 2. Commands: 7 dial (strs[0] = number), 6 key (ints[0]: 0 green/answer, 1 hang up,
  digits 0-9 = 2..11, star 12, hash 13; also the tone during a call), 8 redial, 24 connect
  (strs[0] = MAC), 13 cut link, 26 download phonebook. Updates: 9 phone state (0 disconnected,
  1 connecting, 2 idle, 3 dialing, 4 ringing, 5 talking, 6 pairing, 7 conference), 7 phone name,
  6 phone MAC, 8 call number, 12 talk time, 5 paired list, 22 phonebook, 35 call log. Call sound
  to the speakers: main cmd 0 `[2]` (phone as source), `[0]` to let go. Do not send 40 or 41
  (delete pairings).
- Files and status (0.12.0): `FilesActivity` browses shared storage and every volume under
  `/storage`; it opens files through the read-only `FilesProvider` (the system user cannot grant
  URI permissions, so the provider is exported but limited to shared storage and sticks), installs
  an `.apk` after a confirm through `AppInstaller.installLocal` (same refusals as `install_app`, so
  Bubbie Truck, Rescue and stock apps cannot be replaced from a stick), and deletes only below
  those roots after a second question. `StatusActivity` is read-only. Not seen on the truck: how a
  stick is named under `/storage`, and whether the system user may delete on it.
- Seen on the truck 17 Dec 2026 (0.12.0, live session):
  - `BackGuard`'s focus window did turn Back into Home with CarPlay alive, but Car Link's picture
    stayed black on every return (focus taken 20 ms after resume). The truck has
    `trucktools_back_guard` 0 since then. Car Link logs its life under tag `HDL`
    (`onBackPressed`, `onDestroy`, `linkStop`, `Start Projection`).
  - Siri or dictation on the iPhone makes Car Link bring itself to the front (CarPlay notify 108).
    The seller's recents clear-all also ends CarPlay.
  - Radio: the seller's radio works; ours did not tune. Real codes (from `com.syu.ms`): band values
    FM1..3 = 65536..65538, AM1..2 = 0, 1; tune is radio cmd 13 `[1, freq]`; the tuner opens only
    while the app id is radio (main update 0 = 1); with `sys.fyt.radio_type` 4 commands may be
    relayed to `com.syu.radio`'s service, where area is ignored. Area 3 gives 9 kHz AM steps.
  - Lip sync: `persist.fyt.ASPEnable` false clearly shortens the sound delay and switches the
    equalizer and bass off. Changing a preset made a short scratch (0.13.0 mutes around it).
  - Steering: factory settings (password 3368) had no CAN box set; the menu lists Tundra only under
    TD (2010/2014) and HIWORLD (2014+); neither produced data, setting is back on NULL
    (`realCanbusId = 0` in logcat tag `hzq`). The key inputs go noisy with the lights on:
    wiring (wheel ground), see the research file section 5. Menu data:
    `content query --uri content://com.syu.protocolProvider/protocol_carbox_listall`.
  - GPS gives a fix every second; the trip log uploads. The unit sleeps at ignition off (uptime
    ran through the night) and sends nothing while asleep. It joins the neighbor's Wi-Fi where
    the truck is parked. MCU: `2024.04.30 NOR_812L_F2L_CMS32P32F32 Ver 3.0(FYT)`.
  - `build.sh` used to go on after a javac error; it now exits 4.
- Read from the seller's `com.syu.ms` on 18 Dec 2026 (decompiled; not all seen on the truck):
  - Toolkit `get` (IRemoteModule transaction 2, same arguments as `cmd`, answers a flag and then
    ints, floats, strings): steer `get(0, [i])` is saved table entry i (0..49), `get(1, [ch])` the
    last value the MCU sent for wheel input ch (0..5). Neither needs detect mode, but the values
    come from MCU frames 81..86 and the MCU decides when to send them (unknown outside detect
    mode). `Toolkit.get` wraps it; the Wheel wiring check screen (Settings, Steering wheel
    buttons; `WiringActivity`) shows the six values, the lights state and a steady or noisy line.
  - Ignition off: the MCU repeats frame 0x89 0x53. `com.syu.ms` then sets `sys.fyt.sleeping` 1 and
    main update 103 = 1, on the third repeat mutes and switches the amp off, switches Wi-Fi off
    (remembering it in `persist.sys.wifi.states`), and acknowledges after more than four repeats.
    Frame 0x89 0x55: `sys.sleeptimes` + 1, it kills apps, calls goToSleep, update 103 = 0. When
    `sys.sleeptimes` passes 50 it reboots instead of sleeping. The timing is the MCU's; nothing an
    app does delays it. From 0.14.0 Bubbie Truck asks for one check-in at ignition off (job, no
    wake lock; off: global `trucktools_checkin_at_off` 0); if Wi-Fi is already gone it simply
    runs at the next ignition on.
  - Back key: the on-screen Back is injected by `com.fyt.screenbutton` (its `SendKey` thread,
    keycode 4, `InputManager.injectInputEvent`); `com.syu.ms` injects wheel and panel keys itself
    (`j1/q0.A`). Props `persist.syu.back.mirror` and `persist.syu.backui3rd` exist, effect unknown.
    Car Link's black picture: `CarplayView` posts Start Projection 200 ms after its surface
    appears and cancels it on losing window focus, with no retry.
  - Lip sync: `persist.fyt.ASPEnable` is not read in `com.syu.ms` or `com.syu.settings` (it lives
    in the eq app or the audio layer); no middle setting between on and off was found.
  - Radio on this unit (`sys.fyt.radio_type` 4) has two paths: `NativeRadio` inside ms (only with
    `persist.lsec.radio.ms_handler`), or a relay that forwards each command to `com.syu.radio`'s
    service as radio update 28 `[cmd, arg]`. The truck's log shows ms binding that service, so the
    relay is likely: there area is ignored, band (cmd 11) accepts -3 FM, -2 AM, -1 toggle, tune
    must be cmd 13 `[1, freq]`, and the frequency update stays 0 until the seller service reports.
- Seen on the truck 18 Dec 2026 (0.14.0, live session, late morning):
  - Play Protect blocked the first install ("scan" chosen, Google sign-in failed):
    `INSTALL_FAILED_VERIFICATION_FAILURE`. "Don't send" let it through. `package_verifier_enable`
    is 1 on the unit; switching it off needs Woody's yes.
  - Back guard method 1 (activity controller veto of finish) keeps the link but leaves Car Link's
    picture black until Car Link is closed from recents and the iPhone replugged: its own
    onBackPressed has already run. Method 2 (focus window after 6 s) passed twice; picture back
    about 0.9 s after the tile tap. Default is 2 from 0.15.0; a unit on 1 is moved once.
  - Car Link starts its own screen (START from uid 10002) on Siri or talk to text. From 0.15.0 the
    controller answers no to a start of `com.syu.carlink` while CarPlay has been connected for
    10 s and Car Link is not in front, unless one of our screens launched it in the last 5 s
    (`BackVeto.allow()`). Off: global `trucktools_carplay_stay` 0. Not yet tried on the truck.
  - Steering wheel, solved for lights off: all four buttons give clean, distinct levels on inputs
    0/2/4 (rest 195/234/253; vol up 14/33/127; vol down 31/73/190; next 5/7/13; previous 7/15/66),
    same with the lights on. The seller's learning screen files Next/Previous in entries 11/12
    (fast forward/rewind), which CarPlay ignores. Learned remotely into 6 and 5 (cmd 2 [1], hold,
    cmd 1 [entry], cmd 4, cmd 2 [0]); table is 3, 4, 5, 6 = 0. A learn with the lights ON broke
    all four (values 1/3/1/1) and was redone lights off. With the lights on the chip matches
    nothing (inputs 1/3/5 fill with noise). The chip sends inputs only in detect mode.
    Mode, Answer, Hang up and Voice do not reach the unit. The unit's ILL flag never changes.
  - Main cmd 133 takes Android key codes and works from the toolkit: 24 volume up, 25 volume
    down, 87 next, 88 previous (log tags `main`, `Mcu`, `AA`). The core service drops a repeat of
    the same volume key inside 150 ms and any other key inside 500 ms.
  - `WheelKeys` (0.15.0, on by default, off: global `trucktools_wheel_reader` 0) keeps detect mode
    on, classifies inputs 0/2/4 and sends cmd 133. Not yet tried on the truck. Emulator: fakems
    hook `am broadcast -a com.syu.ms.FAKE_WHEEL --ei button 0..3 --ei ms 1500`.
  - The top swipe still brings the seller's gray panel although `mDisabled1=0x10000` is set: it is
    not Android's shade. Window not identified yet (needs a `dumpsys window` while it is open).
  - Equalizer: no scratch any more, but about 2 s without music on a change (mute now 300 ms; the
    rest is the effect itself). A Remote session ended before its hour was up (cause unknown).
- Read from the seller's `com.syu.settings` on 18 Dec 2026 (not yet tried on the truck): three
  microphone settings. Main update 172 = external ("back") microphone switch, set with main
  cmd 172 `[0 or 1]`; main update 107 = microphone type (0 front, 1 rear; setter not found);
  Bluetooth (module 2) update 32 = microphone sensitivity, set with Bluetooth cmd 23 and the
  string "0" or "1". 0.16.0 shows them under Settings, Microphone. From 0.16.0 the first three
  top swipes queue `topswipe-*.txt` (window list one second later) and every Remote session
  queues `session-end-*.txt` with the reason. `WheelKeys` decides on a 100 ms timer from the
  latest values and lets go when no input arrived for 2.5 s.
- Seen on the truck 21 Dec 2026 (0.16.0, after a day's drive and a live session):
  - `WheelKeys` works: all four wheel buttons with the lights on and off (Woody; "a little laggy").
  - Right after an update the core service answers main update 182 with `[0, 0]` although CarPlay
    is up; the watchdog read that as down and reconnected (13 s without CarPlay). From 0.16.1 state
    0 is read through `sys.carlink.type` (1 = connected, seen on the truck), else as unknown.
  - Touch button lights (left edge) stay dark at night. Not the cause: `/sys/class/leds/{red,green,
    blue}/brightness` (system-writable, no visible effect; `on_off`, `wled`, `*_bl` are root only),
    `button_light_off_timeout`, main cmd 64, and the seller's own color call
    (`libsyu_jni.so` command 16 `[color, save]`, 17 reads it; colors 0 off, 1 blue, 2 green, 4 red,
    7 white; runs from a shell with `CLASSPATH=<dex> app_process /system/bin com.syu.jni.SyuJniNative`,
    test dex left at `/sdcard/bubbie-led.dex`; color is now 7, was 2). Seller (WhatsApp): the lights
    come on by themselves with the headlights. Main update 4 (headlights) read 0 and main update
    29 read 1 (probably "Backlight control" = time, not small light). Likely the ILL wire.
  - Main update 64 is a 34-entry table on this unit; do not send main cmd 64.
  - The gate's "crash" check can trip on an Android start race during an install (stack only in
    `ActivityThread.handleBindApplication`); rerun from a clean emulator (uninstall plan B first).
  - `package_verifier_enable` is 0 since 21 Dec 8:34 AM (Woody's choice of 18 Dec).
- Seen on the truck 22 Dec 2026 (0.16.1, live session 8:10 to 8:21 AM, engine off, no iPhone):
  - Woody: the screen flashed about twice a second from 8:06 to 8:09 AM while driving, then once
    every 2 s (very regular, with a light thud in the speakers) from 8:13 on, on our home screen
    and on the seller's. UNSOLVED. Ruled out: activity fights (events log), any window or layer
    coming and going (`dumpsys SurfaceFlinger --list` 40 times, identical), Car Link (restarted,
    no change), stay-put (switched off, no change). So it is backlight or power, not the picture.
  - Suspects in order: (1) my LED changes of 21 Dec 5:24 to 5:35 PM (`/sys/class/leds/{red,green,
    blue}/brightness` 255 and seller LED color 7 saved), the only hardware-near change before it;
    the undo (red 0, blue 0, green 255, color 2) is queued as `cm2-ledback`. (2) supply: main
    update 114 read 114 and 118 with the engine off (132 on 21 Dec, probably volts x 10), so a
    weak battery or poor power or ground. (3) the unit runs hot and busy: `cpu-thmzone` 65.6 C,
    main update 146 (temperature) 64 to 70, load 4 to 5 for days. The seller's fan loop runs every
    2 s (`j0/a4`: thresholds main update 145 = [85, 90], auto = update 144; it re-sends fan off
    every pass), but it always did, so it alone explains nothing.
  - Car Link (pid alive 5.5 days) sat at 113 of 128 MB Java heap with a blocking GC every 2.9 s
    and 134 threads, with no phone connected: it leaks. `am force-stop com.syu.carlink` plus a
    start brought it back to 98 MB RSS and 29 threads. Worth doing by ourselves at ignition on
    when no session is up.
  - `trucktools_carplay_stay` is 0 on the truck since 8:15 AM (my switch; default is still 1).
    Car Link asks to come to the front on every CarPlay notify 108, also with us in front.
  - After the phone is unplugged with the app freshly started, link state can stay "read as 5"
    (no update 182 arrives): the 0.16.1 reading is only taken when an update comes. To fix.
  - At 8:11:19 our app was force-stopped three times within 2 s (events log `am_kill ... stop
    com.woody.trucktools`): most likely Woody's recents Clear all (three tasks of ours).
  - The unit's `top -b` prints nothing for the system user; use `ps -A -o %CPU,TIME,NAME`. The
    events buffer (`logcat -b events`) keeps about 30 minutes and survives when main has rolled.
  - 8:22:45 AM: the LED undo ran (red 0, green 255, blue 0, seller color 2). Woody at 8:45 AM: not
    flashing. Not proof (the unit was also switched off and on at 8:21), but the LED change is
    the leading suspect. RULE: no write to `/sys/class/leds` and no seller LED color call
    (`libsyu_jni` command 16) in any build or command without Woody's yes.
  - 9:20 AM (0.17.0, driving, CarPlay up): flashing again, every 3 s, with the LEDs on their old
    values, so the LED change was NOT the cause by itself (the LED rule stays). Measured during
    it: `/sys/class/backlight` value steady at 255, main update 114 = 135 to 136 (13.5 V), no
    sound or MCU event on that beat, Car Link healthy. The only pattern is heat: main update 146
    read 64 to 70 in every flashing spell and 59 to 63 when clean (but 65 to 67 on 16 Dec with
    CarPlay music on 0.2.0 and no flashing, so heat alone is not new);
    `thermal_zone0` trips passive at 70 C (cooling state stayed 0). Guess: a warm backlight or
    supply part. Load average 3 to 6 is NOT work: three seller kernel threads sit in D state
    (`check_sys_rever`, `FYT-TICK-THREAD`, `mbox-send-threa`); the CPU is nearly idle. The fan
    loop only acts from 85 C. The kernel hotplugs cores 2 and 3 about twice a second (normal or
    not: unknown). Open: what changed since the clean drive of 21 Dec; try `trucktools_wheel_reader`
    0 while parked and watch update 146.
- 0.18.0 (code 35, 22 Dec 2026, for the flashing hunt): `FlashLog` (read only; off: global
  `trucktools_flash_log` 0) notes every 5 s (1 s while marked) supply volts (main update 114),
  unit temperature (146), processor temperature, GPS speed, seconds since ignition on, backlight
  value and link state; the home screen's "It's flashing" button marks start and stop and queues
  `flash-<stamp>.txt` 30 s later; every report carries the last 10 minutes. Global
  `trucktools_like_0160` 1 makes the wheel reader and the CarPlay link reading behave exactly
  like 0.16.0 (comparison drive; the false reconnect after an app restart comes back with it).
  `UnitState.recheck` drops a "connected" that was read from `sys.carlink.type` once the flag
  falls. Not built on purpose: the Car Link restart at ignition on (would muddy the comparison).
