#!/usr/bin/env bash
# Builds Truck Tools Rescue (never updated after the USB install). Signed with the AOSP
# platform key like the main app.   ./build.sh <sdk dir> <out.apk>
set -euo pipefail
SDK="$1"; OUT="$2"
HERE="$(cd "$(dirname "$0")" && pwd)"; KEYS="$HERE/../keys"
BT="${BT:-$SDK/bt36/android-16}"; JAR="$SDK/android-8.1.0/android.jar"
W="$(mktemp -d)"; trap 'rm -rf "$W"' EXIT
"$BT/aapt2" compile --dir "$HERE/res" -o "$W/res.zip"
"$BT/aapt2" link -I "$JAR" --manifest "$HERE/AndroidManifest.xml" --java "$W/gen" -o "$W/base.apk" "$W/res.zip"
mkdir -p "$W/classes"
javac -nowarn -encoding UTF-8 -source 8 -target 8 -Xlint:-options \
    -bootclasspath "$JAR:$BT/core-lambda-stubs.jar" -classpath "$JAR" -d "$W/classes" \
    $(find "$HERE/src" "$W/gen" -name '*.java') 2>&1 | grep -v '^Picked up' | grep -v '^Note:' || true
test -f "$W/classes/com/woody/trucktools/rescue/Rescue.class"
"$BT/d8" --release --min-api 26 --lib "$JAR" --output "$W" $(find "$W/classes" -name '*.class')
cp "$W/base.apk" "$W/u.apk"; (cd "$W" && zip -q -j u.apk classes.dex)
"$BT/zipalign" -f -p 4 "$W/u.apk" "$W/a.apk"
"$BT/apksigner" sign --key "$KEYS/platform.pk8" --cert "$KEYS/platform.x509.pem" --out "$OUT" "$W/a.apk"
rm -f "$OUT.idsig"; echo "Built rescue: $OUT"
