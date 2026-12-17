package com.woody.trucktools;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Point;
import android.graphics.Rect;
import android.util.Log;
import android.view.WindowManager;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.security.MessageDigest;
import java.util.concurrent.TimeUnit;

/**
 * Changes the first still picture the unit shows at power-on to the Bubbie Truck logo, and puts
 * the original back. Only ever run from a button Woody taps.
 *
 * Read from the seller's code (16 Dec 2026), not yet done on the truck: the picture lives alone
 * in a partition named "logo", apart from the bootloader, boot and recovery partitions, so a bad
 * picture can only look wrong; the unit still starts. The seller's own helper (com.syu.us) writes
 * it by running two programs from the system image: "convert" turns a picture into raw pixels and
 * "splash" writes them to the partition. This class runs the same two programs.
 *
 * The rule here: no copy of the original, no change. The whole partition is copied to our files
 * first and the copy is checked against the partition. If the partition cannot be read, or the
 * copy does not match, nothing is written. Restore writes that copy back byte for byte and checks
 * it. Plan B has no rights to the partition and stops at the first step.
 */
final class BootPicture {
    private static final String TAG = "TruckTools.BootPic";
    private static final String NODE_DEFAULT =
            "/dev/block/platform/soc/soc:ap-ahb/20600000.sdio/by-name/logo";
    private static final long MAX_BYTES = 64L * 1024 * 1024;   // a logo partition is a few MB

    private BootPicture() {
    }

    // Test stand-ins: debug.* properties are only ever set by hand over adb on the emulator.
    private static File node() {
        String t = Equalizer.getProp("debug.bubbie.logo.node");
        return new File(t.isEmpty() ? NODE_DEFAULT : t);
    }

    private static String tool(String name) {
        String dir = Equalizer.getProp("debug.bubbie.logo.bin");
        return (dir.isEmpty() ? "/system/bin" : dir) + "/" + name;
    }

    static File backup(Context c) {
        return new File(c.getFilesDir(), "logo-original.img");
    }

    /** True once a checked copy of the original picture is saved. */
    static boolean hasBackup(Context c) {
        File b = backup(c);
        return b.isFile() && b.length() > 0;
    }

    static boolean changed(Context c) {
        return c.getSharedPreferences("bootpic", Context.MODE_PRIVATE).getBoolean("changed", false);
    }

    /** Why this cannot work here, or null when everything needed is present. Reads only. */
    static String check(Context c) {
        File n = node();
        if (!n.exists()) return "This unit has no boot picture partition where the seller's code expects it.";
        if (!n.canRead()) return "This build may not read the boot picture, so the original cannot be saved. Nothing was changed.";
        if (!new File(tool("convert")).exists() || !new File(tool("splash")).exists()) {
            return "The seller's picture tools are missing on this unit. Nothing was changed.";
        }
        return null;
    }

    /**
     * Saves the original (once), then writes the Bubbie Truck picture. Returns a line for the
     * screen; starts with "Done" on success. Takes a few seconds; never call on the UI thread.
     */
    static synchronized String apply(Context c) {
        StringBuilder log = new StringBuilder();
        try {
            String no = check(c);
            if (no != null) return no;
            File n = node();
            // 1. Copy of the original, checked.
            if (!hasBackup(c)) {
                File tmp = new File(c.getFilesDir(), "logo-original.tmp");
                long len = copy(n, tmp, MAX_BYTES);
                if (len <= 0 || !sha(tmp).equals(sha(n))) {
                    tmp.delete();
                    return "The copy of the original picture did not check out. Nothing was changed.";
                }
                if (!tmp.renameTo(backup(c))) {
                    tmp.delete();
                    return "The original picture could not be saved. Nothing was changed.";
                }
                Log.i(TAG, "original saved: " + len + " bytes, sha " + sha(backup(c)));
                // A second copy where a person can reach it, best effort.
                try {
                    File pub = new File("/sdcard/BubbieTruck");
                    pub.mkdirs();
                    copy(backup(c), new File(pub, "boot-picture-original.img"), MAX_BYTES);
                } catch (Throwable ignored) {
                }
            }
            String before = sha(n);
            // 2. Our picture at the panel's real size.
            Point size = new Point();
            ((WindowManager) c.getSystemService(Context.WINDOW_SERVICE)).getDefaultDisplay().getRealSize(size);
            int w = Math.max(size.x, size.y), h = Math.min(size.x, size.y);
            File png = new File(c.getFilesDir(), "bootpic.png");
            render(c, w, h, png);
            // 3. The seller's two programs, run in our own folder.
            File raw = new File(c.getFilesDir(), "splash_screen.bin");
            raw.delete();
            log.append(run(c, 60, tool("convert"), png.getAbsolutePath(), "-depth", "8",
                    "rgba:" + raw.getName()));
            if (!raw.isFile() || raw.length() == 0) {
                Log.w(TAG, "convert made nothing: " + log);
                return "The picture could not be prepared. Nothing was changed.";
            }
            log.append(run(c, 60, tool("splash"), raw.getName(), String.valueOf(w), String.valueOf(h)));
            raw.delete();
            String after = sha(n);
            if (after.equals(before)) {
                Log.w(TAG, "splash changed nothing: " + log);
                return "The unit did not accept the new picture. The original is still there.";
            }
            c.getSharedPreferences("bootpic", Context.MODE_PRIVATE).edit().putBoolean("changed", true).commit();
            Log.i(TAG, "boot picture written " + w + "x" + h + ", sha " + before + " -> " + after);
            return "Done. You will see it the next time the unit starts. The original is saved.";
        } catch (Throwable t) {
            Log.w(TAG, "boot picture failed: " + log, t);
            return "Something went wrong (" + t.getClass().getSimpleName() + "). Use Put the original back if the picture looks wrong.";
        }
    }

