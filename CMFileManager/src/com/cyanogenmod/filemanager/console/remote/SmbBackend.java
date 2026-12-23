package com.cyanogenmod.filemanager.console.remote;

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

/** Windows shares, with smbj. SmbConnections keeps the connection. */
class SmbBackend implements RemoteBackend {

    private final RemoteShare mShare;

    SmbBackend(RemoteShare share) {
        mShare = share;
    }

    /** The path on the server, in the share: backslashes, "" for the top of the share */
    private String smb(String path) {
        String base = mShare.path == null ? "" //$NON-NLS-1$
                : mShare.path.replace('/', '\\').replaceAll("^\\\\+|\\\\+$", ""); //$NON-NLS-1$ //$NON-NLS-2$
        String p = path.replace('/', '\\');
        if (base.isEmpty()) return p;
        return p.isEmpty() ? base : base + "\\" + p; //$NON-NLS-1$
    }

    private interface Op<T> {
        T run(DiskShare ds) throws IOException;
    }

    /** Runs an operation on the share; on a dropped connection reconnects and tries once more */
    private <T> T call(Op<T> op) throws IOException {
        try {
            return op.run(SmbConnections.get(mShare));
        } catch (SMBApiException e) {
            // The server answered (not found, denied...): the connection is fine
            throw SmbConnections.toIOException(e);
        } catch (IOException | RuntimeException e) {
            RemoteIOException known = RemoteIOException.from(e);
            SmbConnections.drop(mShare);
            if (known != null) {
                // A timeout means the network is gone (trying again only doubles the
                // wait); a login or permission error won't change either
                throw known;
            }
            try {
                return op.run(SmbConnections.get(mShare));
            } catch (SMBApiException e2) {
                throw SmbConnections.toIOException(e2);
            } catch (IOException | RuntimeException e2) {
                RemoteIOException known2 = RemoteIOException.from(e2);
                throw known2 != null ? known2 : asIOException(e2);
            }
        }
    }

    private static IOException asIOException(Exception e) {
        return e instanceof IOException ? (IOException) e : new IOException(e.getMessage(), e);
    }

    private static boolean notFound(SMBApiException e) {
        NtStatus st = e.getStatus();
        return st == NtStatus.STATUS_OBJECT_NAME_NOT_FOUND
                || st == NtStatus.STATUS_OBJECT_PATH_NOT_FOUND
                || st == NtStatus.STATUS_NO_SUCH_FILE;
    }

    @Override
    public void test() throws IOException {
        DiskShare ds = SmbConnections.open(mShare);
        try {
            String start = smb(""); //$NON-NLS-1$
            if (!start.isEmpty() && !ds.folderExists(start)) {
                throw RemoteIOException.noFolder(mShare.path);
            }
        } catch (SMBApiException e) {
            if (RemoteIOException.isMissing(e)) throw RemoteIOException.noFolder(mShare.path);
            throw new IOException(e);
        } finally {
            close(ds);
        }
    }

    private static void close(DiskShare ds) {
        try {
            ds.getTreeConnect().getSession().getConnection().close(true);
        } catch (IOException | RuntimeException e) {
            // It connected, which is what was asked
        }
    }

    @Override
    public Info stat(String path) throws IOException {
        final String smb = smb(path);
        FileAllInformation info = call(ds -> {
            try {
                return ds.getFileInformation(smb);
            } catch (SMBApiException e) {
                if (notFound(e)) return null;
                throw e;
            }
        });
        if (info == null) return null;
        return new Info(null, info.getStandardInformation().isDirectory(),
                info.getStandardInformation().getEndOfFile(),
                info.getBasicInformation().getLastWriteTime().toEpochMillis());
    }

    @Override
    public List<Info> list(String path) throws IOException {
        final String smb = smb(path);
        List<Info> out = new ArrayList<Info>();
        List<FileIdBothDirectoryInformation> list = call(ds -> ds.list(smb));
        for (FileIdBothDirectoryInformation i : list) {
            String name = i.getFileName();
            if (name.equals(".") || name.equals("..")) continue; //$NON-NLS-1$ //$NON-NLS-2$
            out.add(new Info(name, EnumUtils.isSet(i.getFileAttributes(),
                    FileAttributes.FILE_ATTRIBUTE_DIRECTORY), i.getEndOfFile(),
                    i.getLastWriteTime().toEpochMillis()));
        }
        return out;
    }

