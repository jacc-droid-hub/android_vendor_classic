package com.cyanogenmod.filemanager.ui.policy;

import android.content.Context;
import android.media.MediaScannerConnection;
import android.os.AsyncTask;
import android.os.SystemClock;
import android.text.Html;
import android.text.TextUtils;
import android.util.Log;
import android.widget.Toast;

import com.cyanogenmod.filemanager.R;
import com.cyanogenmod.filemanager.archive.ArchiveOperations;
import com.cyanogenmod.filemanager.archive.ArchivePasswordException;
import com.cyanogenmod.filemanager.archive.ArchiveReader;
import com.cyanogenmod.filemanager.listeners.OnRequestRefreshListener;
import com.cyanogenmod.filemanager.model.FileSystemObject;
import com.cyanogenmod.filemanager.model.RegularFile;
import com.cyanogenmod.filemanager.preferences.CompressionMode;
import com.cyanogenmod.filemanager.ui.dialogs.ArchiveDialog;
import com.cyanogenmod.filemanager.ui.dialogs.ArchivePasswordDialog;
import com.cyanogenmod.filemanager.ui.dialogs.MessageProgressDialog;
import com.cyanogenmod.filemanager.util.DialogHelper;
import com.cyanogenmod.filemanager.util.FileHelper;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;

/**
 * Archives read and written by the app itself: with passwords, and without the shell's
 * tools. It does what the app can reach; for the system's own folders (root) the shell
 * commands behind CompressActionPolicy are still there.
 */
public final class ArchiveActionPolicy {

    private static final String TAG = "ArchiveActionPolicy"; //$NON-NLS-1$

    private ArchiveActionPolicy() {
    }

    private static File file(FileSystemObject fso) {
        return new File(fso.getFullPath());
    }

    /** Whether it's an archive the app can look into */
    public static boolean canBrowse(FileSystemObject fso) {
        return fso instanceof RegularFile && !fso.isSecure() && !fso.isRemote()
                && ArchiveReader.typeOf(fso.getName()) != null && file(fso).canRead();
    }

    /** Whether tapping it shows what's inside. An apk is installed instead */
    public static boolean opensHere(FileSystemObject fso) {
        String type = ArchiveReader.typeOf(fso.getName());
        return canBrowse(fso) && !"apk".equals(type) //$NON-NLS-1$
                && !ArchiveReader.isSingleFile(type);
    }

    /** Whether the app can also put the files next to it */
    public static boolean canExtract(FileSystemObject fso) {
        return canBrowse(fso) && file(fso).getParentFile().canWrite();
    }

    /** Whether the app can make an archive of these itself */
    static boolean canCreate(List<FileSystemObject> fsos) {
        for (FileSystemObject fso : fsos) {
            File f = file(fso);
            if (fso.isSecure() || fso.isRemote() || !f.canRead()
                    || !f.getParentFile().canWrite()) {
                return false;
            }
        }
        return !fsos.isEmpty();
    }

    // ---- Work in the background, with a progress dialog

    private abstract static class Job extends AsyncTask<Void, Object, Exception>
            implements ArchiveOperations.Progress {
        final Context mCtx;
        private final int mMessage;
        private final MessageProgressDialog mDialog;
        private volatile String mFile;
        private long mShown;

        Job(Context ctx, int title, int message) {
            mCtx = ctx;
            mMessage = message;
            mDialog = new MessageProgressDialog(ctx, 0, title,
                    R.string.waiting_dialog_msg, true);
            mDialog.setOnCancelListener(new MessageProgressDialog.OnCancelListener() {
                @Override
                public boolean onCancel() {
                    // It stops at the next piece and tidies up after itself
                    return cancel(false);
                }
            });
        }

        abstract void work() throws IOException;

        abstract void onDone();

        /** Starts again with the password */
        void onPassword(boolean wrong) {
            onError(new IOException("Password needed")); //$NON-NLS-1$
        }

        @Override
        protected void onPreExecute() {
            mDialog.show();
        }

        @Override
        protected Exception doInBackground(Void... params) {
            try {
                work();
                return null;
            } catch (IOException | RuntimeException e) {
                return e;
            }
        }

        @Override
        public void onFile(String path) {
            mFile = path;
            update();
        }

        @Override
        public void onBytes(int count) {
            update();
        }

        private void update() {
            // A few times a second is enough to see
            long now = SystemClock.elapsedRealtime();
            if (now - mShown < 200) return;
            mShown = now;
            publishProgress(mFile);
        }

        @Override
        protected void onProgressUpdate(Object... values) {
            if (values[0] == null) return;
            mDialog.setProgress(Html.fromHtml(mCtx.getString(mMessage,
                    TextUtils.htmlEncode((String) values[0]))));
        }

        @Override
        protected void onCancelled(Exception e) {
            mDialog.dismiss();
        }

        @Override
        protected void onPostExecute(Exception e) {
            mDialog.dismiss();
            if (e == null) {
                onDone();
            } else if (e instanceof ArchivePasswordException) {
                onPassword(((ArchivePasswordException) e).isWrong());
            } else {
                onError(e);
            }
        }

        private void onError(Exception e) {
            Log.w(TAG, "Failed", e); //$NON-NLS-1$
            String msg = e.getMessage();
            DialogHelper.delegateDialogShow(mCtx, DialogHelper.createErrorDialog(mCtx,
                    R.string.error_title, mCtx.getString(R.string.archive_failed,
                            TextUtils.isEmpty(msg) ? e.getClass().getSimpleName() : msg)));
        }
    }

