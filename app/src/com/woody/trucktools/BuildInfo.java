package com.woody.trucktools;

import android.content.Context;

final class BuildInfo {
    private BuildInfo() {}

    /** The installed versionName, so the screen always matches what Android installed. */
    static String version(Context c) {
        try {
            return c.getPackageManager().getPackageInfo(c.getPackageName(), 0).versionName;
        } catch (Exception e) {
            return "?";
        }
    }
}
