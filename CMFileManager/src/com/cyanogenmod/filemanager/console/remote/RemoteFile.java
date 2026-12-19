package com.cyanogenmod.filemanager.console.remote;

import android.content.Context;

import com.hierynomus.msdtyp.AccessMask;
import com.hierynomus.mserref.NtStatus;
import com.hierynomus.msfscc.FileAttributes;
import com.hierynomus.msfscc.fileinformation.FileAllInformation;
import com.hierynomus.msfscc.fileinformation.FileIdBothDirectoryInformation;
import com.hierynomus.msfscc.fileinformation.ShareInfo;
import com.hierynomus.mssmb2.SMB2CreateDisposition;
import com.hierynomus.mssmb2.SMB2CreateOptions;
import com.hierynomus.mssmb2.SMB2ShareAccess;
import com.hierynomus.mssmb2.SMBApiException;
import com.hierynomus.protocol.commons.EnumWithValue.EnumUtils;
import com.hierynomus.smbj.share.DiskEntry;
import com.hierynomus.smbj.share.DiskShare;
import com.hierynomus.smbj.share.File;

import java.io.FilterOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.EnumSet;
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

    /** The path on the server, in the share: backslashes, "" for the top of the share */
    public String getSmbPath() {
        RemoteShare share = getShare();
        String rel = getRelative();
        int i = rel.indexOf('/');
        String inShare = i < 0 ? "" : rel.substring(i + 1); //$NON-NLS-1$
        String base = share == null || share.path == null ? "" //$NON-NLS-1$
                : share.path.replace('/', '\\').replaceAll("^\\\\+|\\\\+$", ""); //$NON-NLS-1$ //$NON-NLS-2$
        String p = inShare.replace('/', '\\');
        if (base.isEmpty()) return p;
        return p.isEmpty() ? base : base + "\\" + p; //$NON-NLS-1$
    }

    private DiskShare disk() throws IOException {
        RemoteShare share = getShare();
        if (share == null) throw new IOException("Unknown share: " + mPath); //$NON-NLS-1$
        return SmbConnections.get(share);
    }

    private interface Op<T> {
        T run(DiskShare ds) throws IOException;
    }

    private static boolean isTimeout(Throwable t) {
        for (int i = 0; t != null && i < 10; i++, t = t.getCause()) {
            if (t instanceof java.util.concurrent.TimeoutException
                    || t instanceof java.net.SocketTimeoutException) {
                return true;
            }
        }
        return false;
    }

    /** Runs an operation on the share; on a dropped connection reconnects and tries once more */
    private <T> T call(Op<T> op) throws IOException {
        try {
            return op.run(disk());
        } catch (SMBApiException e) {
            throw SmbConnections.toIOException(e);
        } catch (IOException | RuntimeException e) {
            RemoteShare share = getShare();
            if (share == null) throw e;
            SmbConnections.drop(share);
            if (isTimeout(e)) {
                // The server isn't answering (network gone?): trying again only doubles
                // the wait
                throw new IOException("The server isn't answering", e); //$NON-NLS-1$
            }
            try {
                return op.run(disk());
            } catch (SMBApiException e2) {
                throw SmbConnections.toIOException(e2);
            } catch (RuntimeException e2) {
                throw new IOException(e2.getMessage(), e2);
            }
        }
    }

    private static boolean notFound(SMBApiException e) {
        NtStatus st = e.getStatus();
        return st == NtStatus.STATUS_OBJECT_NAME_NOT_FOUND
                || st == NtStatus.STATUS_OBJECT_PATH_NOT_FOUND
                || st == NtStatus.STATUS_NO_SUCH_FILE;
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
        final String smb = getSmbPath();
        FileAllInformation info = call(new Op<FileAllInformation>() {
            @Override
            public FileAllInformation run(DiskShare ds) throws IOException {
                try {
                    return ds.getFileInformation(smb);
                } catch (SMBApiException e) {
                    if (notFound(e)) return null;
                    throw e;
                }
            }
        });
        if (info == null) {
            mExists = Boolean.FALSE;
            return;
        }
        mExists = Boolean.TRUE;
        mDirectory = info.getStandardInformation().isDirectory();
        mLength = mDirectory ? 0 : info.getStandardInformation().getEndOfFile();
        mModified = info.getBasicInformation().getLastWriteTime().toEpochMillis();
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
        final String smb = getSmbPath();
        List<FileIdBothDirectoryInformation> list = call(
                new Op<List<FileIdBothDirectoryInformation>>() {
            @Override
            public List<FileIdBothDirectoryInformation> run(DiskShare ds) {
                return ds.list(smb);
            }
        });
        for (FileIdBothDirectoryInformation i : list) {
            String name = i.getFileName();
            if (name.equals(".") || name.equals("..")) continue; //$NON-NLS-1$ //$NON-NLS-2$
            RemoteFile f = child(name);
            f.mExists = Boolean.TRUE;
            f.mDirectory = EnumUtils.isSet(i.getFileAttributes(),
                    FileAttributes.FILE_ATTRIBUTE_DIRECTORY);
            f.mLength = f.mDirectory ? 0 : i.getEndOfFile();
            f.mModified = i.getLastWriteTime().toEpochMillis();
            out.add(f);
        }
        return out;
    }

    public void mkdir() throws IOException {
        final String smb = getSmbPath();
        call(new Op<Void>() {
            @Override
            public Void run(DiskShare ds) {
                ds.mkdir(smb);
                return null;
            }
        });
        mExists = null;
    }

    /** Creates an empty file; fails if something is already there */
    public void createNewFile() throws IOException {
        final String smb = getSmbPath();
        call(new Op<Void>() {
            @Override
            public Void run(DiskShare ds) {
                ds.openFile(smb, EnumSet.of(AccessMask.GENERIC_WRITE), null,
                        SMB2ShareAccess.ALL, SMB2CreateDisposition.FILE_CREATE, null).close();
                return null;
            }
        });
        mExists = null;
    }

    /** Deletes a file, or a folder with everything in it */
    public void delete() throws IOException {
        final boolean dir = isDirectory();
        final String smb = getSmbPath();
        call(new Op<Void>() {
            @Override
            public Void run(DiskShare ds) {
                if (dir) {
                    ds.rmdir(smb, true);
                } else {
                    ds.rm(smb);
                }
                return null;
            }
        });
        mExists = null;
    }

    /** Renames or moves it within the same share */
    public void renameTo(RemoteFile dst) throws IOException {
        final String smb = getSmbPath();
        final String to = dst.getSmbPath();
        final boolean dir = isDirectory();
        call(new Op<Void>() {
            @Override
            public Void run(DiskShare ds) {
                DiskEntry e = ds.open(smb,
                        EnumSet.of(AccessMask.DELETE, AccessMask.GENERIC_READ), null,
                        SMB2ShareAccess.ALL, SMB2CreateDisposition.FILE_OPEN,
                        EnumSet.of(dir ? SMB2CreateOptions.FILE_DIRECTORY_FILE
                                : SMB2CreateOptions.FILE_NON_DIRECTORY_FILE));
                try {
                    e.rename(to, false);
                } finally {
                    e.close();
                }
                return null;
            }
        });
        mExists = null;
    }

    public boolean isSameShare(RemoteFile other) {
        RemoteShare a = getShare();
        RemoteShare b = other.getShare();
        return a != null && b != null && a.id.equals(b.id);
    }

    /** Opens the file for random-access reading (the caller closes it) */
    public File openForRead() throws IOException {
        final String smb = getSmbPath();
        return call(new Op<File>() {
            @Override
            public File run(DiskShare ds) {
                return ds.openFile(smb, EnumSet.of(AccessMask.GENERIC_READ), null,
                        SMB2ShareAccess.ALL, SMB2CreateDisposition.FILE_OPEN,
                        EnumSet.of(SMB2CreateOptions.FILE_NON_DIRECTORY_FILE));
            }
        });
    }

    public InputStream openInputStream() throws IOException {
        final long size = length();
        final File f = openForRead();
        // Reads by offset and stops at the size: never asks past the end, which some
        // servers answer with a reply smbj can't read (and then drops the connection)
        return new InputStream() {
            private long mPos;

            @Override
            public int read() throws IOException {
                byte[] one = new byte[1];
                return read(one, 0, 1) < 0 ? -1 : one[0] & 0xff;
            }

            @Override
            public int read(byte[] b, int off, int len) throws IOException {
                if (len == 0) return 0;
                if (mPos >= size) return -1;
                int want = (int) Math.min(len, size - mPos);
                int n;
                try {
                    n = f.read(b, mPos, off, want);
                } catch (RuntimeException e) {
                    throw new IOException(e.getMessage(), e);
                }
                if (n <= 0) return -1;
                mPos += n;
                return n;
            }

            @Override
            public long skip(long n) {
                long k = Math.max(0, Math.min(n, size - mPos));
                mPos += k;
                return k;
            }

            @Override
            public int available() {
                return (int) Math.min(Integer.MAX_VALUE, size - mPos);
            }

            @Override
            public void close() {
                closeQuietly(f);
            }
        };
    }

    /**
     * Closes an open file. The data is already read, or written and acknowledged, so a
     * failure here (the connection dropped) mustn't fail the copy
     */
    private static void closeQuietly(File f) {
        try {
            f.close();
        } catch (RuntimeException e) {
            android.util.Log.w("RemoteFile", "Close failed: " + e.getMessage()); //$NON-NLS-1$ //$NON-NLS-2$
        }
    }

    /** Opens the file for writing from the start, creating it or replacing what's there */
    public OutputStream openOutputStream() throws IOException {
        final String smb = getSmbPath();
        final File f = call(new Op<File>() {
            @Override
            public File run(DiskShare ds) {
                return ds.openFile(smb, EnumSet.of(AccessMask.GENERIC_WRITE), null,
                        SMB2ShareAccess.ALL, SMB2CreateDisposition.FILE_OVERWRITE_IF,
                        EnumSet.of(SMB2CreateOptions.FILE_NON_DIRECTORY_FILE));
            }
        });
        mExists = null;
        return new FilterOutputStream(f.getOutputStream()) {
            @Override
            public void write(byte[] b, int off, int len) throws IOException {
                out.write(b, off, len);
            }

            @Override
            public void close() throws IOException {
                try {
                    super.close();
                } finally {
                    closeQuietly(f);
                }
            }
        };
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
            ShareInfo si = call(new Op<ShareInfo>() {
                @Override
                public ShareInfo run(DiskShare ds) {
                    return ds.getShareInformation();
                }
            });
            return new long[] {si.getTotalSpace(), si.getFreeSpace()};
        } catch (Exception e) {
            return null;
        }
    }
}
