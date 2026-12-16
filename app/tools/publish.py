#!/usr/bin/env python3
"""Writes a signed update channel for Truck Tools.

    python3 -I tools/publish.py --channel <dir> --key keys/update-key.pem \
        --apk out-channel.apk --apk-alt out-channel-b.apk --code 3 --name 0.2.1 --notes "what changed" \
        [--commands commands.json] [--token-sealed <blob>]

Produces, inside <dir>:
    apk/trucktools-<code>.apk     the system build (platform key)
    apk/trucktools-<code>-b.apk   the plan B build (own key), for a unit that refused the system build
    manifest.json        what the truck reads
    manifest.json.sig    base64 RSA-SHA256 signature of manifest.json's exact bytes

The truck ignores the manifest unless the signature verifies against the public key built into
the app, and refuses an APK whose SHA-256 differs from the one in the manifest. Only publish
channel builds (no device secret inside); USB builds never go in the channel.
"""
import argparse
import base64
import hashlib
import json
import os
import shutil
import subprocess
import sys
import zipfile


def sign(data: bytes, key_path: str) -> str:
    sig = subprocess.run(["openssl", "dgst", "-sha256", "-sign", key_path],
                         input=data, capture_output=True, check=True).stdout
    return base64.b64encode(sig).decode()


def main() -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument("--channel", required=True)
    ap.add_argument("--key", required=True)
    ap.add_argument("--apk", required=True)
    ap.add_argument("--apk-alt", help="plan B channel build (FLAVOR=b), signed with the own key")
    ap.add_argument("--code", type=int, required=True)
    ap.add_argument("--name", required=True)
    ap.add_argument("--notes", default="")
    ap.add_argument("--commands", help="JSON file holding a list of commands")
    ap.add_argument("--token-sealed", help="report token sealed with tools/seal.py")
    ap.add_argument("--more-commands", help="JSON list of commands only 0.3.0 and later run (0.2.0 ignores them)")
    ap.add_argument("--force", action="store_true",
                    help="emergency only: install without waiting for Woody to tap Install (0.3.0 and later)")
    a = ap.parse_args()

    for path in [a.apk] + ([a.apk_alt] if a.apk_alt else []):
        with zipfile.ZipFile(path) as z:
            if "assets/device-secret.bin" in z.namelist():
                print(f"REFUSED: {path} contains the device secret. Publish channel builds.", file=sys.stderr)
                return 2

    os.makedirs(os.path.join(a.channel, "apk"), exist_ok=True)
    rel = f"apk/trucktools-{a.code}.apk"
    shutil.copyfile(a.apk, os.path.join(a.channel, rel))
    with open(a.apk, "rb") as f:
        digest = hashlib.sha256(f.read()).hexdigest()

    manifest = {
        "app": {"versionCode": a.code, "versionName": a.name, "apk": rel,
                "sha256": digest, "notes": a.notes},
        "commands": [],
    }
    if a.apk_alt:
        rel_b = f"apk/trucktools-{a.code}-b.apk"
        shutil.copyfile(a.apk_alt, os.path.join(a.channel, rel_b))
        with open(a.apk_alt, "rb") as f:
            manifest["app"]["apkAlt"] = rel_b
            manifest["app"]["sha256Alt"] = hashlib.sha256(f.read()).hexdigest()
    if a.force:
        manifest["app"]["force"] = True
    if a.commands:
        with open(a.commands) as f:
            manifest["commands"] = json.load(f)
    if a.more_commands:
        with open(a.more_commands) as f:
            manifest["moreCommands"] = json.load(f)
    if a.token_sealed:
        manifest["token"] = a.token_sealed

    body = (json.dumps(manifest, indent=2) + "\n").encode()
    with open(os.path.join(a.channel, "manifest.json"), "wb") as f:
        f.write(body)
    with open(os.path.join(a.channel, "manifest.json.sig"), "w") as f:
        f.write(sign(body, a.key) + "\n")
    print(f"channel written: version {a.name} (code {a.code}), sha256 {digest[:16]}…, "
          f"plan B {'included' if a.apk_alt else 'MISSING'}, {len(manifest['commands'])} command(s), {len(manifest.get('moreCommands', []))} for 0.3.0+")
    return 0


if __name__ == "__main__":
    sys.exit(main())
