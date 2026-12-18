#!/usr/bin/env bash
# The publish gate, unattended, on the Android 8.1 emulator (AVD tt27).
#
#   app/test/run-update-tests.sh <old.apk> [options]
#
# <old.apk> is what the truck runs now. The script then proves, with PASS or FAIL per step:
#   1. old  -> new   through the ask-first Install button (Rescue held back while it waits)
#   2. the Rescue hold is back to 180 afterwards
#   3. new  -> next  through the Install button (the new build can itself update)
#   4. stick-style: old, then "install -r new" straight over it, and the app starts
#   5. plan B: "install -r" of the plan B build and a launch
#   6. no crash of Bubbie Truck anywhere in the run
# Exit code 0 only when every step passed.
#
# Options:
#   --new <apk> --new-b <apk>   test these exact files (the ones about to be published) instead
#                               of building "new" from this tree. Their version code is read.
#   --code <n> --name <x.y.z>   version for a "new" built from this tree (default: old code + 2)
#   --sdk <dir>                 default ~/sdk (android-8.1.0, bt36/android-16, emulator, platform-tools)
#   --keys <dir>                default app/keys
#   --keep                      leave the work folder (channels, APKs, logs) in place
#
# "next" is always built from this tree as new code + 1. Channels are written with
# tools/publish.py into a temp folder and served by python3 -m http.server on port 8000.
set -uo pipefail

HERE="$(cd "$(dirname "$0")" && pwd)"; APP="$(cd "$HERE/.." && pwd)"; REPO="$(cd "$APP/.." && pwd)"
SDK="$HOME/sdk"; KEYS="$APP/keys"; NEW=""; NEWB=""; CODE=""; NAME=""; KEEP=0; OLD=""
while [ $# -gt 0 ]; do
  case "$1" in
    --new) NEW="$2"; shift 2 ;;
    --new-b) NEWB="$2"; shift 2 ;;
    --code) CODE="$2"; shift 2 ;;
    --name) NAME="$2"; shift 2 ;;
    --sdk) SDK="$2"; shift 2 ;;
    --keys) KEYS="$2"; shift 2 ;;
    --keep) KEEP=1; shift ;;
    -h|--help) sed -n 2,26p "$0"; exit 0 ;;
    *) OLD="$1"; shift ;;
  esac
done
[ -f "$OLD" ] || { echo "usage: $0 <old.apk> [--new apk --new-b apk] [--code n --name x.y.z]" >&2; exit 2; }
[ -f "$KEYS/update-key.pem" ] || { echo "no keys in $KEYS (copy truck-tools-keys there)" >&2; exit 2; }

BT="$SDK/bt36/android-16"; JAR="$SDK/android-8.1.0/android.jar"
ADB="$SDK/platform-tools/adb"; PKG=com.woody.trucktools
W="$(mktemp -d)"; HTTP_PID=""; FAILS=0; STEPS=0
export JAVA_TOOL_OPTIONS="${JAVA_TOOL_OPTIONS:-}"

cleanup() {
  [ -n "$HTTP_PID" ] && kill "$HTTP_PID" 2>/dev/null
  if [ "$KEEP" = 1 ] || [ "$FAILS" -gt 0 ]; then echo "work folder kept: $W"; else rm -rf "$W"; fi
}
trap cleanup EXIT

say()  { printf '%s\n' "$*"; }
pass() { STEPS=$((STEPS+1)); say "PASS  $*"; }
fail() { STEPS=$((STEPS+1)); FAILS=$((FAILS+1)); say "FAIL  $*"; }
adb()  { timeout "${ADB_T:-60}" "$ADB" "$@"; }
sh_()  { adb shell "$@" 2>/dev/null | tr -d '\r'; }

apk_code() { "$BT/aapt2" dump badging "$1" 2>/dev/null | sed -n "s/^package:.*versionCode='\([0-9]*\)'.*/\1/p" | head -1; }
apk_name() { "$BT/aapt2" dump badging "$1" 2>/dev/null | sed -n "s/^package:.*versionName='\([^']*\)'.*/\1/p" | head -1; }
installed_code() { sh_ dumpsys package $PKG | sed -n 's/.*versionCode=\([0-9]*\).*/\1/p' | head -1; }
installed_name() { sh_ dumpsys package $PKG | sed -n 's/.*versionName=\(.*\)/\1/p' | head -1; }
hold() { sh_ settings get global trucktools_rescue_stuck_min; }
crashes() { ADB_T=30 adb logcat -d -s AndroidRuntime:E 2>/dev/null | grep -c "Process: $PKG"; }

