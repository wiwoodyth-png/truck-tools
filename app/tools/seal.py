#!/usr/bin/env python3
"""Seals a secret (the report upload token) so only the truck can open it.

    python3 -I tools/seal.py keys/device-secret.bin < token.txt

Prints base64 of: 12-byte nonce + AES-256-GCM ciphertext + 16-byte tag, the layout
RemoteConfig.adoptSealedToken expects. The device secret is in the USB build only.
"""
import base64
import os
import sys

from cryptography.hazmat.primitives.ciphers.aead import AESGCM


def main() -> int:
    with open(sys.argv[1], "rb") as f:
        key = f.read()
    if len(key) != 32:
        print("device secret must be 32 bytes", file=sys.stderr)
        return 2
    plain = sys.stdin.read().strip().encode()
    nonce = os.urandom(12)
    print(base64.b64encode(nonce + AESGCM(key).encrypt(nonce, plain, None)).decode())
    return 0


if __name__ == "__main__":
    sys.exit(main())
