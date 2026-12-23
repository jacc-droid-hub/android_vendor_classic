package com.cyanogenmod.filemanager.providers;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.ParcelFileDescriptor;
import android.os.ProxyFileDescriptorCallback;
import android.os.StrictMode;
import android.os.storage.StorageManager;
import android.provider.OpenableColumns;
import android.system.ErrnoException;
import android.system.OsConstants;
import android.util.Log;
import android.webkit.MimeTypeMap;

import com.cyanogenmod.filemanager.console.remote.RemoteConsole;
import com.cyanogenmod.filemanager.console.remote.RemoteFile;
import com.cyanogenmod.filemanager.console.remote.RemoteBackend;

import java.io.FileNotFoundException;
import java.io.IOException;
import java.util.Locale;

/**
 * Lets other apps open files on network shares: content://.../<path in the app>. Not
 * exported; apps get read access to one file at a time through the intent that opens or
 * sends it. Reads go straight to the server and can seek, so videos and big files work
 * without copying them to the phone first.
 */
public final class RemoteResourceProvider extends ContentProvider {

    private static final String TAG = "RemoteResourceProvider"; //$NON-NLS-1$

    public static final String AUTHORITY =
            "com.cyanogenmod.filemanager.providers.remote"; //$NON-NLS-1$

    private static final String[] COLUMNS = {OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE};

    private static HandlerThread sThread;

    /** The uri for a file on a network share */
    public static Uri createUri(String path) {
        return new Uri.Builder().scheme("content").authority(AUTHORITY) //$NON-NLS-1$
                .encodedPath(Uri.encode(path, "/")).build(); //$NON-NLS-1$
    }

    @Override
    public boolean onCreate() {
        return true;
    }

    private RemoteFile resolve(Uri uri) throws FileNotFoundException {
        RemoteConsole console = RemoteConsole.getInstance(getContext(), 64 * 1024);
        String path = uri.getPath();
        if (path == null || path.contains("/../") || path.endsWith("/..") //$NON-NLS-1$ //$NON-NLS-2$
                || !console.isRemoteResource(path)) {
            throw new FileNotFoundException(String.valueOf(uri));
        }
        return console.file(path);
    }

    @Override
    public Cursor query(Uri uri, String[] projection, String selection, String[] selectionArgs,
            String sortOrder) {
        // Binder calls carry the caller's StrictMode rules; an app calling from its main
        // thread would get network access refused here, though this is a binder thread
        StrictMode.ThreadPolicy old = allowNetwork();
        try {
            return doQuery(uri, projection);
        } finally {
            StrictMode.setThreadPolicy(old);
        }
    }

    private Cursor doQuery(Uri uri, String[] projection) {
        RemoteFile f;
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
                try {
                    row[i] = f.length();
                } catch (IOException e) {
                    row[i] = null;
                }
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

    private static synchronized Handler handler() {
        if (sThread == null) {
            sThread = new HandlerThread("RemoteResourceIO"); //$NON-NLS-1$
            sThread.start();
        }
        return new Handler(sThread.getLooper());
    }

    @Override
    public ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
        StrictMode.ThreadPolicy old = allowNetwork();
        try {
            return doOpenFile(uri, mode);
        } finally {
            StrictMode.setThreadPolicy(old);
        }
    }

    private static StrictMode.ThreadPolicy allowNetwork() {
        StrictMode.ThreadPolicy old = StrictMode.getThreadPolicy();
        StrictMode.setThreadPolicy(new StrictMode.ThreadPolicy.Builder(old)
                .permitNetwork().build());
        return old;
    }

    private ParcelFileDescriptor doOpenFile(Uri uri, String mode)
            throws FileNotFoundException {
        if (mode.indexOf('w') >= 0 || mode.indexOf('t') >= 0) {
            throw new FileNotFoundException("read only"); //$NON-NLS-1$
        }
        RemoteFile f = resolve(uri);
        final RemoteBackend.Reader file;
        final long size;
        try {
            if (!f.isFile()) throw new FileNotFoundException(String.valueOf(uri));
            size = f.length();
            file = f.openForRead();
        } catch (IOException e) {
            Log.w(TAG, "Can't open " + uri, e); //$NON-NLS-1$
            throw new FileNotFoundException(e.getMessage());
        }
        StorageManager sm = getContext().getSystemService(StorageManager.class);
        try {
            return sm.openProxyFileDescriptor(ParcelFileDescriptor.MODE_READ_ONLY,
                    new ProxyFileDescriptorCallback() {
                @Override
                public long onGetSize() {
                    return size;
                }

                @Override
                public int onRead(long offset, int length, byte[] data) throws ErrnoException {
                    int done = 0;
                    try {
                        while (done < length && offset + done < size) {
                            int n = file.read(data, offset + done, done, length - done);
                            if (n <= 0) break;
                            done += n;
                        }
                    } catch (IOException | RuntimeException e) {
                        Log.w(TAG, "Read failed", e); //$NON-NLS-1$
                        throw new ErrnoException("read", OsConstants.EIO); //$NON-NLS-1$
                    }
                    return done;
                }

                @Override
                public void onRelease() {
                    try {
                        file.close();
                    } catch (RuntimeException e) {
                        // The connection is gone already
                    }
                }
            }, handler());
        } catch (IOException e) {
            file.close();
            throw new FileNotFoundException(e.getMessage());
        }
    }

    @Override
    public Uri insert(Uri uri, ContentValues values) {
        return null;
    }

    @Override
    public int delete(Uri uri, String selection, String[] selectionArgs) {
        return 0;
    }

    @Override
    public int update(Uri uri, ContentValues values, String selection, String[] selectionArgs) {
        return 0;
    }
}
