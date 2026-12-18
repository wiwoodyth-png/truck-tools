package com.woody.trucktools.remote;

import android.content.Context;
import android.content.pm.PackageInfo;

import java.io.File;

/** The door from the Files screen to the app installer. */
public final class LocalInstall {
    private LocalInstall() {}

    /** "Name 1.2 (com.example)" for an APK file, or null when Android cannot read it. */
    public static String describe(Context c, File apk) {
        try {
            @SuppressWarnings("deprecation")
            PackageInfo i = c.getPackageManager().getPackageArchiveInfo(apk.getPath(), 0);
            if (i == null) return null;
            String label = i.packageName;
            if (i.applicationInfo != null) {
                i.applicationInfo.sourceDir = apk.getPath();
                i.applicationInfo.publicSourceDir = apk.getPath();
                CharSequence l = i.applicationInfo.loadLabel(c.getPackageManager());
                if (l != null) label = l.toString();
            }
            return label + " " + i.versionName + " (" + i.packageName + ")";
        } catch (Throwable t) {
            return null;
        }
    }

    /** Why this file may not be installed from here, or null when it may. */
    public static String refusal(Context c, File apk) {
        try {
            @SuppressWarnings("deprecation")
            PackageInfo i = c.getPackageManager().getPackageArchiveInfo(apk.getPath(), 0);
            return i == null ? "not an app Android can read" : AppInstaller.protectedReason(c, i.packageName);
        } catch (Throwable t) {
            return String.valueOf(t.getMessage());
        }
    }

    /** Installs it and returns one line starting with SUCCESS, WAITING, REFUSED or FAILED. Blocks. */
    public static String install(Context c, File apk) {
        try {
            return new AppInstaller(c).installLocal(apk);
        } catch (Throwable t) {
            return "FAILED: " + t.getMessage();
        }
    }
}
