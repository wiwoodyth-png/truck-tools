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
import re
import struct
import subprocess
import sys
import zipfile


def sign(data: bytes, key_path: str) -> str:
    sig = subprocess.run(["openssl", "dgst", "-sha256", "-sign", key_path],
                         input=data, capture_output=True, check=True).stdout
    return base64.b64encode(sig).decode()


def apk_version_code(path: str) -> int:
    """The versionCode inside an APK's binary AndroidManifest.xml (no SDK tools needed)."""
    with zipfile.ZipFile(path) as z:
        d = z.read("AndroidManifest.xml")
    VERSION_CODE_ATTR = 0x0101021B
    pos, res_ids = 8, []
    while pos + 8 <= len(d):
        ctype, hsize, size = struct.unpack_from("<HHI", d, pos)
        if size < 8:
            break
        if ctype == 0x0180:  # resource map: attribute name index -> resource id
            res_ids = list(struct.unpack_from("<%dI" % ((size - hsize) // 4), d, pos + hsize))
        elif ctype == 0x0102:  # the first start tag is <manifest>
            attr_start, attr_size, attr_count = struct.unpack_from("<HHH", d, pos + hsize + 8)
            base = pos + hsize + attr_start
            for i in range(attr_count):
                _ns, name, _raw, _sz, _r0, _typ, data = struct.unpack_from("<IIIHBBI", d, base + i * attr_size)
                if name < len(res_ids) and res_ids[name] == VERSION_CODE_ATTR:
                    return data
            break
        pos += size
    raise ValueError(f"no versionCode found in {path}")


def preflight(a) -> str:
    """Returns a reason not to publish, or '' when everything lines up."""
    if not a.apk_alt and not a.no_alt:
        return "no plan B build given (--apk-alt). Every publish carries both; pass --no-alt only on purpose."
    for path in [a.apk] + ([a.apk_alt] if a.apk_alt else []):
        with zipfile.ZipFile(path) as z:
            if "assets/device-secret.bin" in z.namelist():
                return f"{path} contains the device secret. Publish channel builds."
        real = apk_version_code(path)
        if real != a.code:
            return (f"{path} is really version code {real}, not {a.code}. The truck would see a newer "
                    f"version at every check and install it again and again.")
    if a.apk_alt:
        with open(a.apk, "rb") as f1, open(a.apk_alt, "rb") as f2:
            if f1.read() == f2.read():
                return "--apk and --apk-alt are the same file. Plan B must be the FLAVOR=b build."
    old = os.path.join(a.channel, "manifest.json")
    if os.path.exists(old):
        with open(old) as f:
            live = json.load(f).get("app", {}).get("versionCode", 0)
        if a.code < live:
            return f"the channel already offers version code {live}; {a.code} would be a step back."
    # The key must be the one the app trusts, or the truck ignores the whole channel.
    remote = os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "src", "com", "woody",
                          "trucktools", "remote", "Remote.java")
    if os.path.exists(remote):
        with open(remote) as f:
            m = re.search(r"UPDATE_PUBLIC_KEY\s*=((?:\s*\+?\s*\"[A-Za-z0-9+/=]+\")+)", f.read())
        trusted = "".join(re.findall(r'"([^"]+)"', m.group(1))) if m else ""
        pub = subprocess.run(["openssl", "pkey", "-in", a.key, "-pubout", "-outform", "DER"],
                             capture_output=True, check=True).stdout
        if trusted and base64.b64encode(pub).decode() != trusted:
            return "--key is not the update key built into the app (Remote.UPDATE_PUBLIC_KEY)."
    for name in ("commands", "more_commands"):
        p = getattr(a, name)
        if p:
            with open(p) as f:
                cmds = json.load(f)
            ids = [c.get("id") for c in cmds] if isinstance(cmds, list) else None
            if ids is None or not all(isinstance(i, str) and i for i in ids) or not all(c.get("op") for c in cmds):
                return f"{p} must be a JSON list of commands, each with an id and an op."
            if len(set(ids)) != len(ids):
                return f"{p} has the same command id twice."
    return ""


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
    ap.add_argument("--no-alt", action="store_true", help="publish without a plan B build, on purpose")
    ap.add_argument("--check-only", action="store_true", help="run the safety checks and write nothing")
    a = ap.parse_args()

    why = preflight(a)
    if why:
        print(f"REFUSED: {why}", file=sys.stderr)
        return 2
    if a.check_only:
        print("checks passed; nothing written (--check-only)")
        return 0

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
    sig = sign(body, a.key)
    with open(os.path.join(a.channel, "manifest.json.sig"), "w") as f:
        f.write(sig + "\n")
    # Read back what was written and check it the way the truck will.
    with open(os.path.join(a.channel, "manifest.json"), "rb") as f:
        written = f.read()
    with open(os.path.join(a.channel, rel), "rb") as f:
        if written != body or hashlib.sha256(f.read()).hexdigest() != digest:
            print("REFUSED: the channel on disk does not match what was signed. Do not push it.", file=sys.stderr)
            return 3
    print(f"channel written: version {a.name} (code {a.code}), sha256 {digest[:16]}…, "
          f"plan B {'included' if a.apk_alt else 'MISSING'}, {len(manifest['commands'])} command(s), {len(manifest.get('moreCommands', []))} for 0.3.0+")
    return 0


if __name__ == "__main__":
    sys.exit(main())
