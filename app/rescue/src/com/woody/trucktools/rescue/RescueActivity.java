package com.woody.trucktools.rescue;

import android.app.Activity;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.text.format.DateFormat;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

/** One screen: what the rescue app last did, and a button to fix Truck Tools now. */
public class RescueActivity extends Activity {
    private TextView status;
    private Button fix;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        Rescue.schedule(this);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(0xFF101418);
        int p = (int) (24 * getResources().getDisplayMetrics().density);
        root.setPadding(p, p, p, p);

        TextView title = new TextView(this);
        title.setText("Truck Tools Rescue");
        title.setTextSize(26);
        title.setTextColor(0xFFE8ECEF);
        root.addView(title);

        TextView about = new TextView(this);
        about.setText("This keeps Truck Tools working over wifi if an update ever breaks it. It checks "
                + "about every hour by itself. You only need this screen if Truck Tools will not open.");
        about.setTextSize(16);
        about.setTextColor(0xFF8C98A4);
        about.setPadding(0, p / 3, 0, p / 2);
        root.addView(about);

        status = new TextView(this);
        status.setTextSize(18);
        status.setTextColor(0xFF4FB3BF);
        root.addView(status);

        fix = new Button(this);
        fix.setText("Fix Truck Tools now");
        fix.setAllCaps(false);
        fix.setTextSize(18);
        fix.setTextColor(Color.BLACK);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(0xFF4FB3BF);
        bg.setCornerRadius(p / 2f);
        fix.setBackground(bg);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, (int) (56 * getResources().getDisplayMetrics().density));
        lp.topMargin = p;
        fix.setPadding(p, 0, p, 0);
        root.addView(fix, lp);
        fix.setOnClickListener(v -> {
            fix.setEnabled(false);
            status.setText("Checking…");
            new Thread(() -> {
                String s = Rescue.check(this, true);
                runOnUiThread(() -> { status.setText(s); fix.setEnabled(true); });
            }, "rescue-now").start();
        });
        setContentView(root);
    }

    @Override
    protected void onResume() {
        super.onResume();
        android.content.SharedPreferences sp = getSharedPreferences("rescue", MODE_PRIVATE);
        long at = sp.getLong("at", 0);
        status.setText(sp.getString("status", "Not checked yet.")
                + (at == 0 ? "" : "\n" + DateFormat.format("MMM d, h:mm a", at)));
    }
}
