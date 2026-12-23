package com.cyanogenmod.filemanager.console.remote;

import android.os.SystemClock;
import android.util.Log;

import org.apache.commons.net.ftp.FTP;
import org.apache.commons.net.ftp.FTPClient;
import org.apache.commons.net.ftp.FTPFile;
import org.apache.commons.net.ftp.FTPReply;
import org.apache.commons.net.ftp.FTPSClient;

import java.io.FilterInputStream;
import java.io.FilterOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;

/**
 * FTP servers, plain or over TLS, with Apache Commons Net. A connection does one thing at a
 * time (a copy keeps it until it's done), so there's a small pool of them.
 */
class FtpBackend implements RemoteBackend {

    private static final String TAG = "FtpBackend"; //$NON-NLS-1$

    private static final int TIMEOUT_MS = 15000;
    private static final int MAX_IDLE = 3;
    /** Ask whether a connection is still there before using it after this long */
    private static final long CHECK_AFTER_MS = 20 * 1000L;
    private static final int IMPLICIT_TLS_PORT = 990;

    private static final class Client {
        final FTPClient ftp;
        /** The folder the login starts in, without a slash at the end */
        final String home;
        final boolean mlst;
        long idleSince;

        Client(FTPClient ftp, String home, boolean mlst) {
            this.ftp = ftp;
            this.home = home;
            this.mlst = mlst;
        }
    }

    private interface Op<T> {
        T run(Client c) throws IOException;
    }

    /** The server said no; the connection is fine */
    private static final class Refused extends IOException {
        final int code;

        Refused(FTPClient ftp) {
            super(String.valueOf(ftp.getReplyString()).trim());
            code = ftp.getReplyCode();
        }

        IOException explain() {
            switch (code) {
                case FTPReply.NOT_LOGGED_IN:
                case FTPReply.NEED_ACCOUNT_FOR_STORING_FILES:
                    return RemoteIOException.denied(getMessage());
                case FTPReply.INSUFFICIENT_STORAGE:
                case FTPReply.STORAGE_ALLOCATION_EXCEEDED:
                    return RemoteIOException.full(getMessage());
                default:
                    return RemoteIOException.refused(getMessage());
            }
        }
    }

    private final RemoteShare mShare;
    private final ArrayDeque<Client> mIdle = new ArrayDeque<Client>();
    private boolean mClosed;

    FtpBackend(RemoteShare share) {
        mShare = share;
    }

    private Client connect() throws IOException {
        FTPClient ftp;
        RemoteTls tls = null;
        if (RemoteShare.TYPE_FTPS.equals(mShare.type)) {
            tls = new RemoteTls(mShare);
            FTPSClient s = new FTPSClient(mShare.port == IMPLICIT_TLS_PORT, tls.getContext());
            s.setHostnameVerifier(tls);
            // Not TLS 1.3: the server sends session tickets after the handshake, which nothing
            // reads during an upload. Closing with them unread resets the connection, and the
            // end of the file is lost while the server says all is well
            s.setEnabledProtocols(new String[] {"TLSv1.2"}); //$NON-NLS-1$
            ftp = s;
        } else {
            ftp = new FTPClient();
        }
        ftp.setConnectTimeout(TIMEOUT_MS);
        ftp.setDefaultTimeout(TIMEOUT_MS);
        ftp.setDataTimeout(Duration.ofMillis(TIMEOUT_MS));
        ftp.setControlEncoding("UTF-8"); //$NON-NLS-1$
        try {
            ftp.connect(mShare.host, mShare.port);
            if (!FTPReply.isPositiveCompletion(ftp.getReplyCode())) {
                throw RemoteIOException.refused(ftp.getReplyString());
            }
            boolean guest = mShare.isGuest();
            if (!ftp.login(guest ? "anonymous" : mShare.user, //$NON-NLS-1$
                    guest ? "anonymous@" : mShare.password)) { //$NON-NLS-1$
                throw RemoteIOException.login(new IOException(ftp.getReplyString()));
            }
            if (ftp instanceof FTPSClient) {
                // Encrypt the files too, not only the commands
                ((FTPSClient) ftp).execPBSZ(0);
                ((FTPSClient) ftp).execPROT("P"); //$NON-NLS-1$
            }
            ftp.setFileType(FTP.BINARY_FILE_TYPE);
            ftp.enterLocalPassiveMode();
            boolean mlst = ftp.hasFeature("MLST"); //$NON-NLS-1$
            if (ftp.hasFeature("UTF8")) { //$NON-NLS-1$
                // Some servers want to be told; others are always in UTF-8 and may refuse
                ftp.sendCommand("OPTS", "UTF8 ON"); //$NON-NLS-1$ //$NON-NLS-2$
            }
            String home = ftp.printWorkingDirectory();
            return new Client(ftp, home == null ? "" : trimEnd(home), mlst); //$NON-NLS-1$
        } catch (IOException | RuntimeException e) {
            disconnect(ftp);
            IOException io = e instanceof IOException
                    ? (IOException) e : new IOException(e.getMessage(), e);
            throw tls != null ? tls.explain(io) : io;
        }
    }

