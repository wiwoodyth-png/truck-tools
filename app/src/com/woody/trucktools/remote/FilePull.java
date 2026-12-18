package com.woody.trucktools.remote;

import android.content.Context;

import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.security.MessageDigest;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * The "pull" command: uploads a file or a whole folder from the unit to the private reports
 * repo, so the seller's apps and system folders can be read in the workshop.
 *
 *   args.path    file or folder on the unit (required)
 *   args.maxMb   stop collecting after this many MB of input (default 40, at most 300)
 *   args.match   optional: only files whose path contains this text
 *
 * The file or folder is packed into one zip in our cache, cut into 3 MB parts and each part is
 * uploaded as <command id>-pull.zip.001, .002 ... Join the parts in order to get the zip. The
 * answer (the command's normal text report) lists every file with its size, what could not be
 * read, and the zip's SHA-256. It only reads: nothing on the unit is changed, and the zip is
 * deleted afterwards. What the system user may not read is listed as skipped.
 */
final class FilePull {
    private static final int PART = 3 * 1024 * 1024;
    private final Context ctx;

    FilePull(Context ctx) {
        this.ctx = ctx.getApplicationContext();
    }

    String pull(String id, JSONObject a) throws Exception {
        String path = a.optString("path", "");
        if (path.isEmpty()) return "no path given";
        long max = Math.min(Math.max(a.optLong("maxMb", 40), 1), 300) * 1024L * 1024L;
        String match = a.optString("match", "");
        File src = new File(path);
        if (!src.exists()) return "not found: " + path;
        StringBuilder log = new StringBuilder("pull " + path + (match.isEmpty() ? "" : " (match " + match + ")") + "\n\n");
        File zip = new File(ctx.getCacheDir(), "pull-" + id + ".zip");
        long[] total = new long[2];   // bytes, files
        boolean[] full = new boolean[1];
        try (ZipOutputStream out = new ZipOutputStream(new FileOutputStream(zip))) {
            add(out, src, src.getName(), match, max, total, full, log, 0);
        } catch (java.util.zip.ZipException empty) {
            // Closing a zip with no entries throws: nothing was readable. Reported just below.
        }
        log.append("\n").append(total[1]).append(" file(s), ").append(total[0]).append(" bytes in, zip ")
                .append(zip.length()).append(" bytes, sha256 ").append(sha(zip)).append("\n");
        if (full[0]) log.append("STOPPED at the size limit: ask again with a narrower path or a larger maxMb.\n");
        if (total[1] == 0) {
            zip.delete();
            return log.append("Nothing readable, nothing uploaded.\n").toString();
        }
        Reporter rep = new Reporter(ctx);
        if (!rep.canUpload()) {
            zip.delete();
            return log.append("Reports are off (no token): nothing uploaded.\n").toString();
        }
        int parts = (int) ((zip.length() + PART - 1) / PART), sent = 0;
        byte[] buf = new byte[PART];
        try (InputStream in = new FileInputStream(zip)) {
            for (int i = 1; i <= parts; i++) {
                int n = 0, r;
                while (n < PART && (r = in.read(buf, n, PART - n)) > 0) n += r;
                byte[] chunk = n == PART ? buf : java.util.Arrays.copyOf(buf, n);
                String name = id + "-pull.zip." + String.format(java.util.Locale.US, "%03d", i);
                String err = null;
                for (int attempt = 0; attempt < 3; attempt++) {
                    err = rep.upload(name, chunk);
                    if (err == null || "already there".equals(err)) { err = null; break; }
                }
                if (err != null) {
                    log.append("part ").append(i).append(" of ").append(parts).append(" FAILED: ").append(err).append("\n");
                    break;
                }
                sent++;
            }
        } finally {
            zip.delete();
        }
        log.append(sent == parts ? "Uploaded " + parts + " part(s): " + id + "-pull.zip.001 ...\n"
                : "Only " + sent + " of " + parts + " part(s) uploaded. Send the command again with a new id.\n");
        return log.toString();
    }

    /**
     * The "push" command: writes one file on the unit. args.path (required), and the content
     * either as args.b64 or as args.url (https, or a path under the channel) with args.sha256.
     * A file already there is first copied to <path>.bak-bubbie (once), so it can be put back.
     * It writes as the system user: read-only partitions refuse, and the answer says so.
     */
    static String push(Context ctx, JSONObject a, String channelBase) throws Exception {
        String path = a.optString("path", "");
        if (path.isEmpty()) return "no path given";
        byte[] data;
        if (a.has("b64")) {
            data = android.util.Base64.decode(a.getString("b64"), android.util.Base64.DEFAULT);
        } else {
            String url = a.optString("url", "");
            if (url.isEmpty()) return "no b64 and no url given";
            if (!url.startsWith("https://")) url = channelBase + url;
            Net.Response r = Net.get(url, null, null);
            if (r.code != 200) return "download answered " + r.code;
            data = r.body;
        }
        MessageDigest md = MessageDigest.getInstance("SHA-256");
        StringBuilder s = new StringBuilder();
        for (byte x : md.digest(data)) s.append(String.format("%02x", x));
        String want = a.optString("sha256", "");
        if (!want.isEmpty() && !want.equalsIgnoreCase(s.toString())) return "sha256 mismatch: got " + s + ". Nothing written.";
        File f = new File(path);
        StringBuilder log = new StringBuilder("push " + path + " (" + data.length + " bytes, sha256 " + s + ")\n");
        if (f.isFile()) {
            File bak = new File(path + ".bak-bubbie");
            if (!bak.exists()) {
                try (InputStream in = new FileInputStream(f); FileOutputStream out = new FileOutputStream(bak)) {
                    byte[] b = new byte[1 << 16];
                    int r;
                    while ((r = in.read(b)) > 0) out.write(b, 0, r);
                }
                log.append("old file saved as ").append(bak.getPath()).append("\n");
            }
        } else if (f.getParentFile() != null) {
            f.getParentFile().mkdirs();
        }
        try (FileOutputStream out = new FileOutputStream(f)) {
            out.write(data);
            out.getFD().sync();
        }
        return log.append("written, now ").append(f.length()).append(" bytes\n").toString();
    }

    private void add(ZipOutputStream out, File f, String name, String match, long max, long[] total,
                     boolean[] full, StringBuilder log, int depth) {
        if (full[0] || depth > 12) return;
        try {
            // Do not walk out of the folder through links (/proc, /sys and friends loop for ever).
            if (depth > 0 && !f.getCanonicalPath().startsWith(f.getParentFile().getCanonicalPath())) {
                if (log.length() < 200_000) log.append("link, not followed: ").append(name).append("\n");
                return;
            }
        } catch (Exception ignored) {
        }
        if (f.isDirectory()) {
            File[] kids = f.listFiles();
            if (kids == null) { log.append("skipped (may not list): ").append(name).append("/\n"); return; }
            java.util.Arrays.sort(kids);
            for (File k : kids) add(out, k, name + "/" + k.getName(), match, max, total, full, log, depth + 1);
            return;
        }
        if (!f.isFile()) return;
        if (!match.isEmpty() && !f.getPath().contains(match)) return;
        if (total[0] + f.length() > max) { full[0] = true; return; }
        try (InputStream in = new FileInputStream(f)) {
            out.putNextEntry(new ZipEntry(name));
            byte[] b = new byte[1 << 16];
            long n = 0;
            int r;
            while ((r = in.read(b)) > 0) {
                out.write(b, 0, r);
                n += r;
                if (total[0] + n > max) { full[0] = true; break; }   // a file that grows while read
            }
            out.closeEntry();
            total[0] += n;
            total[1]++;
            if (log.length() < 200_000) log.append(n).append("  ").append(name).append("\n");
        } catch (Exception e) {
            if (log.length() < 200_000) log.append("skipped (").append(e.getClass().getSimpleName()).append("): ").append(name).append("\n");
        }
    }

    private static String sha(File f) throws Exception {
        MessageDigest md = MessageDigest.getInstance("SHA-256");
        byte[] b = new byte[1 << 16];
        try (InputStream in = new FileInputStream(f)) {
            int r;
            while ((r = in.read(b)) > 0) md.update(b, 0, r);
        }
        StringBuilder s = new StringBuilder();
        for (byte x : md.digest()) s.append(String.format("%02x", x));
        return s.toString();
    }
}
