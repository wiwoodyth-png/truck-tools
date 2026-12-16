package com.woody.trucktools.remote;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;

/** Small HTTPS helpers. Everything here runs off the main thread. */
final class Net {
    private Net() {}

    static final int MAX_BYTES = 64 * 1024 * 1024;

    static final class Response {
        final int code;
        final byte[] body;

        Response(int code, byte[] body) {
            this.code = code;
            this.body = body;
        }

        String text() {
            return new String(body, StandardCharsets.UTF_8);
        }
    }

    static Response get(String url, String token, String accept) throws IOException {
        return send("GET", url, token, accept, null);
    }

    static Response send(String method, String url, String token, String accept, byte[] body)
            throws IOException {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        try {
            c.setRequestMethod(method);
            c.setConnectTimeout(15_000);
            c.setReadTimeout(60_000);
            c.setUseCaches(false);
            c.setRequestProperty("User-Agent", "TruckTools");
            c.setRequestProperty("Cache-Control", "no-cache");
            if (accept != null) c.setRequestProperty("Accept", accept);
            if (token != null) c.setRequestProperty("Authorization", "Bearer " + token);
            if (body != null) {
                c.setDoOutput(true);
                c.setRequestProperty("Content-Type", "application/json");
                c.setFixedLengthStreamingMode(body.length);
                try (OutputStream o = c.getOutputStream()) {
                    o.write(body);
                }
            }
            int code = c.getResponseCode();
            InputStream in = code >= 400 ? c.getErrorStream() : c.getInputStream();
            return new Response(code, in == null ? new byte[0] : readAll(in));
        } finally {
            c.disconnect();
        }
    }

    /**
     * Downloads a large file straight to disk and returns its SHA-256 (hex), or throws. Nothing is
     * held in memory, so the size limit is the free space, not the app's heap.
     */
    static String download(String url, java.io.File to, long maxBytes) throws IOException {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        try {
            c.setConnectTimeout(15_000);
            c.setReadTimeout(60_000);
            c.setUseCaches(false);
            c.setRequestProperty("User-Agent", "TruckTools");
            int code = c.getResponseCode();
            if (code != 200) throw new IOException(url + " answered " + code);
            java.security.MessageDigest md;
            try {
                md = java.security.MessageDigest.getInstance("SHA-256");
            } catch (java.security.NoSuchAlgorithmException e) {
                throw new IOException(e);
            }
            long total = 0;
            try (InputStream in = c.getInputStream();
                 OutputStream out = new java.io.FileOutputStream(to)) {
                byte[] buf = new byte[65536];
                int n;
                while ((n = in.read(buf)) > 0) {
                    total += n;
                    if (total > maxBytes) throw new IOException("file is larger than " + maxBytes / (1024 * 1024) + " MB");
                    md.update(buf, 0, n);
                    out.write(buf, 0, n);
                }
            }
            StringBuilder sb = new StringBuilder();
            for (byte b : md.digest()) sb.append(String.format("%02x", b));
            return sb.toString();
        } finally {
            c.disconnect();
        }
    }

    static byte[] readAll(InputStream in) throws IOException {
        try (InputStream i = in) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[16384];
            int n;
            while ((n = i.read(buf)) > 0) {
                out.write(buf, 0, n);
                if (out.size() > MAX_BYTES) throw new IOException("response too large");
            }
            return out.toByteArray();
        }
    }
}