    private static void disconnect(FTPClient ftp) {
        try {
            ftp.disconnect();
        } catch (IOException e) {
            // Gone already
        }
    }

    /** An idle connection that still works, or null */
    private Client takeIdle() {
        while (true) {
            Client c;
            synchronized (mIdle) {
                c = mIdle.pollFirst();
            }
            if (c == null) return null;
            if (SystemClock.elapsedRealtime() - c.idleSince < CHECK_AFTER_MS) return c;
            try {
                if (c.ftp.sendNoOp()) return c;
            } catch (IOException e) {
                // The server hung up, as they do on idle connections
            }
            disconnect(c.ftp);
        }
    }

    private void release(Client c) {
        synchronized (mIdle) {
            if (!mClosed && mIdle.size() < MAX_IDLE) {
                c.idleSince = SystemClock.elapsedRealtime();
                mIdle.addFirst(c);
                return;
            }
        }
        disconnect(c.ftp);
    }

    /** Runs a command; the connection goes back to the pool unless the command keeps it */
    private <T> T call(Op<T> op, boolean keep) throws IOException {
        Client c = takeIdle();
        boolean reused = c != null;
        while (true) {
            try {
                if (c == null) c = connect();
                T r = op.run(c);
                if (!keep) release(c);
                return r;
            } catch (Refused e) {
                Log.w(TAG, e.getMessage());
                release(c);
                throw e.explain();
            } catch (IOException e) {
                if (c != null) disconnect(c.ftp);
                RemoteIOException known = RemoteIOException.from(e);
                if (known != null) throw known;
                if (!reused) throw e;
                // The old connection had dropped: once more on a new one
                reused = false;
                c = null;
            }
        }
    }

    private static String trimEnd(String p) {
        while (p.endsWith("/")) p = p.substring(0, p.length() - 1); //$NON-NLS-1$
        return p;
    }

    private String abs(Client c, String path) {
        String base = mShare.path == null ? "" : trimEnd(mShare.path); //$NON-NLS-1$
        if (!base.startsWith("/")) { //$NON-NLS-1$
            base = base.isEmpty() ? c.home : c.home + "/" + base; //$NON-NLS-1$
        }
        String p = path.isEmpty() ? base : base + "/" + path; //$NON-NLS-1$
        return p.isEmpty() ? "/" : p; //$NON-NLS-1$
    }

    private static void check(FTPClient ftp, boolean ok) throws IOException {
        if (!ok) throw new Refused(ftp);
    }

    @Override
    public void test() throws IOException {
        call(c -> {
            if (!c.ftp.changeWorkingDirectory(abs(c, ""))) { //$NON-NLS-1$
                throw RemoteIOException.noFolder(c.ftp.getReplyString());
            }
            return null;
        }, false);
    }

