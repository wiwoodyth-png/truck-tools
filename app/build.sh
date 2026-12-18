#!/usr/bin/env bash
# Builds Truck Tools without Gradle: aapt2 -> javac -> d8 -> zipalign -> apksigner.
#
#   ./build.sh <sdk dir> <usb|channel> <out.apk>
#
# <sdk dir> holds android-8.1.0/ (platform 27) and bt36/android-16/ (build-tools 36.1, from
# dl.google.com). Build-tools 34's d8 crashes on JDK 21 class files.
#
# usb      includes keys/device-secret.bin as an asset. Only ever goes on a USB stick.
# channel  has no secret. This is what gets published to the public repo.
#
# VERSION_CODE=3 VERSION_NAME=0.2.1 ./build.sh ... overrides the manifest's version.
#
# Both are signed with the AOSP platform key (keys/platform.pk8 + platform.x509.pem), which is
# what lets the app run as the system user and install its own updates silently.
#
# FLAVOR=b builds plan B instead: a normal app (no system user), signed with
# keys/trucktools.keystore, which asks the driver to tap Install for each update. Only for a unit
# that refuses the system build.
set -euo pipefail
SDK="$1"; KIND="$2"; OUT="$3"
HERE="$(cd "$(dirname "$0")" && pwd)"
BT="${BT:-$SDK/bt36/android-16}"
JAR="$SDK/android-8.1.0/android.jar"
W="$(mktemp -d)"
trap 'rm -rf "$W"' EXIT

mkdir -p "$W/assets"
case "$KIND" in
  usb)     cp "$HERE/keys/device-secret.bin" "$W/assets/device-secret.bin" ;;
  channel) : ;;
  *) echo "kind must be usb or channel" >&2; exit 2 ;;
esac

"$BT/aapt2" compile --dir "$HERE/res" -o "$W/res.zip"
MANIFEST="$HERE/AndroidManifest.xml"
if [ "${FLAVOR:-}" = "b" ]; then
  MANIFEST="$W/AndroidManifest.xml"
  sed -e 's/ *android:sharedUserId="android.uid.system"//' \
      -e 's/android.permission.INSTALL_PACKAGES/android.permission.REQUEST_INSTALL_PACKAGES/' \
      "$HERE/AndroidManifest.xml" > "$MANIFEST"
  grep -q sharedUserId "$MANIFEST" && { echo "plan B manifest still has sharedUserId" >&2; exit 3; }
fi
VER_ARGS=()
if [ -n "${VERSION_CODE:-}" ]; then VER_ARGS=(--version-code "$VERSION_CODE" --version-name "$VERSION_NAME" --replace-version); fi
"$BT/aapt2" link -I "$JAR" --manifest "$MANIFEST" -A "$W/assets" "${VER_ARGS[@]}" \
    --java "$W/gen" -o "$W/base.apk" "$W/res.zip" --min-sdk-version 26 --target-sdk-version 27
mkdir -p "$W/classes"
javac -nowarn -encoding UTF-8 -source 8 -target 8 -Xlint:-options \
    -bootclasspath "$JAR:$BT/core-lambda-stubs.jar" -classpath "$JAR" -d "$W/classes" \
    $(find "$HERE/src" "$W/gen" -name '*.java') > "$W/javac.log" 2>&1 || JAVAC_FAILED=1
grep -v '^Picked up' "$W/javac.log" | grep -v '^Note:' || true
# A compile error must stop the build: before 17 Dec 2026 it went on with whatever classes an
# earlier run had left in the work folder and still printed "Built".
if [ -n "${JAVAC_FAILED:-}" ]; then echo "javac failed: nothing built" >&2; exit 4; fi
test -f "$W/classes/com/woody/trucktools/MainActivity.class"
test -f "$W/classes/com/woody/trucktools/remote/RemoteJob.class"
"$BT/d8" --release --min-api 26 --lib "$JAR" --output "$W" $(find "$W/classes" -name '*.class')
cp "$W/base.apk" "$W/unsigned.apk"
(cd "$W" && zip -q -j unsigned.apk classes.dex)
"$BT/zipalign" -f -p 4 "$W/unsigned.apk" "$W/aligned.apk"
if [ "${FLAVOR:-}" = "b" ]; then
  TT_KS_PASS="$(cat "$HERE/keys/keystore-password.txt")" "$BT/apksigner" sign \
      --ks "$HERE/keys/trucktools.keystore" --ks-pass env:TT_KS_PASS --out "$OUT" "$W/aligned.apk"
else
  "$BT/apksigner" sign --key "$HERE/keys/platform.pk8" --cert "$HERE/keys/platform.x509.pem" \
      --out "$OUT" "$W/aligned.apk"
fi
rm -f "$OUT.idsig"
"$BT/apksigner" verify --print-certs "$OUT" | grep 'SHA-256' | head -1
echo "Built $KIND build${FLAVOR:+ (plan $FLAVOR)}: $OUT"