    private static void finished(Context ctx, OnRequestRefreshListener refresh, int message,
            File out) {
        if (refresh != null) refresh.onRequestRefresh(null, true);
        DialogHelper.showToast(ctx, ctx.getString(message, out.getPath()), Toast.LENGTH_SHORT);
    }

    /** So pictures and music show up in their apps */
    private static void scan(Context ctx, File f) {
        List<String> paths = new ArrayList<String>();
        collect(f, paths);
        if (!paths.isEmpty()) {
            MediaScannerConnection.scanFile(ctx.getApplicationContext(),
                    paths.toArray(new String[paths.size()]), null, null);
        }
    }

    private static void collect(File f, List<String> out) {
        // Not thousands of source files; the system finds those on its next scan
        if (out.size() >= 1000) return;
        File[] files = f.listFiles();
        if (files == null) {
            out.add(f.getPath());
        } else {
            for (File c : files) collect(c, out);
        }
    }

    /** A name that isn't taken: "photos", then "photos (2)" */
    private static File free(File dir, String name) {
        File f = new File(dir, name);
        int dot = name.lastIndexOf('.');
        String base = dot > 0 ? name.substring(0, dot) : name;
        String ext = dot > 0 ? name.substring(dot) : ""; //$NON-NLS-1$
        for (int n = 2; f.exists(); n++) {
            f = new File(dir, base + " (" + n + ")" + ext); //$NON-NLS-1$ //$NON-NLS-2$
        }
        return f;
    }

    // ---- Extracting

    /** Extracts everything into a new folder next to the archive */
    static void extract(Context ctx, FileSystemObject fso, OnRequestRefreshListener refresh) {
        extract(ctx, file(fso), null, null, refresh);
    }

    private static void extract(final Context ctx, final File archive, final String only,
            final char[] password, final OnRequestRefreshListener refresh) {
        final boolean single = ArchiveReader.isSingleFile(ArchiveReader.typeOf(archive.getName()));
        final File out = free(archive.getParentFile(), only == null
                ? ArchiveReader.baseName(archive.getName())
                : only.substring(only.lastIndexOf('/') + 1));
        new Job(ctx, R.string.waiting_dialog_extracting_title,
                R.string.waiting_dialog_extracting_msg) {
            @Override
            void work() throws IOException {
                ArchiveOperations.extract(new ArchiveReader(archive, password), out, only,
                        single, this);
                scan(ctx, out);
            }

            @Override
            void onDone() {
                finished(ctx, refresh, R.string.msgs_extracting_success, out);
            }

            @Override
            void onPassword(boolean wrong) {
                ArchivePasswordDialog.ask(ctx, archive.getName(), wrong,
                        new ArchivePasswordDialog.Listener() {
                    @Override
                    public void onPassword(char[] p) {
                        extract(ctx, archive, only, p, refresh);
                    }
                }, null);
            }
        }.execute();
    }

    // ---- Looking inside

    /** Shows what's in an archive */
    public static void browse(Context ctx, FileSystemObject fso,
            OnRequestRefreshListener refresh) {
        browse(ctx, file(fso), null, refresh);
    }