    private static Info toInfo(Client c, FTPFile f, String name, String abs) throws IOException {
        boolean dir = f.isDirectory();
        if (!dir && !f.isFile()) {
            // A link: a folder if it can be entered
            dir = c.ftp.changeWorkingDirectory(abs);
        }
        long modified = f.getTimestamp() != null ? f.getTimestamp().getTimeInMillis() : 0;
        return new Info(name, dir, Math.max(0, f.getSize()), modified);
    }

    /** What's in a folder, without . and .. */
    private static List<FTPFile> listFiles(Client c, String abs) throws IOException {
        FTPFile[] files;
        if (c.mlst) {
            files = c.ftp.mlistDir(abs);
        } else {
            // Many servers take LIST's argument apart at spaces, so go there first
            check(c.ftp, c.ftp.changeWorkingDirectory(abs));
            files = c.ftp.listFiles();
        }
        check(c.ftp, FTPReply.isPositiveCompletion(c.ftp.getReplyCode()));
        List<FTPFile> out = new ArrayList<FTPFile>();
        for (FTPFile f : files) {
            if (f == null || f.getName() == null) continue;
            String name = f.getName();
            if (name.equals(".") || name.equals("..") || name.isEmpty() //$NON-NLS-1$ //$NON-NLS-2$
                    || name.indexOf('/') >= 0) {
                continue;
            }
            out.add(f);
        }
        return out;
    }

    private Info stat(Client c, String path) throws IOException {
        String abs = abs(c, path);
        if (path.isEmpty()) {
            return c.ftp.changeWorkingDirectory(abs) ? new Info(null, true, 0, 0) : null;
        }
        if (c.mlst) {
            FTPFile f = c.ftp.mlistFile(abs);
            if (f != null) return toInfo(c, f, null, abs);
            int code = c.ftp.getReplyCode();
            if (code == FTPReply.FILE_UNAVAILABLE || FTPReply.isPositiveCompletion(code)) {
                return null;
            }
            throw new Refused(c.ftp);
        }
        int i = path.lastIndexOf('/');
        String parent = abs(c, i < 0 ? "" : path.substring(0, i)); //$NON-NLS-1$
        String name = path.substring(i + 1);
        if (!c.ftp.changeWorkingDirectory(parent)) return null;
        for (FTPFile f : listFiles(c, parent)) {
            if (name.equals(f.getName())) return toInfo(c, f, null, abs);
        }
        return null;
    }

    @Override
    public Info stat(String path) throws IOException {
        return call(c -> stat(c, path), false);
    }

    @Override
    public List<Info> list(String path) throws IOException {
        return call(c -> {
            String abs = abs(c, path);
            List<Info> out = new ArrayList<Info>();
            for (FTPFile f : listFiles(c, abs)) {
                out.add(toInfo(c, f, f.getName(), abs + "/" + f.getName())); //$NON-NLS-1$
            }
            return out;
        }, false);
    }

    @Override
    public void mkdir(String path) throws IOException {
        call(c -> {
            check(c.ftp, c.ftp.makeDirectory(abs(c, path)));
            return null;
        }, false);
    }

    @Override
    public void create(String path) throws IOException {
        if (stat(path) != null) throw RemoteIOException.exists(path);
        openOutput(path).close();
    }

    private void delete(Client c, String abs, boolean directory) throws IOException {
        // First as a file: for a link to a folder that removes the link, not what's in the
        // folder. For a real folder the server refuses
        if (c.ftp.deleteFile(abs)) return;
        if (!directory) throw new Refused(c.ftp);
        for (FTPFile f : listFiles(c, abs)) {
            delete(c, abs + "/" + f.getName(), f.isDirectory()); //$NON-NLS-1$
        }
        check(c.ftp, c.ftp.removeDirectory(abs));
    }

