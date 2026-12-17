package com.woody.trucktools;

import android.app.Activity;
import android.content.pm.PackageManager;
import android.os.Bundle;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import com.woody.trucktools.remote.ShellAccess;

/**
 * Switches off seller apps the truck does not need, one at a time, each with a way back.
 *
 * Only the fixed list below can ever be touched: the seller's app store (it updates over plain
 * http and reports which apps are opened) and home screen skins that are not in use. The list
 * comes from reading the seller's code (CLAUDE.md, "Seller apps that may be switched off").
 * Everything the unit needs to work (core service, CarPlay, radio, Bluetooth, the stock home
 * screen launcher74 and so on) is not on the list and cannot be reached from here.
 *
 * "Off" is Android's own disable-for-this-user switch: the app stays installed and comes back
 * with one tap. Nothing here runs by itself, and everything starts switched on.
 */
public class SellerExtrasActivity extends Activity {

    /** package, plain name, what it is. */
    static final String[][] LIST = {
            {"com.syu.market", "Seller's app store", "Updates apps over an unprotected connection and reports which apps you open."},
            {"com.android.launcher4", "Unused home screen skin 4", "A home screen style that is not in use."},
            {"com.android.launcher5", "Unused home screen skin 5", "A home screen style that is not in use."},
            {"com.android.launcher8", "Unused home screen skin 8", "A home screen style that is not in use."},
            {"com.android.launcher14", "Unused home screen skin 14", "A home screen style that is not in use."},
            {"com.android.launcher22", "Unused home screen skin 22", "A home screen style that is not in use."},
    };

    private LinearLayout rows;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(Ui.BG);
        LinearLayout root = Ui.column(this);
        int p = Ui.dp(this, 20);
        root.setPadding(p, p, p, p);
        scroll.addView(root);
        root.addView(Ui.text(this, "Seller extras", 26, Ui.TEXT, true));
        TextView intro = Ui.text(this, "Seller apps the truck does not need. Switching one off keeps it installed and "
                + "it comes back with one tap. Switch off one, drive with it for a day, then the next, so a surprise is easy to trace.",
                15, Ui.MUTED, false);
        intro.setPadding(0, Ui.dp(this, 4), 0, Ui.dp(this, 12));
        root.addView(intro);
        rows = Ui.column(this);
        root.addView(rows);
        setContentView(scroll);
        fill();
    }

    /** True when this package may be switched off right now. Reads only. */
    static boolean allowed(PackageManager pm, String pkg) {
        boolean listed = false;
        for (String[] e : LIST) if (e[0].equals(pkg)) listed = true;
        if (!listed) return false;
        if ("com.android.launcher74".equals(pkg)) return false;
        // Never the skin the unit is actually set to use.
        String inUse = Equalizer.getProp("ro.fyt.launcher") + " " + Equalizer.getProp("persist.lsec.launcher");
        for (String s : inUse.split("[ /]")) if (s.equals(pkg)) return false;
        try {
            android.content.pm.ResolveInfo home = pm.resolveActivity(new android.content.Intent(android.content.Intent.ACTION_MAIN)
                    .addCategory(android.content.Intent.CATEGORY_HOME), 0);
            if (home != null && home.activityInfo != null && pkg.equals(home.activityInfo.packageName)) return false;
        } catch (Throwable ignored) {
        }
        return true;
    }

    private static boolean installed(PackageManager pm, String pkg) {
        try { pm.getApplicationInfo(pkg, PackageManager.MATCH_DISABLED_COMPONENTS); return true; } catch (Exception e) { return false; }
    }

    private static boolean isOff(PackageManager pm, String pkg) {
        try {
            int s = pm.getApplicationEnabledSetting(pkg);
            return s == PackageManager.COMPONENT_ENABLED_STATE_DISABLED_USER || s == PackageManager.COMPONENT_ENABLED_STATE_DISABLED;
        } catch (Exception e) {
            return false;
        }
    }

    private void fill() {
        rows.removeAllViews();
        final PackageManager pm = getPackageManager();
        int shown = 0;
        for (final String[] e : LIST) {
            if (!installed(pm, e[0])) continue;
            shown++;
            final boolean off = isOff(pm, e[0]);
            final boolean can = off || allowed(pm, e[0]);
            LinearLayout card = Ui.card(this);
            card.addView(Ui.text(this, e[1] + (off ? "  (switched off)" : ""), 20, off ? Ui.WARN : Ui.TEXT, true));
            card.addView(Ui.text(this, e[2] + (can ? "" : " It is the one in use, so it stays on."), 15, Ui.MUTED, false));
            if (can) {
                LinearLayout r = Ui.row(this);
                r.setPadding(0, Ui.dp(this, 12), 0, 0);
                final Button btn = Ui.button(this, off ? "Turn back on" : "Switch off", null);
                btn.setOnClickListener(v -> {
                    btn.setEnabled(false);
                    btn.setText("Working\u2026");
                    new Thread(() -> {
                        final String out = ShellAccess.run((off ? "pm enable " : "pm disable-user --user 0 ") + e[0], 20_000);
                        runOnUiThread(() -> {
                            boolean nowOff = isOff(pm, e[0]);
                            boolean ok = nowOff != off;
                            Toast.makeText(this, ok ? "Done: " + e[1] + (nowOff ? " is switched off." : " is back on.")
                                    : "Failed: nothing changed. " + String.valueOf(out).trim(), Toast.LENGTH_LONG).show();
                            fill();
                        });
                    }, "seller-extra").start();
                });
                r.addView(btn);
                card.addView(r);
            }
            rows.addView(card);
        }
        if (shown == 0) rows.addView(Ui.text(this, "None of these seller apps are on this unit.", 17, Ui.MUTED, false));
    }
}
