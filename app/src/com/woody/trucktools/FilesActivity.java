package com.woody.trucktools;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.os.Environment;
import android.os.StatFs;
import android.os.storage.StorageManager;
import android.os.storage.StorageVolume;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;
import android.widget.Toast;

import com.woody.trucktools.remote.LocalInstall;

import java.io.File;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * Our own file browser: the unit's shared storage and any USB stick or card that is mounted.
 * Big rows, folders first. A tap opens a folder, plays or shows a file with whatever app handles
 * it, or offers to install an app file. Holding a row offers Delete, always with a second
 * question, and only inside shared storage or a stick: nothing of Android or of this app can be
 * reached from here.
 *
 * Reminder shown on the screen: a stick on the one USB port takes the iPhone's place, so wired
 * CarPlay stops while a stick is in.
 */
public class FilesActivity extends Activity {
    private final List<File> places = new ArrayList<>();
    private final List<String> placeNames = new ArrayList<>();
    private final List<File> rows = new ArrayList<>();
    private File dir;
    private TextView crumb, note;
    private LinearLayout placeRow;
    private final Rows adapter = new Rows();

    // ---- where this screen may go ----------------------------------------------------------

    /** The roots: shared storage first, then every stick or card under /storage. */
    static List<File> roots() {
        List<File> out = new ArrayList<>();
        try {
            out.add(Environment.getExternalStorageDirectory().getCanonicalFile());
        } catch (Exception e) {
            out.add(new File("/sdcard"));
        }
        File[] vols = new File("/storage").listFiles();
        if (vols != null) {
            Arrays.sort(vols);
            for (File v : vols) {
                String n = v.getName();
                if (n.equals("emulated") || n.equals("self") || !v.isDirectory() || !v.canRead()) continue;
                try {
                    File c = v.getCanonicalFile();
                    if (!out.contains(c)) out.add(c);
                } catch (Exception ignored) {
                }
            }
        }
        return out;
    }

    /** True for a root itself or anything below one, after links are resolved. */
    static boolean inside(File f) {
        return rootOf(f) != null;
    }

    static File rootOf(File f) {
        try {
            String p = f.getCanonicalPath();
            for (File r : roots()) {
                String rp = r.getPath();
                if (p.equals(rp) || p.startsWith(rp + "/")) return r;
            }
        } catch (Exception ignored) {
        }
        return null;
    }

    /** Only things strictly below a root may be deleted, never a root itself. */
    static boolean deletable(File f) {
        File r = rootOf(f);
        try {
            return r != null && !f.getCanonicalPath().equals(r.getPath());
        } catch (Exception e) {
            return false;
        }
    }

    static String size(long b) {
        if (b < 1024) return b + " B";
        if (b < 1024 * 1024) return String.format(Locale.US, "%.0f KB", b / 1024.0);
        if (b < 1024L * 1024 * 1024) return String.format(Locale.US, "%.1f MB", b / 1048576.0);
        return String.format(Locale.US, "%.2f GB", b / 1073741824.0);
    }

    /** Folders first, then names without regard to case. Hidden dot files go last. */
    static void sort(List<File> l) {
        java.util.Collections.sort(l, (a, b) -> {
            if (a.isDirectory() != b.isDirectory()) return a.isDirectory() ? -1 : 1;
            boolean ha = a.getName().startsWith("."), hb = b.getName().startsWith(".");
            if (ha != hb) return ha ? 1 : -1;
            return a.getName().compareToIgnoreCase(b.getName());
        });
    }

    // ---- screen ----------------------------------------------------------------------------

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        LinearLayout root = Ui.column(this);
        root.setBackgroundColor(Ui.BG);
        int pad = Ui.dp(this, 20);
        root.setPadding(pad, pad, pad, Ui.dp(this, 8));

