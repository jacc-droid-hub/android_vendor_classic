package com.cyanogenmod.filemanager.providers;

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
 * Lets other apps open local files that have no media store entry:
 * content://.../<absolute path>. Since Android 7 many apps (the package installer
 * among them) refuse file:// links. Not exported; an app gets read access to one
 * file at a time through the intent that opens or sends it. The uri path is the
 * file path, so code that reads uri.getPath() keeps working.
 */
public final class LocalFileProvider extends ContentProvider {

    public static final String AUTHORITY =
            "com.cyanogenmod.filemanager.providers.local"; //$NON-NLS-1$

    private static final String[] COLUMNS = {OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE};

    /** The uri for a local file */
    public static Uri createUri(File file) {
        return new Uri.Builder().scheme("content").authority(AUTHORITY) //$NON-NLS-1$
                .encodedPath(Uri.encode(file.getAbsolutePath(), "/")).build(); //$NON-NLS-1$
    }

    @Override
    public boolean onCreate() {
        return true;
    }

    private static File resolve(Uri uri) throws FileNotFoundException {
        String path = uri.getPath();
        if (path == null || !path.startsWith("/") || path.contains("/../") //$NON-NLS-1$ //$NON-NLS-2$
                || path.endsWith("/..")) { //$NON-NLS-1$
            throw new FileNotFoundException(String.valueOf(uri));
        }
        File f = new File(path);
        if (!f.isFile() || !f.canRead()) {
            throw new FileNotFoundException(String.valueOf(uri));
        }
        return f;
    }

    @Override
    public Cursor query(Uri uri, String[] projection, String selection, String[] selectionArgs,
            String sortOrder) {
        File f;
        try {
            f = resolve(uri);
        } catch (FileNotFoundException e) {
            return null;
        }
        if (projection == null) projection = COLUMNS;
        MatrixCursor c = new MatrixCursor(projection);
        Object[] row = new Object[projection.length];
        for (int i = 0; i < projection.length; i++) {
            if (OpenableColumns.DISPLAY_NAME.equals(projection[i])) {
                row[i] = f.getName();
            } else if (OpenableColumns.SIZE.equals(projection[i])) {
                row[i] = f.length();
            }
        }
        c.addRow(row);
        return c;
    }

    @Override
    public String getType(Uri uri) {
        String name = uri.getLastPathSegment();
        if (name != null) {
            int dot = name.lastIndexOf('.');
            if (dot >= 0) {
                String mime = MimeTypeMap.getSingleton().getMimeTypeFromExtension(
                        name.substring(dot + 1).toLowerCase(Locale.ROOT));
                if (mime != null) return mime;
            }
        }
        return "application/octet-stream"; //$NON-NLS-1$
    }

    @Override
    public ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
        if (mode.indexOf('w') >= 0 || mode.indexOf('t') >= 0) {
            throw new FileNotFoundException("read only"); //$NON-NLS-1$
        }
        return ParcelFileDescriptor.open(resolve(uri), ParcelFileDescriptor.MODE_READ_ONLY);
    }

    @Override
    public Uri insert(Uri uri, ContentValues values) {
        throw new UnsupportedOperationException();
    }

    @Override
    public int delete(Uri uri, String selection, String[] selectionArgs) {
        throw new UnsupportedOperationException();
    }

    @Override
    public int update(Uri uri, ContentValues values, String selection, String[] selectionArgs) {
        throw new UnsupportedOperationException();
    }
}
