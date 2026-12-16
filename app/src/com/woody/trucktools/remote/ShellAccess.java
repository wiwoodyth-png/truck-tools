package com.woody.trucktools.remote;

/** Lets the rest of the app run a short shell command as the app (system user). */
public final class ShellAccess {
    private ShellAccess() {}

    public static String run(String cmd, long timeoutMs) {
        return Shell.run(new String[]{"sh", "-c", cmd}, timeoutMs);
    }
}
