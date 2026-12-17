package com.woody.trucktools;

import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.os.Bundle;
import android.view.Gravity;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Every app on the unit, in a plain alphabetical grid. */
public class AppsActivity extends Activity {
    private static final int PER_ROW = 6;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(Ui.BG);
        LinearLayout root = Ui.column(this);
        int p = Ui.dp(this, 20);
        root.setPadding(p, p, p, p);
        scroll.addView(root);
        root.addView(Ui.text(this, "All apps", 26, Ui.TEXT, true));

        final PackageManager pm = getPackageManager();
        List<ResolveInfo> apps = new ArrayList<>(pm.queryIntentActivities(
                new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0));
        Collections.sort(apps, (a, c) -> String.valueOf(a.loadLabel(pm)).compareToIgnoreCase(String.valueOf(c.loadLabel(pm))));
        LinearLayout row = null;
        int n = 0;
        for (final ResolveInfo ri : apps) {
            if (n % PER_ROW == 0) {
                row = Ui.row(this);
                row.setPadding(0, Ui.dp(this, 12), 0, 0);
                root.addView(row);
            }
            LinearLayout cell = Ui.column(this);
            cell.setGravity(Gravity.CENTER_HORIZONTAL);
            cell.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            ImageView icon = new ImageView(this);
            icon.setImageDrawable(ri.loadIcon(pm));
            int s = Ui.dp(this, 64);
            cell.addView(icon, new LinearLayout.LayoutParams(s, s));
            TextView label = Ui.text(this, String.valueOf(ri.loadLabel(pm)), 15, Ui.TEXT, false);
            label.setGravity(Gravity.CENTER);
            label.setMaxLines(2);
            cell.addView(label);
            cell.setOnClickListener(v -> {
                Intent i = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
                        .setClassName(ri.activityInfo.packageName, ri.activityInfo.name)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                try { startActivity(i); } catch (Exception ignored) { }
            });
            Ui.press(cell, 14);
            row.addView(cell);
            n++;
        }
        while (row != null && n % PER_ROW != 0) {
            android.view.View filler = new android.view.View(this);
            row.addView(filler, new LinearLayout.LayoutParams(0, 1, 1f));
            n++;
        }
        setContentView(scroll);
    }
}