    @Override
    public void delete(String path, boolean directory) throws IOException {
        call(c -> {
            delete(c, abs(c, path), directory);
            return null;
        }, false);
    }

    @Override
    public void rename(String from, String to, boolean directory) throws IOException {
        call(c -> {
            // Servers replace what's there without asking
            if (!from.equalsIgnoreCase(to) && stat(c, to) != null) {
                throw RemoteIOException.exists(to);
            }
            check(c.ftp, c.ftp.rename(abs(c, from), abs(c, to)));
            return null;
        }, false);
    }

    private InputStream openAt(String path, final long pos, final long size)
            throws IOException {
        final Client[] used = new Client[1];
        InputStream in = call(c -> {
            c.ftp.setRestartOffset(pos);
            InputStream s = c.ftp.retrieveFileStream(abs(c, path));
            check(c.ftp, s != null);
            used[0] = c;
            return s;
        }, true);
        final Client c = used[0];
        return new FilterInputStream(in) {
            private long mPos = pos;
            private boolean mEnd;
            private boolean mClosed;

            @Override
            public int read() throws IOException {
                byte[] one = new byte[1];
                return read(one, 0, 1) < 0 ? -1 : one[0] & 0xff;
            }

            @Override
            public int read(byte[] b, int off, int len) throws IOException {
                int n = in.read(b, off, len);
                if (n < 0) {
                    mEnd = true;
                } else {
                    mPos += n;
                }
                return n;
            }

            @Override
            public boolean markSupported() {
                return false;
            }

            @Override
            public void close() throws IOException {
                if (mClosed) return;
                mClosed = true;
                try {
                    if (!mEnd && mPos >= size) mEnd = in.read() < 0;
                    in.close();
                    if (mEnd) {
                        boolean ok = c.ftp.completePendingCommand();
                        if (ok) {
                            release(c);
                            return;
                        }
                    }
                } catch (IOException e) {
                    if (mEnd) {
                        disconnect(c.ftp);
                        throw e;
                    }
                }
                // Stopped part way: hanging up is the one sure way to end a transfer
                disconnect(c.ftp);
                if (mEnd) throw RemoteIOException.refused(c.ftp.getReplyString());
            }
        };
    }

    @Override
    public Reader openReader(String path, long size) throws IOException {
        return new StreamReader(pos -> openAt(path, pos, size), size);
    }

    @Override
    public InputStream openInput(String path, long size) throws IOException {
        return openAt(path, 0, size);
    }

    @Override
    public OutputStream openOutput(String path) throws IOException {
        final Client[] used = new Client[1];
        OutputStream out = call(c -> {
            OutputStream s = c.ftp.storeFileStream(abs(c, path));
            check(c.ftp, s != null);
            used[0] = c;
            return s;
        }, true);
        final Client c = used[0];
        return new FilterOutputStream(out) {
            private boolean mClosed;

            @Override
            public void write(byte[] b, int off, int len) throws IOException {
                out.write(b, off, len);
            }

            @Override
            public void close() throws IOException {
                if (mClosed) return;
                mClosed = true;
                boolean ok;
                try {
                    out.close();
                    // The server says here whether it has the whole file
                    ok = c.ftp.completePendingCommand();
                } catch (IOException e) {
                    disconnect(c.ftp);
                    throw e;
                }
                if (!ok) {
                    Refused r = new Refused(c.ftp);
                    release(c);
                    throw r.explain();
                }
                release(c);
            }
        };
    }

    @Override
    public long[] space() {
        // FTP has no command for it
        return null;
    }

    @Override
    public void close() {
        final List<Client> idle;
        synchronized (mIdle) {
            mClosed = true;
            idle = new ArrayList<Client>(mIdle);
            mIdle.clear();
        }
        if (idle.isEmpty()) return;
        new Thread("FtpClose") { //$NON-NLS-1$
            @Override
            public void run() {
                for (Client c : idle) disconnect(c.ftp);
            }
        }.start();
    }
}
