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
VER_ARGS=()
if [ -n "${VERSION_CODE:-}" ]; then VER_ARGS=(--version-code "$VERSION_CODE" --version-name "$VERSION_NAME" --replace-version); fi
"$BT/aapt2" link -I "$JAR" --manifest "$HERE/AndroidManifest.xml" -A "$W/assets" "${VER_ARGS[@]}" \
    --java "$W/gen" -o "$W/base.apk" "$W/res.zip" --min-sdk-version 26 --target-sdk-version 27
mkdir -p "$W/classes"
javac -nowarn -encoding UTF-8 -source 8 -target 8 -Xlint:-options \
    -bootclasspath "$JAR:$BT/core-lambda-stubs.jar" -classpath "$JAR" -d "$W/classes" \
    $(find "$HERE/src" "$W/gen" -name '*.java') 2>&1 | grep -v '^Picked up' | grep -v '^Note:' || true
test -f "$W/classes/com/woody/trucktools/MainActivity.class"
test -f "$W/classes/com/woody/trucktools/remote/RemoteJob.class"
"$BT/d8" --release --min-api 26 --lib "$JAR" --output "$W" $(find "$W/classes" -name '*.class')
cp "$W/base.apk" "$W/unsigned.apk"
(cd "$W" && zip -q -j unsigned.apk classes.dex)
"$BT/zipalign" -f -p 4 "$W/unsigned.apk" "$W/aligned.apk"
"$BT/apksigner" sign --key "$HERE/keys/platform.pk8" --cert "$HERE/keys/platform.x509.pem" \
    --out "$OUT" "$W/aligned.apk"
rm -f "$OUT.idsig"
"$BT/apksigner" verify --print-certs "$OUT" | grep 'SHA-256' | head -1
echo "Built $KIND build: $OUT"