        LinearLayout top = Ui.row(this);
        top.addView(Ui.text(this, "Files", 30, Ui.TEXT, true));
        placeRow = Ui.row(this);
        placeRow.setPadding(Ui.dp(this, 24), 0, 0, 0);
        top.addView(placeRow, Ui.weight(1));
        TextView up = pill("Up", this::up);
        top.addView(up, new LinearLayout.LayoutParams(Ui.dp(this, 120), Ui.dp(this, 56)));
        root.addView(top);

        crumb = Ui.text(this, "", 16, Ui.MUTED, false);
        crumb.setPadding(0, Ui.dp(this, 8), 0, Ui.dp(this, 2));
        crumb.setSingleLine(true);
        crumb.setEllipsize(android.text.TextUtils.TruncateAt.START);
        root.addView(crumb);
        note = Ui.text(this, "", 15, Ui.WARN, false);
        note.setPadding(0, 0, 0, Ui.dp(this, 6));
        root.addView(note);

        ListView list = new ListView(this);
        list.setDivider(null);
        list.setAdapter(adapter);
        list.setOnItemClickListener((p, v, pos, id) -> tap(rows.get(pos)));
        list.setOnItemLongClickListener((p, v, pos, id) -> { hold(rows.get(pos)); return true; });
        root.addView(list, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));
        setContentView(root);

        String start = getIntent() == null ? null : getIntent().getStringExtra("path");
        dir = start != null && inside(new File(start)) && new File(start).isDirectory() ? new File(start) : null;
    }

    @Override
    protected void onNewIntent(Intent i) {
        super.onNewIntent(i);
        String start = i == null ? null : i.getStringExtra("path");
        if (start != null && inside(new File(start)) && new File(start).isDirectory()) dir = new File(start);
    }

    @Override
    protected void onResume() {
        super.onResume();
        findPlaces();
        if (dir == null || !inside(dir) || !dir.isDirectory()) dir = places.get(0);
        show();
    }

    private void findPlaces() {
        places.clear();
        placeNames.clear();
        List<File> r = roots();
        for (int i = 0; i < r.size(); i++) {
            places.add(r.get(i));
            placeNames.add(i == 0 ? "Unit storage" : label(r.get(i)));
        }
        placeRow.removeAllViews();
        for (int i = 0; i < places.size(); i++) {
            final File p = places.get(i);
            TextView t = pill(placeNames.get(i), () -> { dir = p; show(); });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, Ui.dp(this, 56));
            lp.rightMargin = Ui.dp(this, 10);
            t.setPadding(Ui.dp(this, 20), 0, Ui.dp(this, 20), 0);
            placeRow.addView(t, lp);
        }
    }

    /** "USB stick (KINGSTON)" when Android knows the name, else the folder name. */
    private String label(File root) {
        try {
            StorageManager sm = (StorageManager) getSystemService(STORAGE_SERVICE);
            for (StorageVolume v : sm.getStorageVolumes()) {
                if (v.getUuid() != null && v.getUuid().equalsIgnoreCase(root.getName())) {
                    String d = v.getDescription(this);
                    return d == null || d.isEmpty() ? "USB stick" : d;
                }
            }
        } catch (Throwable ignored) {
        }
        return "Stick " + root.getName();
    }

    private void show() {
        rows.clear();
        File[] kids = dir.listFiles();
        if (kids != null) rows.addAll(Arrays.asList(kids));
        sort(rows);
        adapter.notifyDataSetChanged();
        File root = rootOf(dir);
        int at = root == null ? 0 : Math.max(places.indexOf(root), 0);
        String rel = root == null ? dir.getPath() : dir.getPath().substring(Math.min(root.getPath().length(), dir.getPath().length()));
        String free = "";
        try {
            StatFs s = new StatFs(dir.getPath());
            free = "   " + size(s.getAvailableBytes()) + " free of " + size(s.getTotalBytes());
        } catch (Throwable ignored) {
        }
        crumb.setText(placeNames.get(at) + (rel.isEmpty() ? "" : rel.replace("/", " / ")) + free);
        if (kids == null) note.setText("This folder cannot be read.");
        else if (rows.isEmpty()) note.setText("This folder is empty.");
        else if (places.size() > 1) note.setText("A stick is in: wired CarPlay cannot connect until it is pulled out.");
        else note.setText("");
        note.setVisibility(note.getText().length() == 0 ? View.GONE : View.VISIBLE);
    }

    private void up() {
        File root = rootOf(dir);
        File parent = dir.getParentFile();
        if (root == null || parent == null || dir.getPath().equals(root.getPath()) || !inside(parent)) {
            finish();
            return;
        }
        dir = parent;
        show();
    }

    @Override
    public void onBackPressed() {
        up();
    }

    // ---- actions ---------------------------------------------------------------------------

    private void tap(File f) {
        if (f.isDirectory()) {
            if (!inside(f)) { say("That folder is outside what this screen may open."); return; }
            dir = f;
            show();
            return;
        }
        if (f.getName().toLowerCase(Locale.US).endsWith(".apk")) { askInstall(f); return; }
        try {
            Intent i = new Intent(Intent.ACTION_VIEW)
                    .setDataAndType(FilesProvider.uriFor(f), FilesProvider.mime(f.getName()))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            if (i.resolveActivity(getPackageManager()) == null) {
                say("No app on the unit opens this kind of file.");
                return;
            }
            startActivity(i);
        } catch (Throwable t) {
            say("It did not open (" + t.getMessage() + ").");
        }
    }

    private void askInstall(final File f) {
        String what = LocalInstall.describe(this, f);
        if (what == null) { say("Android cannot read this app file. It may be damaged or made for another kind of device."); return; }
        String no = LocalInstall.refusal(this, f);
        if (no != null) {
            dialog("Not from here", what + "\n\nThis screen does not install it: " + no
                    + ". Bubbie Truck itself is updated on the Updates page.");
            return;
        }
        new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle("Install this app?")
                .setMessage(what + "\n" + size(f.length()) + "\n\nOnly install files you put on the stick yourself.")
                .setNegativeButton("No", null)
                .setPositiveButton("Install", (d, w) -> install(f))
                .show();
    }

    private void install(final File f) {
        note.setText("Installing " + f.getName() + ". This can take a minute.");
        note.setVisibility(View.VISIBLE);
        new Thread(() -> {
            final String r = LocalInstall.install(getApplicationContext(), f);
            runOnUiThread(() -> {
                if (isFinishing()) return;
                show();
                dialog(r.startsWith("SUCCESS") ? "Installed" : r.startsWith("WAITING") ? "Almost there" : "Not installed",
                        r.startsWith("SUCCESS") ? "Done: it is under All apps on the home screen."
                                : r.startsWith("WAITING") ? "Android is asking on its own screen. Tap Install there."
                                : "Failed: " + r);
            });
        }, "files-install").start();
    }

    private void hold(final File f) {
        String when = new SimpleDateFormat("d MMM yyyy h:mm a", Locale.US).format(new Date(f.lastModified()));
        String info = (f.isDirectory() ? "Folder" : size(f.length())) + ", changed " + when;
        AlertDialog.Builder b = new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle(f.getName()).setMessage(info).setNegativeButton("Close", null);
        if (deletable(f)) b.setNeutralButton("Delete", (d, w) -> askDelete(f));
        b.show();
    }

    private void askDelete(final File f) {
        final long[] count = {0, 0};
        tally(f, count, 0);
        String what = f.isDirectory()
                ? "the folder \"" + f.getName() + "\" with " + count[0] + (count[0] == 1 ? " file" : " files") + " (" + size(count[1]) + ")"
                : "\"" + f.getName() + "\" (" + size(f.length()) + ")";
        new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle("Delete for good?")
                .setMessage("This removes " + what + ". It cannot be brought back.")
                .setNegativeButton("Keep it", null)
                .setPositiveButton("Delete", (d, w) -> {
                    boolean ok = deletable(f) && remove(f, 0);
                    say(ok ? "Deleted." : "Failed: the unit would not delete it (a stick can be read-only).");
                    show();
                }).show();
    }

    private static void tally(File f, long[] count, int depth) {
        if (depth > 40) return;
        if (isLink(f) || !f.isDirectory()) { count[0]++; count[1] += f.length(); return; }
        File[] kids = f.listFiles();
        if (kids != null) for (File k : kids) tally(k, count, depth + 1);
    }

    /** Removes a file or a whole folder. Links are removed, never followed. */
    private static boolean remove(File f, int depth) {
        if (depth > 40 || !deletable(f) && !isLink(f)) return false;
        if (!isLink(f) && f.isDirectory()) {
            File[] kids = f.listFiles();
            if (kids != null) for (File k : kids) remove(k, depth + 1);
        }
        return f.delete();
    }

    private static boolean isLink(File f) {
        return java.nio.file.Files.isSymbolicLink(f.toPath());
    }

    // ---- look ------------------------------------------------------------------------------

    private final class Rows extends BaseAdapter {
        @Override public int getCount() { return rows.size(); }
        @Override public Object getItem(int i) { return rows.get(i); }
        @Override public long getItemId(int i) { return i; }

        @Override
        public View getView(int i, View old, ViewGroup parent) {
            LinearLayout row = (LinearLayout) old;
            if (row == null) {
                row = Ui.row(FilesActivity.this);
                row.setMinimumHeight(Ui.dp(FilesActivity.this, 68));
                int p = Ui.dp(FilesActivity.this, 14);
                row.setPadding(p, 0, p, 0);
                TextView kind = Ui.text(FilesActivity.this, "", 15, Ui.ACCENT, true);
                row.addView(kind, new LinearLayout.LayoutParams(Ui.dp(FilesActivity.this, 96), ViewGroup.LayoutParams.WRAP_CONTENT));
                TextView name = Ui.text(FilesActivity.this, "", 21, Ui.TEXT, false);
                name.setSingleLine(true);
                name.setEllipsize(android.text.TextUtils.TruncateAt.MIDDLE);
                row.addView(name, Ui.weight(1));
                TextView sub = Ui.text(FilesActivity.this, "", 15, Ui.MUTED, false);
                sub.setPadding(Ui.dp(FilesActivity.this, 12), 0, 0, 0);
                row.addView(sub);
            }
            File f = rows.get(i);
            ((TextView) row.getChildAt(0)).setText(kind(f));
            ((TextView) row.getChildAt(1)).setText(f.getName());
            ((TextView) row.getChildAt(2)).setText(f.isDirectory() ? "" : size(f.length()));
            GradientDrawable bg = new GradientDrawable();
            bg.setColor(i % 2 == 0 ? Ui.CARD : Ui.BG);
            bg.setCornerRadius(Ui.dp(FilesActivity.this, 10));
            row.setBackground(bg);
            return row;
        }
    }

    static String kind(File f) {
        if (f.isDirectory()) return "FOLDER";
        String m = FilesProvider.mime(f.getName());
        if (f.getName().toLowerCase(Locale.US).endsWith(".apk")) return "APP";
        if (m.startsWith("video/")) return "VIDEO";
        if (m.startsWith("audio/")) return "MUSIC";
        if (m.startsWith("image/")) return "PICTURE";
        if (m.startsWith("text/")) return "TEXT";
        return "FILE";
    }

    private TextView pill(String label, Runnable tap) {
        TextView t = Ui.text(this, label, 18, Ui.TEXT, true);
        t.setGravity(Gravity.CENTER);
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(Ui.dp(this, 14));
        bg.setColor(Ui.CARD);
        t.setBackground(bg);
        t.setOnClickListener(v -> tap.run());
        Ui.press(t, 14);
        return t;
    }

    private void dialog(String title, String text) {
        new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle(title).setMessage(text).setPositiveButton("Close", null).show();
    }

    private void say(String s) {
        Toast.makeText(this, s, Toast.LENGTH_LONG).show();
    }
}