# True when one of our screens is in front. (No "grep -q" on a pipe here: it trips pipefail.)
front() { local a; a="$(sh_ dumpsys activity activities | grep mResumedActivity)"; case "$a" in *"$PKG/"*) return 0 ;; esac; return 1; }
system_user() { local a; a="$(sh_ dumpsys package $PKG | grep sharedUser)"; case "$a" in *android.uid.system*) return 0 ;; esac; return 1; }

# ---- screen helpers ---------------------------------------------------------------------------

ui() {  # dumps the screen to $W/ui.xml; quiet when the screen is busy
  sh_ uiautomator dump /sdcard/tt-ui.xml >/dev/null
  sh_ cat /sdcard/tt-ui.xml > "$W/ui.xml"
}

# find <mode> <text> [buttons-only]: prints "x y" of the first match. mode: exact | starts | has
find_node() {
  python3 -I - "$W/ui.xml" "$1" "$2" "${3:-}" <<'PY'
import re, sys
x = open(sys.argv[1], encoding="utf-8", errors="replace").read()
mode, want, only = sys.argv[2], sys.argv[3].lower(), sys.argv[4]
for n in re.finditer(r'<node [^>]*>', x):
    s = n.group(0)
    t = re.search(r' text="([^"]*)"', s); b = re.search(r' bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', s)
    c = re.search(r' class="([^"]*)"', s)
    if not t or not b: continue
    if only and not (c and c.group(1).endswith("Button")): continue
    txt = t.group(1).lower()
    ok = txt == want if mode == "exact" else txt.startswith(want) if mode == "starts" else want in txt
    if ok and txt:
        print((int(b.group(1)) + int(b.group(3))) // 2, (int(b.group(2)) + int(b.group(4))) // 2)
        break
PY
}
tap() { local xy; xy="$(find_node "$@")"; [ -n "$xy" ] && sh_ input tap $xy >/dev/null && return 0; return 1; }

# Dismisses what a slow emulator and a first run put in the way.
settle() {
  local i
  for i in 1 2 3; do
    ui
    if grep -q "isn&apos;t responding\|isn't responding\|keeps stopping" "$W/ui.xml"; then
      tap exact "Wait" || tap exact "Close app" || tap exact "OK"; sleep 2; continue
    fi
    if grep -q 'permission_allow_button\|text="ALLOW"\|text="Allow"' "$W/ui.xml"; then
      tap exact "ALLOW" || tap exact "Allow"; sleep 2; continue
    fi
    return 0
  done
}

open_updates() {  # the Updates screen, with a check started
  local out
  out="$(sh_ am start -n $PKG/.UpdatesActivity --ez checkNow true 2>&1)"
  if printf '%s' "$out" | grep "does not exist\|Error" >/dev/null; then
    # Builds before the Updates screen: the card on the main screen.
    sh_ am start -n $PKG/.MainActivity >/dev/null; sleep 6; settle
    local i
    for i in 1 2 3 4 5 6 7 8; do
      ui; tap has "Updates and remote" && break
      sh_ input swipe 640 560 640 200 300; sleep 2
    done
    sleep 3; ui; tap starts "Check" button
  fi
}

# update_step <label> <from code> <to code>: taps Install when it shows, waits for the new version.
update_step() {
  local label="$1" from="$2" to="$3" t=0 held="" tapped=0 have
  have="$(installed_code)"
  [ "$have" = "$from" ] || { fail "$label: expected code $from installed before the step, found ${have:-nothing}"; return 1; }
  open_updates
  while [ $t -lt 420 ]; do
    sleep 8; t=$((t+8))
    have="$(installed_code)"
    [ "$have" = "$to" ] && break
    settle
    if [ -n "$(find_node starts "Install" button)" ]; then
      [ -z "$held" ] && held="$(hold)"      # read before the tap: the old build lets go as it installs
      tap starts "Install" button
      tapped=$((tapped+1))
      sleep 12; t=$((t+12))
    elif [ $((t % 96)) -lt 8 ]; then
      open_updates          # nothing offered yet: ask again
    fi
  done
  have="$(installed_code)"
  if [ "$have" = "$to" ]; then pass "$label: code $from -> $to through the Install button (after ${t}s)"
  else fail "$label: still on code ${have:-?} after ${t}s (wanted $to); see $W/ui.xml and $W/http.log"; return 1; fi
  if [ "$tapped" -gt 0 ] && [ -n "$held" ] && [ "$held" != "null" ] && [ "$held" -gt 180 ] 2>/dev/null; then
    pass "$label: Rescue was held back while the update waited (hold $held min)"
  else
    fail "$label: Rescue hold while waiting was '${held:-not seen}' (wanted more than 180; did it install without asking?)"
  fi
  # The new version starts by itself; give it a moment, then look at the hold and at it running.
  local h="" i
  for i in 1 2 3 4 5 6 7 8 9 10; do sleep 6; h="$(hold)"; [ "$h" = "180" ] && break; done
  [ "$h" = "180" ] && pass "$label: Rescue hold is back to 180" || fail "$label: Rescue hold is '$h' after the install (wanted 180)"
  sh_ am start -n $PKG/.MainActivity >/dev/null; sleep 8; settle
  if front; then pass "$label: version $(installed_name) opens"
  else fail "$label: the app did not come to the front after the update"; fi
}

serve() {  # serve <channel dir>
  [ -n "$HTTP_PID" ] && kill "$HTTP_PID" 2>/dev/null && sleep 1
  ( cd "$1" && exec python3 -I -m http.server 8000 >> "$W/http.log" 2>&1 ) &
  HTTP_PID=$!
  sleep 2
  kill -0 "$HTTP_PID" 2>/dev/null || { say "port 8000 is in use: stop the other server first"; exit 2; }
}

publish() {  # publish <channel dir> <apk> <apk-b> <code> <name>
  rm -rf "$1"; cp -r "$REPO/channel" "$1"
  python3 -I "$APP/tools/publish.py" --channel "$1" --key "$KEYS/update-key.pem" --apk "$2" --apk-alt "$3" \
      --code "$4" --name "$5" --notes "update test" --token-sealed "$(cat "$KEYS/report-token.sealed")" \
      > "$W/publish-$4.log" 2>&1 || { cat "$W/publish-$4.log"; return 1; }
}

build() {  # build <code> <name> <out> [b]
  ( cd "$APP" && FLAVOR="${4:-}" VERSION_CODE="$1" VERSION_NAME="$2" ./build.sh "$SDK" channel "$3" ) > "$W/build-$1${4:-}.log" 2>&1 \
      || { tail -20 "$W/build-$1${4:-}.log"; return 1; }
}

standin() {  # standin <source dir> <out.apk>: builds a test stand-in, signed with the platform key
  local src="$1" out="$2" w; w="$(mktemp -d)"
  ( set -e
    RES=(); if [ -d "$src/res" ]; then "$BT/aapt2" compile --dir "$src/res" -o "$w/res.zip"; RES=("$w/res.zip"); fi
    "$BT/aapt2" link -I "$JAR" --manifest "$src/AndroidManifest.xml" --java "$w/gen" -o "$w/base.apk" "${RES[@]}" \
        --min-sdk-version 26 --target-sdk-version 27
    mkdir -p "$w/classes" "$w/gen"
    javac -nowarn -encoding UTF-8 -source 8 -target 8 -Xlint:-options -bootclasspath "$JAR:$BT/core-lambda-stubs.jar" \
        -classpath "$JAR" -d "$w/classes" $(find "$src/src" "$w/gen" -name '*.java') 2>/dev/null
    "$BT/d8" --release --min-api 26 --lib "$JAR" --output "$w" $(find "$w/classes" -name '*.class') 2>/dev/null
    cp "$w/base.apk" "$w/u.apk"; (cd "$w" && zip -q -j u.apk classes.dex)
    "$BT/zipalign" -f -p 4 "$w/u.apk" "$w/a.apk"
    "$BT/apksigner" sign --key "$KEYS/platform.pk8" --cert "$KEYS/platform.x509.pem" --out "$out" "$w/a.apk" 2>/dev/null
  ) > "$W/standin-$(basename "$src").log" 2>&1
  local rc=$?; rm -rf "$w"; return $rc
}

fresh_install() {  # fresh_install <apk>: removes Bubbie Truck and its settings, installs one build
  sh_ am force-stop $PKG >/dev/null
  ADB_T=120 adb uninstall $PKG >/dev/null 2>&1
  local k
  for k in trucktools_rescue_stuck_min trucktools_back_guard trucktools_connect_screen; do sh_ settings delete global $k >/dev/null; done
  sh_ settings put global trucktools_channel http://10.0.2.2:8000/ >/dev/null
  ADB_T=240 adb install -r "$1" 2>&1 | tail -1
}

# ---- 0. what is being tested ------------------------------------------------------------------

OLD_CODE="$(apk_code "$OLD")"; [ -n "$OLD_CODE" ] || { say "cannot read $OLD"; exit 2; }
say "Old build:  $(apk_name "$OLD") (code $OLD_CODE)  $OLD"
if [ -n "$NEW" ]; then
  [ -f "$NEW" ] && [ -f "$NEWB" ] || { say "--new and --new-b must both be files"; exit 2; }
  NEW_CODE="$(apk_code "$NEW")"; NEW_NAME="$(apk_name "$NEW")"
  [ "$(apk_code "$NEWB")" = "$NEW_CODE" ] || { say "--new-b has another version code than --new"; exit 2; }
else
  NEW_CODE="${CODE:-$((OLD_CODE+2))}"; NEW_NAME="${NAME:-0.0.$NEW_CODE-test}"
  NEW="$W/new.apk"; NEWB="$W/new-b.apk"
  say "Building new $NEW_NAME (code $NEW_CODE) and its plan B from this tree"
  build "$NEW_CODE" "$NEW_NAME" "$NEW" || { say "build failed"; exit 2; }
  build "$NEW_CODE" "$NEW_NAME" "$NEWB" b || { say "plan B build failed"; exit 2; }
fi
[ "$NEW_CODE" -gt "$OLD_CODE" ] || { say "new code $NEW_CODE is not above old code $OLD_CODE"; exit 2; }
NEXT_CODE=$((NEW_CODE+1)); NEXT_NAME="$NEW_NAME-next"
say "New build:  $NEW_NAME (code $NEW_CODE)  sha256 $(sha256sum "$NEW" | cut -c1-16)"
say "Building next (code $NEXT_CODE) from this tree"
build "$NEXT_CODE" "$NEXT_NAME" "$W/next.apk" || { say "build failed"; exit 2; }
build "$NEXT_CODE" "$NEXT_NAME" "$W/next-b.apk" b || { say "plan B build failed"; exit 2; }
publish "$W/chA" "$NEW" "$NEWB" "$NEW_CODE" "$NEW_NAME" || { say "publish.py refused the new build"; exit 2; }
publish "$W/chB" "$W/next.apk" "$W/next-b.apk" "$NEXT_CODE" "$NEXT_NAME" || { say "publish.py refused the next build"; exit 2; }
pass "publish.py accepted both channels (its own checks: version code, plan B, key)"

# ---- 1. emulator ------------------------------------------------------------------------------

if ! pgrep -f qemu-system >/dev/null 2>&1; then
  say "Starting the emulator (about 3 minutes without acceleration)"
  ( ANDROID_I_WANT_MY_TCG=yes nohup "$SDK/emulator/emulator" -avd tt27 -accel off -no-window -no-audio -no-boot-anim \
      -no-snapshot -wipe-data -gpu swiftshader_indirect -no-metrics > "$W/emulator.log" 2>&1 & )
fi
for i in $(seq 1 60); do
  [ "$(ADB_T=8 sh_ getprop sys.boot_completed)" = "1" ] && break
  sleep 10
done
[ "$(sh_ getprop sys.boot_completed)" = "1" ] || { say "the emulator did not boot"; exit 2; }
adb root >/dev/null 2>&1; sleep 4; sh_ setenforce 0
[ "$(sh_ getprop ro.build.version.sdk)" = "27" ] || { say "this is not an Android 8.1 device"; exit 2; }

for s in fakems fakecarlink; do
  standin "$HERE/$s" "$W/$s.apk" && ADB_T=120 adb install -r "$W/$s.apk" >/dev/null 2>&1 \
      || say "note: stand-in $s was not built or installed (see $W/standin-$s.log)"
done
if ( cd "$APP/rescue" && ./build.sh "$SDK" "$W/rescue.apk" ) > "$W/build-rescue.log" 2>&1; then
  ADB_T=120 adb install -r "$W/rescue.apk" >/dev/null 2>&1
else say "note: Rescue was not built (see $W/build-rescue.log)"; fi
adb logcat -c >/dev/null 2>&1

# ---- 2. old -> new -> next through the Install button -----------------------------------------

serve "$W/chA"
say "Installing the old build fresh"
fresh_install "$OLD" >/dev/null
sh_ am start -n $PKG/.MainActivity >/dev/null; sleep 12; settle
[ "$(installed_code)" = "$OLD_CODE" ] && pass "old build $(installed_name) installed and opened" || fail "old build did not install"
update_step "old to new" "$OLD_CODE" "$NEW_CODE"
serve "$W/chB"
update_step "new to next" "$NEW_CODE" "$NEXT_CODE"
C1="$(crashes)"
[ "$C1" = "0" ] && pass "no crash of Bubbie Truck during the updates" || fail "$C1 crash(es) of Bubbie Truck during the updates (adb logcat -d -s AndroidRuntime:E)"

# ---- 3. stick-style: install -r straight over the old build ------------------------------------

serve "$W/chA"
fresh_install "$OLD" >/dev/null
sh_ am start -n $PKG/.MainActivity >/dev/null; sleep 10; settle
R="$(ADB_T=240 adb install -r "$NEW" 2>&1 | tail -1)"
sleep 6; sh_ am start -n $PKG/.MainActivity >/dev/null; sleep 10; settle
if [ "$(installed_code)" = "$NEW_CODE" ] && front; then
  pass "stick-style install -r of the new build over the old one, and it opens"
else fail "stick-style install -r: $R, installed code $(installed_code)"; fi

# ---- 4. plan B ----------------------------------------------------------------------------------

sh_ am force-stop $PKG >/dev/null; ADB_T=120 adb uninstall $PKG >/dev/null 2>&1
R="$(ADB_T=240 adb install -r "$NEWB" 2>&1 | tail -1)"
sh_ am start -n $PKG/.MainActivity >/dev/null; sleep 10; settle; sleep 3; settle
if [ "$(installed_code)" = "$NEW_CODE" ] && front \
    && ! system_user; then
  pass "plan B build installs with install -r and opens as a normal app"
else fail "plan B: $R, installed code $(installed_code)"; fi
R2="$(ADB_T=240 adb install -r "$W/next-b.apk" 2>&1 | tail -1)"
[ "$(installed_code)" = "$NEXT_CODE" ] && pass "plan B next build installs over plan B new" || fail "plan B next over new: $R2"

C2="$(crashes)"
[ "$C2" = "0" ] && pass "no crash of Bubbie Truck in the whole run" || fail "$C2 crash(es) of Bubbie Truck in the whole run"

# Leave the emulator on the new system build.
sh_ am force-stop $PKG >/dev/null; ADB_T=120 adb uninstall $PKG >/dev/null 2>&1
ADB_T=240 adb install -r "$NEW" >/dev/null 2>&1
ADB_T=30 adb logcat -d -s AndroidRuntime:E > "$W/crashes.log" 2>/dev/null

say ""
if [ "$FAILS" = 0 ]; then say "ALL $STEPS STEPS PASSED for $NEW_NAME (code $NEW_CODE)"; exit 0; fi
say "$FAILS of $STEPS STEPS FAILED for $NEW_NAME (code $NEW_CODE)"
exit 1
