package com.woody.trucktools;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.provider.OpenableColumns;
import android.webkit.MimeTypeMap;

import java.io.File;
import java.io.FileNotFoundException;
import java.util.Locale;

/**
 * Hands a file on shared storage or a USB stick to the app that will play or show it. Android 8
 * no longer lets an app pass a plain file path to another app, and the system user cannot hand
 * out one-time permissions, so this provider is open to other apps but read-only and limited to
 * places every app with the storage permission can read anyway (never this app's own data).
 */
public class FilesProvider extends ContentProvider {
    static final String AUTHORITY = "com.woody.trucktools.files";

    static Uri uriFor(File f) {
        return new Uri.Builder().scheme("content").authority(AUTHORITY).path(f.getAbsolutePath()).build();
    }

    static String mime(String name) {
        int dot = name.lastIndexOf('.');
        String ext = dot < 0 ? "" : name.substring(dot + 1).toLowerCase(Locale.US);
        String m = MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext);
        if (m != null) return m;
        switch (ext) {
            case "mkv": return "video/x-matroska";
            case "flac": return "audio/flac";
            case "m4a": return "audio/mp4";
            case "apk": return "application/vnd.android.package-archive";
            case "log": return "text/plain";
            default: return "*/*";
        }
    }

    private File file(Uri uri) throws FileNotFoundException {
        String p = uri.getPath();
        if (p == null) throw new FileNotFoundException("no path");
        File f = new File(p);
        if (!FilesActivity.inside(f) || !f.isFile()) throw new FileNotFoundException("not a shared file");
        return f;
    }

    @Override public boolean onCreate() { return true; }

    @Override
    public ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
        if (!"r".equals(mode)) throw new FileNotFoundException("read only");
        return ParcelFileDescriptor.open(file(uri), ParcelFileDescriptor.MODE_READ_ONLY);
    }

    @Override
    public Cursor query(Uri uri, String[] cols, String sel, String[] args, String sort) {
        MatrixCursor c = new MatrixCursor(new String[]{OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE});
        try {
            File f = file(uri);
            c.addRow(new Object[]{f.getName(), f.length()});
        } catch (FileNotFoundException ignored) {
        }
        return c;
    }

    @Override
    public String getType(Uri uri) {
        String p = uri.getPath();
        return p == null ? null : mime(new File(p).getName());
    }

    @Override public Uri insert(Uri uri, ContentValues v) { return null; }
    @Override public int delete(Uri uri, String s, String[] a) { return 0; }
    @Override public int update(Uri uri, ContentValues v, String s, String[] a) { return 0; }
}
