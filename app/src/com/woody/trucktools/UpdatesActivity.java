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
    private Button checkButton, installButton, sessionButton;
    private TextView pendingLine, stateLine;
    private long workStart;
    private String workWhat;
    private final Runnable workTick = new Runnable() {
        @Override public void run() {
            if (workWhat == null) return;
            long s = (System.currentTimeMillis() - workStart) / 1000;
            state("Working: " + workWhat + "  " + s + " s", Ui.WARN);
            main.postDelayed(this, 1000);
        }
    };

    private void state(String text, int color) {
        stateLine.setText(text);
        stateLine.setTextColor(color);
        stateLine.setVisibility(android.view.View.VISIBLE);
    }

    private void working(String what) {
        workWhat = what;
        workStart = System.currentTimeMillis();
        main.removeCallbacks(workTick);
        workTick.run();
    }

    private void finished(boolean ok, String text) {
        workWhat = null;
        main.removeCallbacks(workTick);
        state((ok ? "Done: " : "Failed: ") + text, ok ? Ui.GOOD : Ui.BAD);
    }

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        setContentView(build());
        if (getIntent().getBooleanExtra("checkNow", false)) checkNow();
    }

    @Override
    protected void onDestroy() {
        workWhat = null;
        main.removeCallbacks(workTick);
        super.onDestroy();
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
        if (workWhat != null) return;
        checkButton.setEnabled(false);
        checkButton.setText("Checking\u2026");
        log.setText("");
        working("checking for updates and running anything queued. Usually under a minute, up to 5.");
        final android.content.Context app = getApplicationContext();
        new Thread(() -> {
            UpdateManager.Result r = null;
            String err = null;
            try {
                r = RemoteJob.cycle(app, line -> main.post(() -> log.append(line + "\n")));
            } catch (Throwable t) {
                err = String.valueOf(t);
            }
            final String error = err != null ? err : r != null ? r.error : null;
            main.post(() -> {
                checkButton.setEnabled(true);
                checkButton.setText("Check now");
                refresh();
                String pending = new UpdateManager(this).pendingName();
                if (error != null) finished(false, error);
                else finished(true, pending != null ? "version " + pending + " is ready. Tap Install."
                        : new RemoteConfig(this).lastStatus());
            });
        }, "check-now").start();
    }


    /** For an hour (Claude can lengthen or end it): check every 20 seconds, so Claude can work on the unit nearly live. */
    private void remoteSession() {
        if (System.currentTimeMillis() < UpdateManager.sessionUntil) {
            UpdateManager.sessionUntil = 0;
            sessionButton.setText("Remote session");
            return;
        }
        UpdateManager.sessionUntil = System.currentTimeMillis() + 60 * 60_000L;
        sessionButton.setText("Stop remote session");
        final android.content.Context app = getApplicationContext();
        new Thread(() -> {
            UpdateManager.fresh = true;
            final long began = System.currentTimeMillis();
            String why = "time was up";
            int n = 0;
            try {
                while (System.currentTimeMillis() < UpdateManager.sessionUntil) {
                    final int round = ++n;
                    final long left = (UpdateManager.sessionUntil - System.currentTimeMillis()) / 60_000L;
                    main.post(() -> state("Remote session: check " + round + ", " + (left + 1) + " min left. "
                            + "Claude can work on the unit now. Keep the hotspot on."
                            + (UpdateManager.lastSay != null ? "\nClaude: " + UpdateManager.lastSay : ""), Ui.WARN));
                    try {
                        RemoteJob.cycle(app, line -> { });
                    } catch (Throwable ignored) {
                    }
                    try { Thread.sleep(20_000); } catch (InterruptedException e) { why = "interrupted"; break; }
                }
                if (UpdateManager.sessionUntil == 0) why = "stopped by the button or by Claude";
            } catch (Throwable t) {
                why = "error: " + t;
            } finally {
                // A session ended early on the truck on 18 Dec 2026 and nobody knew why: say why.
                try {
                    new com.woody.trucktools.remote.Reporter(app).queue("session-end-" + com.woody.trucktools.remote.Reporter.stamp() + ".txt",
                            "Remote session ended after " + (System.currentTimeMillis() - began) / 60_000L
                                    + " min and " + n + " checks: " + why + "\n");
                } catch (Throwable ignored) {
                }
                UpdateManager.fresh = false;
                UpdateManager.sessionUntil = 0;
                main.post(() -> {
                    state("Remote session ended." + (UpdateManager.lastSay != null ? "\nClaude: " + UpdateManager.lastSay : ""), Ui.GOOD);
                    sessionButton.setText("Remote session");
                    try { refresh(); } catch (Throwable ignored) { }
                });
            }
        }, "remote-session").start();
    }

    private void installNow() {
        if (workWhat != null) return;
        installButton.setEnabled(false);
        checkButton.setEnabled(false);
        log.setText("");
        working("installing. About a minute, then Bubbie Truck restarts by itself. Keep the truck on.");
        com.woody.trucktools.remote.UpdateNotice.clear(this);
        new Thread(() -> {
            UpdateManager.Result r = new UpdateManager(this).installPending(line -> main.post(() -> log.append(line + "\n")));
            main.post(() -> {
                if (r.error != null) { log.append(r.error + "\n"); finished(false, r.error); }
                else if (!r.installStarted) finished(false, "the install did not start. Tap Check now, then try again.");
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
        Button news = Ui.button(this, "What is new", v -> WhatsNew.show(this));
        LinearLayout.LayoutParams nl = new LinearLayout.LayoutParams(android.view.ViewGroup.LayoutParams.WRAP_CONTENT, android.view.ViewGroup.LayoutParams.WRAP_CONTENT);
        nl.leftMargin = Ui.dp(this, 12);
        row.addView(news, nl);
        sessionButton = Ui.button(this, System.currentTimeMillis() < UpdateManager.sessionUntil ? "Stop remote session" : "Remote session", v -> remoteSession());
        LinearLayout.LayoutParams sl = new LinearLayout.LayoutParams(android.view.ViewGroup.LayoutParams.WRAP_CONTENT, android.view.ViewGroup.LayoutParams.WRAP_CONTENT);
        sl.leftMargin = Ui.dp(this, 12);
        row.addView(sessionButton, sl);
        card.addView(row);
        root.addView(card);

        stateLine = Ui.text(this, "", 20, Ui.WARN, true);
        stateLine.setPadding(0, Ui.dp(this, 14), 0, 0);
        stateLine.setVisibility(android.view.View.GONE);
        card.addView(stateLine);

        log = Ui.text(this, "", 14, Ui.MUTED, false);
        root.addView(log);
        return scroll;
    }
}