    /** Writes the saved original back, byte for byte, and checks it. */
    static synchronized String restore(Context c) {
        try {
            if (!hasBackup(c)) return "No saved original: the boot picture was never changed from here.";
            File n = node();
            if (!n.canWrite()) return "This build may not write the boot picture.";
            File b = backup(c);
            byte[] buf = new byte[1 << 16];
            try (InputStream in = new FileInputStream(b);
                 java.io.RandomAccessFile out = new java.io.RandomAccessFile(n, "rw")) {
                int r;
                while ((r = in.read(buf)) > 0) out.write(buf, 0, r);
                out.getFD().sync();
            }
            boolean same = sha(b).equals(sha(n, b.length()));
            if (same) {
                c.getSharedPreferences("bootpic", Context.MODE_PRIVATE).edit().putBoolean("changed", false).commit();
            }
            Log.i(TAG, "original written back, matches=" + same);
            return same ? "Done. The original picture is back."
                    : "The original was written but does not read back the same. Tap again, or tell Claude.";
        } catch (Throwable t) {
            Log.w(TAG, "restore failed", t);
            return "The original could not be written back (" + t.getClass().getSimpleName() + "). The saved copy is still safe.";
        }
    }

    /** Black screen with the logo in the middle, a little under half the height. */
    static void render(Context c, int w, int h, File out) throws Exception {
        Bitmap bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        Canvas cv = new Canvas(bmp);
        cv.drawColor(0xFF000000);
        Bitmap logo = BitmapFactory.decodeResource(c.getResources(), R.drawable.bubbie_logo);
        if (logo != null) {
            float scale = (h * 0.45f) / logo.getHeight();
            int lw = Math.round(logo.getWidth() * scale), lh = Math.round(logo.getHeight() * scale);
            int l = (w - lw) / 2, t = (h - lh) / 2 - h / 20;
            cv.drawBitmap(logo, null, new Rect(l, t, l + lw, t + lh), new Paint(Paint.FILTER_BITMAP_FLAG));
        }
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setColor(0xFFE8ECEF);
        p.setTextSize(h / 14f);
        p.setTextAlign(Paint.Align.CENTER);
        p.setFakeBoldText(true);
        cv.drawText("Bubbie Truck", w / 2f, h * 0.88f, p);
        try (OutputStream o = new FileOutputStream(out)) {
            bmp.compress(Bitmap.CompressFormat.PNG, 100, o);
        }
    }

    private static long copy(File from, File to, long max) throws Exception {
        long total = 0;
        byte[] buf = new byte[1 << 16];
        try (InputStream in = new FileInputStream(from); FileOutputStream out = new FileOutputStream(to)) {
            int r;
            while ((r = in.read(buf)) > 0) {
                total += r;
                if (total > max) throw new java.io.IOException("larger than expected");
                out.write(buf, 0, r);
            }
            out.getFD().sync();
        }
        return total;
    }

    private static String sha(File f) throws Exception {
        return sha(f, Long.MAX_VALUE);
    }

    private static String sha(File f, long limit) throws Exception {
        MessageDigest md = MessageDigest.getInstance("SHA-256");
        byte[] buf = new byte[1 << 16];
        long left = limit;
        try (InputStream in = new FileInputStream(f)) {
            int r;
            while (left > 0 && (r = in.read(buf, 0, (int) Math.min(buf.length, left))) > 0) {
                md.update(buf, 0, r);
                left -= r;
            }
        }
        StringBuilder b = new StringBuilder();
        for (byte x : md.digest()) b.append(String.format("%02x", x));
        return b.substring(0, 16);
    }

    private static String run(Context c, int seconds, String... cmd) throws Exception {
        Process p = new ProcessBuilder(cmd).directory(c.getFilesDir()).redirectErrorStream(true).start();
        StringBuilder out = new StringBuilder();
        Thread reader = new Thread(() -> {
            try (InputStream in = p.getInputStream()) {
                byte[] b = new byte[4096];
                int r;
                while ((r = in.read(b)) > 0 && out.length() < 20000) out.append(new String(b, 0, r));
            } catch (Throwable ignored) {
            }
        });
        reader.setDaemon(true);
        reader.start();
        if (!p.waitFor(seconds, TimeUnit.SECONDS)) p.destroy();
        reader.join(1000);
        return cmd[0] + ": " + out + "\n";
    }
}
