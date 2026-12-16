package com.woody.trucktools;

import android.app.Activity;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.format.DateFormat;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import com.woody.trucktools.remote.RemoteConfig;
import com.woody.trucktools.remote.RemoteJob;
import com.woody.trucktools.remote.Reporter;
import com.woody.trucktools.remote.UpdateManager;

/**
 * Over-the-air status and a manual check. Everything here also happens by itself about every
 * 30 minutes whenever the unit has a network.
 */
public class UpdatesActivity extends Activity {

    private final Handler main = new Handler(Looper.getMainLooper());
    private TextView versionLine, statusLine, remoteLine, log;
    private Button checkButton, installButton;
    private TextView pendingLine;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        setContentView(build());
    }

    @Override
    protected void onResume() {
        super.onResume();
        refresh();
    }

    private void refresh() {
        RemoteConfig cfg = new RemoteConfig(this);
        Reporter rep = new Reporter(this);
        versionLine.setText("Version " + BuildInfo.version(this)
                + " (code " + new UpdateManager(this).installedVersionCode() + ")");
        long last = cfg.lastCheck();
        statusLine.setText(cfg.lastStatus()
                + (last == 0 ? "" : "\nLast checked " + DateFormat.format("MMM d, h:mm a", last)));
        String pending = new UpdateManager(this).pendingName();
        if (pending != null) {
            pendingLine.setText("Version " + pending + " is downloaded, checked and ready. Installing takes about a minute "
                    + "and Bubbie Truck restarts by itself. Keep the truck on until it says it is updated.");
            pendingLine.setVisibility(android.view.View.VISIBLE);
            installButton.setVisibility(android.view.View.VISIBLE);
            installButton.setText("Install " + pending + " now");
        } else {
            pendingLine.setVisibility(android.view.View.GONE);
            installButton.setVisibility(android.view.View.GONE);
        }
        int q = rep.queued();
        remoteLine.setText((rep.canUpload()
                ? "Remote reports: on."
                : "Remote reports: off for now. They can be switched on over wifi later.")
                + (q > 0 ? "  " + q + " report" + (q == 1 ? "" : "s") + " waiting to send." : ""));
    }

    private void checkNow() {
        checkButton.setEnabled(false);
        log.setText("");
        new Thread(() -> {
            RemoteJob.cycle(this, line -> main.post(() -> log.append(line + "\n")));
            main.post(() -> {
                checkButton.setEnabled(true);
                refresh();
            });
        }, "check-now").start();
    }

    private void installNow() {
        installButton.setEnabled(false);
        checkButton.setEnabled(false);
        log.setText("");
        com.woody.trucktools.remote.UpdateNotice.clear(this);
        new Thread(() -> {
            UpdateManager.Result r = new UpdateManager(this).installPending(line -> main.post(() -> log.append(line + "\n")));
            main.post(() -> {
                if (r.error != null) log.append(r.error + "\n");
                installButton.setEnabled(true);
                checkButton.setEnabled(true);
                refresh();
            });
        }, "install-now").start();
    }

    private ScrollView build() {
        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(Ui.BG);
        LinearLayout root = Ui.column(this);
        int p = Ui.dp(this, 20);
        root.setPadding(p, p, p, p);
        scroll.addView(root);

        root.addView(Ui.text(this, "Updates over wifi", 26, Ui.TEXT, true));
        TextView intro = Ui.text(this,
                "Bubbie Truck checks your GitHub repo about every 30 minutes whenever the unit is on "
                + "wifi or your hotspot. New versions download by themselves and then wait here for you "
                + "to tap Install. Updates are signed, so the unit ignores anything that did not come from you.", 15, Ui.MUTED, false);
        intro.setPadding(0, Ui.dp(this, 4), 0, Ui.dp(this, 12));
        root.addView(intro);

        LinearLayout card = Ui.card(this);
        versionLine = Ui.text(this, "", 20, Ui.TEXT, true);
        card.addView(versionLine);
        statusLine = Ui.text(this, "", 16, Ui.ACCENT, false);
        statusLine.setPadding(0, Ui.dp(this, 8), 0, Ui.dp(this, 8));
        card.addView(statusLine);
        remoteLine = Ui.text(this, "", 14, Ui.MUTED, false);
        card.addView(remoteLine);
        pendingLine = Ui.text(this, "", 16, Ui.WARN, false);
        pendingLine.setPadding(0, Ui.dp(this, 12), 0, 0);
        pendingLine.setVisibility(android.view.View.GONE);
        card.addView(pendingLine);
        LinearLayout row = Ui.row(this);
        row.setPadding(0, Ui.dp(this, 12), 0, 0);
        checkButton = Ui.button(this, "Check now", v -> checkNow());
        row.addView(checkButton);
        installButton = Ui.button(this, "Install now", v -> installNow());
        installButton.setVisibility(android.view.View.GONE);
        row.addView(installButton);
        card.addView(row);
        root.addView(card);

        log = Ui.text(this, "", 14, Ui.MUTED, false);
        root.addView(log);
        return scroll;
    }
}
