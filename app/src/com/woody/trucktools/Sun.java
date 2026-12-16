package com.woody.trucktools;

/**
 * Solar elevation from the NOAA solar position equations (good to about 0.1 degree, far more
 * than a screen needs), and the curve that turns elevation into a brightness level.
 * Pure Java so it can be tested off the head unit.
 */
public final class Sun {
    private Sun() {}

    /** Degrees above the horizon; negative after sunset. */
    public static double elevation(long epochMillis, double latDeg, double lonDeg) {
        double jd = epochMillis / 86400000.0 + 2440587.5;
        double t = (jd - 2451545.0) / 36525.0;

        double l0 = norm360(280.46646 + t * (36000.76983 + 0.0003032 * t));
        double m = 357.52911 + t * (35999.05029 - 0.0001537 * t);
        double e = 0.016708634 - t * (0.000042037 + 0.0000001267 * t);
        double mr = Math.toRadians(m);
        double c = Math.sin(mr) * (1.914602 - t * (0.004817 + 0.000014 * t))
                + Math.sin(2 * mr) * (0.019993 - 0.000101 * t)
                + Math.sin(3 * mr) * 0.000289;
        double trueLong = l0 + c;
        double omega = 125.04 - 1934.136 * t;
        double appLong = trueLong - 0.00569 - 0.00478 * Math.sin(Math.toRadians(omega));

        double eps0 = 23 + (26 + (21.448 - t * (46.815 + t * (0.00059 - t * 0.001813))) / 60) / 60;
        double eps = eps0 + 0.00256 * Math.cos(Math.toRadians(omega));
        double decl = Math.asin(Math.sin(Math.toRadians(eps)) * Math.sin(Math.toRadians(appLong)));

        double y = Math.tan(Math.toRadians(eps / 2));
        y *= y;
        double l0r = Math.toRadians(l0);
        double eqTime = 4 * Math.toDegrees(y * Math.sin(2 * l0r)
                - 2 * e * Math.sin(mr)
                + 4 * e * y * Math.sin(mr) * Math.cos(2 * l0r)
                - 0.5 * y * y * Math.sin(4 * l0r)
                - 1.25 * e * e * Math.sin(2 * mr)); // minutes

        double minutesUtc = ((epochMillis % 86400000L) + 86400000L) % 86400000L / 60000.0;
        double trueSolarTime = minutesUtc + eqTime + 4 * lonDeg;
        double hourAngle = trueSolarTime / 4 - 180;

        double lat = Math.toRadians(latDeg);
        double cosZenith = Math.sin(lat) * Math.sin(decl)
                + Math.cos(lat) * Math.cos(decl) * Math.cos(Math.toRadians(hourAngle));
        cosZenith = Math.max(-1, Math.min(1, cosZenith));
        return 90 - Math.toDegrees(Math.acos(cosZenith));
    }

    /**
     * Brightness for a given sun height. Below darkDeg it is nightLevel, above brightDeg it is
     * dayLevel, and in between it eases (smoothstep) so dusk never shows a visible step.
     * Defaults: dark at civil twilight end (-6 deg), full day once the sun is 10 deg up.
     */
    public static int level(double elevationDeg, int nightLevel, int dayLevel,
                            double darkDeg, double brightDeg) {
        double x = (elevationDeg - darkDeg) / (brightDeg - darkDeg);
        x = Math.max(0, Math.min(1, x));
        double s = x * x * (3 - 2 * x);
        return (int) Math.round(nightLevel + (dayLevel - nightLevel) * s);
    }

    private static double norm360(double d) {
        d %= 360;
        return d < 0 ? d + 360 : d;
    }
}
