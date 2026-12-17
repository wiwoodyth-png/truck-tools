package com.woody.trucktools;

import android.app.Activity;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.os.Handler;
import android.provider.CallLog;
import android.provider.ContactsContract;
import android.view.Gravity;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Our own phone screen for calls over Bluetooth: dial pad, the call in progress, answer, hang up,
 * keypad tones, recent numbers and the contacts the phone shared with the unit.
 *
 * It talks to Android's hands-free service (see PhoneLine), not to the seller's phone app, which
 * stays installed and is one tap away at the bottom. While CarPlay is connected the iPhone drops
 * its Bluetooth phone link, so the screen says that calls go through CarPlay.
 */
public class PhoneActivity extends Activity {
    static final String SELLER = "com.syu.bt";
    private static final int KEEP = 12;

    private PhoneLine line;
    private final Handler handler = new Handler();
    private TextView status, number, green, red, listTitle;
    private LinearLayout list;
    private String typed = "";
    private int shown = PhoneLine.NO_CALL;
    private String shownNumber = "";
    private boolean showContacts;
    private Map<String, String> names = new LinkedHashMap<>();

    private final BroadcastReceiver changes = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent i) { refresh(); }
    };

    private final Runnable tick = new Runnable() {
        @Override public void run() {
            refresh();
            handler.postDelayed(this, 1500);
        }
    };

    private SharedPreferences prefs() {
        return getSharedPreferences("phone", MODE_PRIVATE);
    }

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        line = new PhoneLine(this, () -> runOnUiThread(this::refresh));
        String lacks = PhoneLine.missing();
        android.util.Log.i(PhoneLine.TAG, "phone: hands-free methods missing on this unit: " + (lacks.isEmpty() ? "none" : lacks));
        LinearLayout root = Ui.row(this);
        root.setBackgroundColor(Ui.BG);
        root.setGravity(Gravity.TOP);
        int pad = Ui.dp(this, 20);
        root.setPadding(pad, pad, pad, pad);

        // Left: state, number, call buttons, recents.
        LinearLayout left = Ui.column(this);
        status = Ui.text(this, "", 18, Ui.MUTED, false);
        left.addView(status);
        number = Ui.text(this, "", 44, Ui.TEXT, true);
        number.setSingleLine(true);
        number.setMinHeight(Ui.dp(this, 64));
        number.setGravity(Gravity.CENTER_VERTICAL);
        left.addView(number);
        LinearLayout act = Ui.row(this);
        act.setPadding(0, Ui.dp(this, 8), 0, Ui.dp(this, 10));
        green = big("Call", Ui.GOOD, this::onGreen);
        red = big("Erase", Ui.CARD, this::onRed);
        red.setOnLongClickListener(v -> { if (shown == PhoneLine.NO_CALL) { typed = ""; show(); } return true; });
        act.addView(green, weighted(1, 10));
        act.addView(red, weighted(1, 0));
        left.addView(act);
        LinearLayout tabs = Ui.row(this);
        listTitle = Ui.text(this, "", 15, Ui.MUTED, false);
        tabs.addView(listTitle, Ui.weight(1));
        TextView flip = Ui.text(this, "Recent / Contacts", 15, Ui.ACCENT, true);
        flip.setPadding(Ui.dp(this, 12), Ui.dp(this, 8), 0, Ui.dp(this, 8));
        flip.setOnClickListener(v -> { showContacts = !showContacts; fillList(); });
        tabs.addView(flip);
        left.addView(tabs);
        ScrollView sc = new ScrollView(this);
        list = Ui.column(this);
        sc.addView(list);
        left.addView(sc, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));
        TextView seller = Ui.text(this, "Use the seller's phone screen", 15, Ui.MUTED, false);
        seller.setPadding(0, Ui.dp(this, 8), 0, 0);
        seller.setOnClickListener(v -> openSeller());
        left.addView(seller);
        LinearLayout.LayoutParams ll = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1.15f);
        ll.rightMargin = Ui.dp(this, 20);
        root.addView(left, ll);

        // Right: the pad.
        LinearLayout padCol = Ui.column(this);
        String[][] keys = {{"1", "2", "3"}, {"4", "5", "6"}, {"7", "8", "9"}, {"*", "0", "#"}};
        for (int r = 0; r < keys.length; r++) {
            LinearLayout row = Ui.row(this);
            for (int k = 0; k < 3; k++) {
                final char key = keys[r][k].charAt(0);
                TextView t = pill(keys[r][k], 34, () -> onKey(key));
                if (key == '0') t.setOnLongClickListener(v -> { if (shown == PhoneLine.NO_CALL && typed.isEmpty()) { typed = "+"; show(); } return true; });
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1);
                lp.rightMargin = Ui.dp(this, k < 2 ? 10 : 0);
                row.addView(t, lp);
            }
            LinearLayout.LayoutParams rp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1);
            rp.bottomMargin = Ui.dp(this, r < 3 ? 10 : 0);
            padCol.addView(row, rp);
        }
        root.addView(padCol, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1));
        setContentView(root);

        String dial = getIntent() == null ? null : getIntent().getStringExtra("number");
        if (dial != null) typed = PhoneLine.clean(dial);
    }

    @Override
    protected void onStart() {
        super.onStart();
        line.open();
        IntentFilter f = new IntentFilter(PhoneLine.ACTION_CALL);
        f.addAction(PhoneLine.ACTION_LINK);
        registerReceiver(changes, f);
        new Thread(() -> {
            final Map<String, String> n = loadContacts();
            runOnUiThread(() -> { names = n; fillList(); });
        }, "phone-contacts").start();
        handler.post(tick);
    }

    @Override
    protected void onStop() {
        super.onStop();
        handler.removeCallbacks(tick);
        try {
            unregisterReceiver(changes);
        } catch (Exception ignored) {
        }
        line.close();
    }

    // ---- state -----------------------------------------------------------------------------

    private void refresh() {
        line.open();
        List<PhoneLine.Call> calls = line.calls();
        int was = shown;
        shown = calls.isEmpty() ? PhoneLine.NO_CALL : calls.get(0).state;
        shownNumber = calls.isEmpty() ? "" : calls.get(0).number;
        if (shown != PhoneLine.NO_CALL && !shownNumber.isEmpty() && was == PhoneLine.NO_CALL) remember(shownNumber);
        if (was != PhoneLine.NO_CALL && shown == PhoneLine.NO_CALL) { typed = ""; fillList(); }
        show();
    }

    private boolean ringing() {
        return shown == PhoneLine.INCOMING || shown == PhoneLine.WAITING;
    }

    private void show() {
        String phone = line.phoneName();
        boolean carPlay = Boolean.TRUE.equals(UnitState.carPlayUp());
        if (shown != PhoneLine.NO_CALL) {
            status.setText(PhoneLine.stateName(shown) + (phone == null ? "" : " on " + phone));
            status.setTextColor(ringing() ? Ui.WARN : Ui.GOOD);
            String who = nameOf(shownNumber);
            number.setText(who != null ? who : shownNumber.isEmpty() ? "Unknown number" : PhoneLine.pretty(shownNumber));
        } else {
            if (phone != null) status.setText("Connected to " + phone);
            else if (carPlay) status.setText("CarPlay is connected: calls go through CarPlay, not this screen.");
            else if (!line.problem.isEmpty()) status.setText(line.problem);
            else status.setText(line.ready() ? "No phone is connected for calls. Pair or reconnect it on the Bluetooth page."
                        : "Looking for the phone link");
            status.setTextColor(phone != null ? Ui.MUTED : Ui.WARN);
            number.setText(typed.isEmpty() ? "" : PhoneLine.pretty(typed));
        }
        if (ringing()) { paint(green, "Answer", Ui.GOOD, true); paint(red, "Decline", Ui.BAD, true); }
        else if (shown != PhoneLine.NO_CALL) { paint(green, "", Ui.CARD, false); paint(red, "Hang up", Ui.BAD, true); }
        else {
            paint(green, typed.isEmpty() && !last().isEmpty() ? "Redial" : "Call", Ui.GOOD, phone != null);
            paint(red, "Erase", Ui.CARD, !typed.isEmpty());
        }
    }

    private void onKey(char key) {
        if (shown != PhoneLine.NO_CALL) {
            if (!ringing()) line.tone(key);
            return;
        }
        if (typed.length() < 20) typed += key;
        show();
    }

    private void onGreen() {
        if (ringing()) {
            if (!line.answer()) say("The phone did not take the answer. Answer on the phone.");
        } else if (shown == PhoneLine.NO_CALL) {
            String n = typed.isEmpty() ? last() : typed;
            if (typed.isEmpty() && !n.isEmpty()) { typed = n; show(); return; }  // first tap shows it
            call(n);
        }
        handler.postDelayed(this::refresh, 600);
    }

    private void onRed() {
        if (ringing()) {
            if (!line.reject()) say("The phone did not take that. Decline on the phone.");
        } else if (shown != PhoneLine.NO_CALL) {
            if (!line.hangUp()) say("The phone did not take that. Hang up on the phone.");
        } else if (!typed.isEmpty()) {
            typed = typed.substring(0, typed.length() - 1);
            show();
        }
        handler.postDelayed(this::refresh, 600);
    }

    private void call(String n) {
        if (PhoneLine.clean(n).isEmpty()) return;
        if (line.phone() == null) { say("No phone is connected for calls."); return; }
        if (line.dial(n)) remember(n);
        else say("The phone did not start the call. Dial on the phone.");
    }

    // ---- recent numbers and contacts ---------------------------------------------------------

    private String last() {
        String r = prefs().getString("recent", "");
        int nl = r.indexOf('\n');
        return nl < 0 ? r : r.substring(0, nl);
    }

    private void remember(String n) {
        String c = PhoneLine.clean(n);
        if (c.isEmpty()) return;
        StringBuilder b = new StringBuilder(c);
        int kept = 1;
        for (String old : prefs().getString("recent", "").split("\n")) {
            if (old.isEmpty() || old.equals(c) || kept >= KEEP) continue;
            b.append('\n').append(old);
            kept++;
        }
        prefs().edit().putString("recent", b.toString()).apply();
    }

    private String nameOf(String n) {
        String c = tail(n);
        return c.isEmpty() ? null : names.get(c);
    }

    /** The last 10 digits, so +1 916 555 0123 and 9165550123 are the same person. */
    private static String tail(String n) {
        String c = PhoneLine.clean(n).replace("+", "");
        return c.length() > 10 ? c.substring(c.length() - 10) : c;
    }

    /** Number tail to name, from the contacts the phone shared with the unit (may be none). */
    private Map<String, String> loadContacts() {
        Map<String, String> out = new LinkedHashMap<>();
        try (Cursor c = getContentResolver().query(ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                new String[]{ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
                        ContactsContract.CommonDataKinds.Phone.NUMBER},
                null, null, ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME + " COLLATE NOCASE")) {
            while (c != null && c.moveToNext() && out.size() < 2000) {
                String t = tail(c.getString(1));
                if (!t.isEmpty() && c.getString(0) != null && !out.containsKey(t)) out.put(t, c.getString(0));
            }
        } catch (Throwable ignored) {   // no permission (plan B) or no contacts provider
        }
        return out;
    }

    /** Recent numbers: ours first, then the call log the phone shared, if any. */
    private List<String> recents() {
        List<String> out = new ArrayList<>();
        for (String s : prefs().getString("recent", "").split("\n")) if (!s.isEmpty()) out.add(s);
        try (Cursor c = getContentResolver().query(CallLog.Calls.CONTENT_URI, new String[]{CallLog.Calls.NUMBER},
                null, null, CallLog.Calls.DATE + " DESC")) {
            while (c != null && c.moveToNext() && out.size() < 30) {
                String n = PhoneLine.clean(c.getString(0));
                if (!n.isEmpty() && !out.contains(n)) out.add(n);
            }
        } catch (Throwable ignored) {
        }
        return out;
    }

    private void fillList() {
        list.removeAllViews();
        if (showContacts) {
            listTitle.setText(names.isEmpty() ? "The phone has not shared contacts with the unit" : "Contacts (" + names.size() + ")");
            int n = 0;
            for (Map.Entry<String, String> e : names.entrySet()) {
                if (n++ >= 300) break;
                list.addView(entry(e.getValue(), PhoneLine.pretty(e.getKey()), e.getKey()));
            }
        } else {
            List<String> r = recents();
            listTitle.setText(r.isEmpty() ? "No recent numbers yet" : "Recent");
            for (String n : r) {
                String who = nameOf(n);
                list.addView(entry(who != null ? who : PhoneLine.pretty(n), who != null ? PhoneLine.pretty(n) : "", n));
            }
        }
    }

    private LinearLayout entry(String title, String sub, final String n) {
        LinearLayout row = Ui.row(this);
        row.setMinimumHeight(Ui.dp(this, 56));
        row.addView(Ui.text(this, title, 20, Ui.TEXT, false), Ui.weight(1));
        row.addView(Ui.text(this, sub, 15, Ui.MUTED, false));
        row.setOnClickListener(v -> { if (shown == PhoneLine.NO_CALL) { typed = PhoneLine.clean(n); show(); } });
        Ui.press(row, 8);
        return row;
    }

    // ---- look ------------------------------------------------------------------------------

    private TextView pill(String label, float sp, Runnable tap) {
        TextView t = Ui.text(this, label, sp, Ui.TEXT, true);
        t.setGravity(Gravity.CENTER);
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(Ui.dp(this, 14));
        bg.setColor(Ui.CARD);
        t.setBackground(bg);
        t.setOnClickListener(v -> tap.run());
        Ui.press(t, 14);
        return t;
    }

    private TextView big(String label, int color, Runnable tap) {
        TextView t = Ui.text(this, label, 24, 0xFF000000, true);
        t.setGravity(Gravity.CENTER);
        t.setMinHeight(Ui.dp(this, 76));
        t.setOnClickListener(v -> tap.run());
        Ui.press(t, 14);
        paint(t, label, color, true);
        return t;
    }

    private void paint(TextView t, String label, int color, boolean live) {
        t.setText(label);
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(Ui.dp(this, 14));
        bg.setColor(color);
        t.setBackground(bg);
        t.setTextColor(color == Ui.CARD ? Ui.TEXT : 0xFF000000);
        t.setAlpha(live ? 1f : 0.35f);
    }

    private LinearLayout.LayoutParams weighted(float w, int gapDp) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, w);
        lp.rightMargin = Ui.dp(this, gapDp);
        return lp;
    }

    private void openSeller() {
        Intent i = getPackageManager().getLaunchIntentForPackage(SELLER);
        if (i == null) { say("The seller's phone screen is not on this unit."); return; }
        try {
            startActivity(i);
        } catch (Throwable t) {
            say("It did not open.");
        }
    }

    private void say(String s) {
        Toast.makeText(this, s, Toast.LENGTH_LONG).show();
    }
}