    private static void browse(final Context ctx, final File archive, final char[] password,
            final OnRequestRefreshListener refresh) {
        final List<ArchiveReader.Entry> entries = new ArrayList<ArchiveReader.Entry>();
        new Job(ctx, R.string.archive_opening, R.string.waiting_dialog_extracting_msg) {
            @Override
            void work() throws IOException {
                new ArchiveReader(archive, password).list(new ArchiveReader.Visitor() {
                    @Override
                    public boolean visit(ArchiveReader.Entry e, InputStream in) {
                        entries.add(e);
                        return !isCancelled();
                    }
                });
            }

            @Override
            void onDone() {
                // Kept for as long as the dialog is there, so it's asked for once
                final char[][] known = {password};
                new ArchiveDialog(ctx, archive.getName(), entries, new ArchiveDialog.Listener() {
                    @Override
                    public void onOpen(String path) {
                        open(ctx, archive, path, known);
                    }

                    @Override
                    public void onExtract(String path) {
                        if (!archive.getParentFile().canWrite()) {
                            DialogHelper.showToast(ctx, R.string.archive_cant_write_here,
                                    Toast.LENGTH_LONG);
                            return;
                        }
                        extract(ctx, archive, path, known[0], refresh);
                    }
                }).show();
            }

            @Override
            void onPassword(boolean wrong) {
                ArchivePasswordDialog.ask(ctx, archive.getName(), wrong,
                        new ArchivePasswordDialog.Listener() {
                    @Override
                    public void onPassword(char[] p) {
                        browse(ctx, archive, p, refresh);
                    }
                }, null);
            }
        }.execute();
    }

    private static void emptyFolder(File dir) {
        File[] files = dir.listFiles();
        if (files == null) return;
        for (File f : files) {
            emptyFolder(f);
            f.delete();
        }
    }

    /** Opens one file from an archive, by way of a copy in the app's cache */
    private static void open(final Context ctx, final File archive, final String path,
            final char[][] password) {
        final File dir = new File(ctx.getCacheDir(), "archive"); //$NON-NLS-1$
        final File out = new File(new File(dir, String.valueOf(System.currentTimeMillis())),
                path.substring(path.lastIndexOf('/') + 1));
        new Job(ctx, R.string.waiting_dialog_extracting_title,
                R.string.waiting_dialog_extracting_msg) {
            @Override
            void work() throws IOException {
                // The last one opened isn't needed any more
                emptyFolder(dir);
                boolean single = ArchiveReader.isSingleFile(
                        ArchiveReader.typeOf(archive.getName()));
                ArchiveOperations.extract(new ArchiveReader(archive, password[0]), out, path,
                        single, this);
            }

            @Override
            void onDone() {
                FileSystemObject fso = FileHelper.createFileSystemObject(out);
                if (fso != null) {
                    IntentsActionPolicy.openFileSystemObject(ctx, fso, false, null, null);
                }
            }

            @Override
            void onPassword(boolean wrong) {
                ArchivePasswordDialog.ask(ctx, archive.getName(), wrong,
                        new ArchivePasswordDialog.Listener() {
                    @Override
                    public void onPassword(char[] p) {
                        password[0] = p;
                        open(ctx, archive, path, password);
                    }
                }, null);
            }
        }.execute();
    }

    // ---- Making archives

    static void create(final Context ctx, final CompressionMode mode,
            final List<FileSystemObject> fsos, final String dir,
            final OnRequestRefreshListener refresh) {
        if (mode == CompressionMode.A_ZIP_AES) {
            ArchivePasswordDialog.create(ctx, new ArchivePasswordDialog.Listener() {
                @Override
                public void onPassword(char[] password) {
                    create(ctx, mode, password, fsos, dir, refresh);
                }
            });
        } else {
            create(ctx, mode, null, fsos, dir, refresh);
        }
    }

    private static void create(final Context ctx, final CompressionMode mode,
            final char[] password, List<FileSystemObject> fsos, String dir,
            final OnRequestRefreshListener refresh) {
        final List<File> files = new ArrayList<File>();
        for (FileSystemObject fso : fsos) files.add(file(fso));
        File first = files.get(0);
        // One file or folder gives its name, more take that of the folder they're in
        String name = files.size() > 1 ? new File(dir).getName()
                : mode.mArchive && first.isFile() ? FileHelper.getName(first.getName())
                : first.getName();
        String full = name + "." + mode.mExtension; //$NON-NLS-1$
        File free = new File(dir, full);
        // Not free(), which would put the number in the middle of tar.gz
        for (int n = 2; free.exists(); n++) {
            free = new File(dir, name + " (" + n + ")." + mode.mExtension); //$NON-NLS-1$ //$NON-NLS-2$
        }
        final File out = free;
        new Job(ctx, R.string.waiting_dialog_compressing_title,
                R.string.waiting_dialog_compressing_msg) {
            @Override
            void work() throws IOException {
                ArchiveOperations.create(out, mode.mExtension, password, files, this);
                scan(ctx, out);
            }

            @Override
            void onDone() {
                finished(ctx, refresh, R.string.msgs_compressing_success, out);
            }
        }.execute();
    }
}
