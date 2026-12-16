package com.woody.trucktools.remote;

import android.util.Base64;

import java.security.KeyFactory;
import java.security.MessageDigest;
import java.security.PublicKey;
import java.security.Signature;
import java.security.spec.X509EncodedKeySpec;

import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/** Signature checks, hashes, and decryption of the private part of the channel. */
final class Crypto {
    private Crypto() {}

    /** True when sigB64 is a SHA256withRSA signature of data by the update key. */
    static boolean verified(byte[] data, String sigB64) {
        try {
            byte[] der = Base64.decode(Remote.UPDATE_PUBLIC_KEY, Base64.DEFAULT);
            PublicKey key = KeyFactory.getInstance("RSA").generatePublic(new X509EncodedKeySpec(der));
            Signature s = Signature.getInstance("SHA256withRSA");
            s.initVerify(key);
            s.update(data);
            return s.verify(Base64.decode(sigB64.trim(), Base64.DEFAULT));
        } catch (Exception e) {
            return false;
        }
    }

    static String sha256Hex(byte[] data) {
        try {
            byte[] d = MessageDigest.getInstance("SHA-256").digest(data);
            StringBuilder sb = new StringBuilder();
            for (byte b : d) sb.append(String.format("%02x", b));
            return sb.toString();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    /**
     * AES-256-GCM with the device secret. Blob layout, base64: 12-byte nonce, then ciphertext
     * with its 16-byte tag. Made by tools/seal.py.
     */
    static byte[] open(byte[] secret, String blobB64) throws Exception {
        byte[] blob = Base64.decode(blobB64, Base64.DEFAULT);
        Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
        c.init(Cipher.DECRYPT_MODE, new SecretKeySpec(secret, "AES"), new GCMParameterSpec(128, blob, 0, 12));
        return c.doFinal(blob, 12, blob.length - 12);
    }
}
