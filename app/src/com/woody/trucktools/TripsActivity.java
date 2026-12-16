package com.woody.trucktools;

import android.app.Activity;
import android.os.Bundle;
import android.widget.LinearLayout;
import android.widget.ScrollView;

import java.util.Locale;

/** The trip log: totals and the most recent trips, newest first. */
public class TripsActivity extends Activity {
    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(Ui.BG);
        LinearLayout root = Ui.column(this);
        int p = Ui.dp(this, 20);
        root.setPadding(p, p, p, p);
        scroll.addView(root);
        root.addView(Ui.text(this, "Trips", 26, Ui.TEXT, true));
        root.addView(Ui.text(this, String.format(Locale.US, "%.1f miles logged in %d trips",
                TripLog.totalMiles(this), TripLog.prefs(this).getInt("trips", 0)), 18, Ui.ACCENT, false));
        String h = TripLog.prefs(this).getString("history", "");
        if (h.isEmpty()) {
            root.addView(Ui.text(this, "No trips yet. A trip starts when the truck moves.", 16, Ui.MUTED, false));
        } else {
            for (String line : h.split("\n")) {
                android.widget.TextView t = Ui.text(this, line, 17, Ui.TEXT, false);
                t.setPadding(0, Ui.dp(this, 10), 0, 0);
                root.addView(t);
            }
        }
        setContentView(scroll);
    }
}
