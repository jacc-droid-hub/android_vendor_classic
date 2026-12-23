package com.cyanogenmod.filemanager.console.remote;

import android.content.Context;


import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.List;

/**
 * A file or folder on a network share, addressed by its path in the app: the remote
 * storage mount point (the list of saved shares), then the share's name, then the path in
 * the share. It works like java.io.File, so the remote commands read like the secure
 * storage ones. Each call talks to the server; listings carry what they learnt along.
 */
public class RemoteFile {

    private final String mMountPoint;
    private final String mPath;
    private final Context mCtx;

    // What's known about it, from a listing or a stat; null until asked
    private Boolean mExists;
    private boolean mDirectory;
    private long mLength;
    private long mModified;

    public RemoteFile(Context ctx, String mountPoint, String path) {
        mCtx = ctx.getApplicationContext();
        mMountPoint = trim(mountPoint);
        mPath = trim(path);
    }

    private static String trim(String p) {
        while (p.length() > 1 && p.endsWith("/")) p = p.substring(0, p.length() - 1); //$NON-NLS-1$
        return p;
    }

    /** Whether a path in the app belongs to remote storage */
    public static boolean isRemotePath(String mountPoint, String path) {
        String mp = trim(mountPoint);
        String p = trim(path);
        return p.equals(mp) || p.startsWith(mp + "/"); //$NON-NLS-1$
    }

    public String getPath() {
        return mPath;
    }

    public String getName() {
        int i = mPath.lastIndexOf('/');
        return i >= 0 ? mPath.substring(i + 1) : mPath;
    }

    public String getParent() {
        int i = mPath.lastIndexOf('/');
        return i > 0 ? mPath.substring(0, i) : "/"; //$NON-NLS-1$
    }

    public RemoteFile getParentFile() {
        return new RemoteFile(mCtx, mMountPoint, getParent());
    }

    public RemoteFile child(String name) {
        return new RemoteFile(mCtx, mMountPoint, mPath + "/" + name); //$NON-NLS-1$
    }

    /** The list of shares itself */
    public boolean isMountPoint() {
        return mPath.equals(mMountPoint);
    }

    /** The folder of a saved share (the top of what can be browsed in it) */
    public boolean isShareRoot() {
        return !isMountPoint() && getRelative().indexOf('/') < 0;
    }

    private String getRelative() {
        return isMountPoint() ? "" : mPath.substring(mMountPoint.length() + 1); //$NON-NLS-1$
    }

    /** The saved share it is on; null for the list of shares, or a share that's gone */
    public RemoteShare getShare() {
        if (isMountPoint()) return null;
        String rel = getRelative();
        int i = rel.indexOf('/');
        return RemoteShare.findByName(mCtx, i < 0 ? rel : rel.substring(0, i));
    }

    /** The path from the folder the share opens in; "" for that folder */
    private String getPathInShare() {
        String rel = getRelative();
        int i = rel.indexOf('/');
        return i < 0 ? "" : rel.substring(i + 1); //$NON-NLS-1$
    }

    private RemoteBackend backend() throws IOException {
        RemoteShare share = getShare();
        if (share == null) throw new IOException("Unknown share: " + mPath); //$NON-NLS-1$
        return RemoteBackends.get(share);
    }

    private void stat() throws IOException {
        if (mExists != null) return;
        if (isMountPoint()) {
            mExists = Boolean.TRUE;
            mDirectory = true;
            return;
        }
        if (getShare() == null) {
            mExists = Boolean.FALSE;
            return;
        }
        if (isShareRoot()) {
            // A saved share's folder: known without asking the server (the drawer checks it
            // on the UI thread); listing it is what connects
            mExists = Boolean.TRUE;
            mDirectory = true;
            return;
        }
        set(backend().stat(getPathInShare()));
    }

    private void set(RemoteBackend.Info info) {
        mExists = Boolean.valueOf(info != null);
        if (info == null) return;
        mDirectory = info.directory;
        mLength = info.length;
        mModified = info.modified;
    }

    public boolean exists() throws IOException {
        stat();
        return mExists.booleanValue();
    }

    public boolean isDirectory() throws IOException {
        return exists() && mDirectory;
    }

    public boolean isFile() throws IOException {
        return exists() && !mDirectory;
    }

    public long length() throws IOException {
        stat();
        return mLength;
    }

    public long lastModified() throws IOException {
        stat();
        return mModified;
    }

    /** The files and folders in it; the saved shares for the list of shares */
    public List<RemoteFile> listFiles() throws IOException {
        List<RemoteFile> out = new ArrayList<RemoteFile>();
        if (isMountPoint()) {
            for (RemoteShare s : RemoteShare.getAll(mCtx)) {
                RemoteFile f = child(s.name);
                f.mExists = Boolean.TRUE;
                f.mDirectory = true;
                out.add(f);
            }
            return out;
        }
        for (RemoteBackend.Info i : backend().list(getPathInShare())) {
            RemoteFile f = child(i.name);
            f.set(i);
            out.add(f);
        }
        return out;
    }

    public void mkdir() throws IOException {
        backend().mkdir(getPathInShare());
        mExists = null;
    }

    /** Creates an empty file; fails if something is already there */
    public void createNewFile() throws IOException {
        backend().create(getPathInShare());
        mExists = null;
    }

    /** Deletes a file, or a folder with everything in it */
    public void delete() throws IOException {
        backend().delete(getPathInShare(), isDirectory());
        mExists = null;
    }

    /** Renames or moves it within the same share */
    public void renameTo(RemoteFile dst) throws IOException {
        backend().rename(getPathInShare(), dst.getPathInShare(), isDirectory());
        mExists = null;
    }

    public boolean isSameShare(RemoteFile other) {
        RemoteShare a = getShare();
        RemoteShare b = other.getShare();
        return a != null && b != null && a.id.equals(b.id);
    }

    /** Opens the file for reading at any position (the caller closes it) */
    public RemoteBackend.Reader openForRead() throws IOException {
        return backend().openReader(getPathInShare(), length());
    }

    public InputStream openInputStream() throws IOException {
        return backend().openInput(getPathInShare(), length());
    }

    /** Opens the file for writing from the start, creating it or replacing what's there */
    public OutputStream openOutputStream() throws IOException {
        OutputStream out = backend().openOutput(getPathInShare());
        mExists = null;
        return out;
    }

    // For the long-running commands (search, folder size, checksum, read), which report
    // errors through their listener: a failure reads as "not there" / "empty"

    public boolean existsOrFalse() {
        try {
            return exists();
        } catch (IOException e) {
            return false;
        }
    }

    public boolean isDirectoryOrFalse() {
        try {
            return isDirectory();
        } catch (IOException e) {
            return false;
        }
    }

    public boolean isFileOrFalse() {
        try {
            return isFile();
        } catch (IOException e) {
            return false;
        }
    }

    public long lengthOrZero() {
        try {
            return length();
        } catch (IOException e) {
            return 0;
        }
    }

    public RemoteFile[] listFilesOrNull() {
        try {
            List<RemoteFile> l = listFiles();
            return l.toArray(new RemoteFile[l.size()]);
        } catch (IOException e) {
            return null;
        }
    }

    /** Total and free space of the share; null if unknown */
    public long[] getSpace() {
        try {
            return backend().space();
        } catch (Exception e) {
            return null;
        }
    }
}
