package com.woody.trucktools;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.os.Bundle;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

/** Two buttons: use the Bubbie Truck boot picture, and put the original back. */
public class BootPictureActivity extends Activity {
    private TextView line;
    private Button use, back;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(Ui.BG);
        LinearLayout root = Ui.column(this);
        int pad = Ui.dp(this, 20);
        root.setPadding(pad, pad, pad, pad);
        scroll.addView(root);

        LinearLayout card = Ui.card(this);
        card.addView(Ui.title(this, "Boot picture"));
        card.addView(Ui.text(this,
                "This changes the first still picture the unit shows when it powers on to the Bubbie "
                + "Truck logo. The original picture is saved first, and nothing is changed if it "
                + "cannot be saved. A wrong picture can only look wrong: the unit still starts. "
                + "The moving animation after it is not touched.",
                16, Ui.MUTED, false));
        line = Ui.text(this, "", 17, Ui.TEXT, true);
        line.setPadding(0, Ui.dp(this, 14), 0, 0);
        card.addView(line);
        LinearLayout row = Ui.row(this);
        row.setPadding(0, Ui.dp(this, 14), 0, 0);
        use = Ui.button(this, "Use the Bubbie Truck picture", v -> confirm());
        row.addView(use, Ui.gapRight(this));
        back = Ui.button(this, "Put the original back", v -> work(false));
        row.addView(back);
        card.addView(row);
        root.addView(card);
        setContentView(scroll);
        show(null);
    }

    private void confirm() {
        new AlertDialog.Builder(this)
                .setTitle("Change the boot picture?")
                .setMessage("This writes the small picture area the unit shows at power-on, the same way the seller's own logo chooser does. It has not been done on this truck yet. The original is saved first, nothing is written if it cannot be saved, and you can put it back from this screen at any time.")
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Change it", (d, w) -> work(true))
                .show();
    }

    private void work(final boolean apply) {
        use.setEnabled(false);
        back.setEnabled(false);
        line.setText("Working…");
        final Context app = getApplicationContext();
        new Thread(() -> {
            final String result = apply ? BootPicture.apply(app) : BootPicture.restore(app);
            runOnUiThread(() -> show(result));
        }, "boot-picture").start();
    }

    private void show(String result) {
        String no = BootPicture.check(this);
        use.setEnabled(no == null);
        back.setEnabled(BootPicture.hasBackup(this));
        if (result != null) line.setText(result);
        else if (no != null) line.setText(no);
        else line.setText(BootPicture.changed(this) ? "The Bubbie Truck picture is in use."
                    : BootPicture.hasBackup(this) ? "The original picture is in use." : "Not changed yet.");
    }
}
