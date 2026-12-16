package com.woody.trucktools.remote;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.util.concurrent.TimeUnit;

/** Runs a command with a time limit and returns its output (stdout and stderr together). */
final class Shell {
    private Shell() {}

    static final int MAX_OUTPUT = 512 * 1024;

    static String run(String[] cmd, long timeoutMs) {
        try {
            final Process p = new ProcessBuilder(cmd).redirectErrorStream(true).start();
            final ByteArrayOutputStream out = new ByteArrayOutputStream();
            Thread reader = new Thread(new Runnable() {
                @Override
                public void run() {
                    byte[] buf = new byte[8192];
                    try (InputStream in = p.getInputStream()) {
                        int n;
                        while ((n = in.read(buf)) > 0) {
                            if (out.size() < MAX_OUTPUT) out.write(buf, 0, Math.min(n, MAX_OUTPUT - out.size()));
                        }
                    } catch (Exception ignored) {
                    }
                }
            });
            reader.start();
            boolean finished = p.waitFor(timeoutMs, TimeUnit.MILLISECONDS);
            if (!finished) p.destroy();
            reader.join(2000);
            String text = out.toString("UTF-8");
            if (!finished) text += "\n[stopped after " + timeoutMs / 1000 + " s]";
            else text += "\n[exit " + p.exitValue() + "]";
            if (out.size() >= MAX_OUTPUT) text += "\n[output cut at " + MAX_OUTPUT / 1024 + " KB]";
            return text;
        } catch (Exception e) {
            return "could not run " + String.join(" ", cmd) + ": " + e;
        }
    }
}