    @Override
    public void mkdir(String path) throws IOException {
        final String smb = smb(path);
        call(ds -> {
            ds.mkdir(smb);
            return null;
        });
    }

    @Override
    public void create(String path) throws IOException {
        final String smb = smb(path);
        call(ds -> {
            ds.openFile(smb, EnumSet.of(AccessMask.GENERIC_WRITE), null,
                    SMB2ShareAccess.ALL, SMB2CreateDisposition.FILE_CREATE, null).close();
            return null;
        });
    }

    @Override
    public void delete(String path, boolean directory) throws IOException {
        final String smb = smb(path);
        call(ds -> {
            if (directory) {
                ds.rmdir(smb, true);
            } else {
                ds.rm(smb);
            }
            return null;
        });
    }

    @Override
    public void rename(String from, String to, boolean directory) throws IOException {
        final String smb = smb(from);
        final String dst = smb(to);
        call(ds -> {
            DiskEntry e = ds.open(smb,
                    EnumSet.of(AccessMask.DELETE, AccessMask.GENERIC_READ), null,
                    SMB2ShareAccess.ALL, SMB2CreateDisposition.FILE_OPEN,
                    EnumSet.of(directory ? SMB2CreateOptions.FILE_DIRECTORY_FILE
                            : SMB2CreateOptions.FILE_NON_DIRECTORY_FILE));
            try {
                e.rename(dst, false);
            } finally {
                e.close();
            }
            return null;
        });
    }

    private File openForRead(String path) throws IOException {
        final String smb = smb(path);
        return call(ds -> ds.openFile(smb, EnumSet.of(AccessMask.GENERIC_READ), null,
                SMB2ShareAccess.ALL, SMB2CreateDisposition.FILE_OPEN,
                EnumSet.of(SMB2CreateOptions.FILE_NON_DIRECTORY_FILE)));
    }

    @Override
    public Reader openReader(String path, final long size) throws IOException {
        final File f = openForRead(path);
        return new Reader() {
            @Override
            public int read(byte[] b, long pos, int off, int len) throws IOException {
                // Never asks past the end, which some servers answer with a reply smbj
                // can't read (and then drops the connection)
                if (pos >= size) return -1;
                try {
                    return f.read(b, pos, off, (int) Math.min(len, size - pos));
                } catch (RuntimeException e) {
                    throw new IOException(e.getMessage(), e);
                }
            }

            @Override
            public void close() {
                closeQuietly(f);
            }
        };
    }

    @Override
    public InputStream openInput(String path, long size) throws IOException {
        return new ReaderInputStream(openReader(path, size), size);
    }

    /**
     * Closes an open file. The data is already read, or written and acknowledged, so a
     * failure here (the connection dropped) mustn't fail the copy
     */
    private static void closeQuietly(File f) {
        try {
            f.close();
        } catch (RuntimeException e) {
            android.util.Log.w("SmbBackend", "Close failed: " + e.getMessage()); //$NON-NLS-1$ //$NON-NLS-2$
        }
    }

    @Override
    public OutputStream openOutput(String path) throws IOException {
        final String smb = smb(path);
        final File f = call(ds -> ds.openFile(smb, EnumSet.of(AccessMask.GENERIC_WRITE), null,
                SMB2ShareAccess.ALL, SMB2CreateDisposition.FILE_OVERWRITE_IF,
                EnumSet.of(SMB2CreateOptions.FILE_NON_DIRECTORY_FILE)));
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

    @Override
    public long[] space() throws IOException {
        ShareInfo si = call(ds -> ds.getShareInformation());
        return new long[] {si.getTotalSpace(), si.getFreeSpace()};
    }

    @Override
    public void close() {
        SmbConnections.drop(mShare);
    }
}
