package com.cyanogenmod.filemanager.console.remote;

import android.util.Base64;
import android.util.Log;

import com.cyanogenmod.filemanager.R;
import com.jcraft.jsch.ChannelSftp;
import com.jcraft.jsch.HostKey;
import com.jcraft.jsch.HostKeyRepository;
import com.jcraft.jsch.JSch;
import com.jcraft.jsch.JSchAlgoNegoFailException;
import com.jcraft.jsch.JSchException;
import com.jcraft.jsch.Session;
import com.jcraft.jsch.SftpATTRS;
import com.jcraft.jsch.SftpException;
import com.jcraft.jsch.SftpProgressMonitor;
import com.jcraft.jsch.SftpStatVFS;
import com.jcraft.jsch.UIKeyboardInteractive;
import com.jcraft.jsch.UserInfo;

import java.io.FilterInputStream;
import java.io.FilterOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;

/**
 * SFTP servers (files over SSH), with JSch. One SSH connection carries several channels, and a
 * channel does one thing at a time (a copy keeps it until it's done), so there's a small pool.
 */
class SftpBackend implements RemoteBackend {

    private static final String TAG = "SftpBackend"; //$NON-NLS-1$

    private static final int TIMEOUT_MS = 15000;
    private static final int MAX_IDLE = 3;
    /** Data requests under way at once; more than JSch's 16 keeps fast networks busy */
    private static final int REQUESTS = 48;

    private interface Op<T> {
        T run(ChannelSftp c) throws SftpException, IOException;
    }

    /**
     * Knows the one server key the user chose to trust for this share. There's no authority to
     * ask for SSH, so the first connection always shows the key.
     */
    private static final class Keys implements HostKeyRepository {
        private final String mAccepted;
        volatile String mRejected;

        Keys(String accepted) {
            mAccepted = accepted;
        }

        @Override
        public int check(String host, byte[] key) {
            String fp;
            try {
                // As ssh and ssh-keygen print it
                fp = "SHA256:" + Base64.encodeToString( //$NON-NLS-1$
                        MessageDigest.getInstance("SHA-256").digest(key), //$NON-NLS-1$
                        Base64.NO_WRAP | Base64.NO_PADDING);
            } catch (NoSuchAlgorithmException e) {
                return NOT_INCLUDED;
            }
            if (fp.equals(mAccepted)) return OK;
            mRejected = fp;
            return NOT_INCLUDED;
        }

        @Override
        public void add(HostKey key, UserInfo ui) {
        }

        @Override
        public void remove(String host, String type) {
        }

        @Override
        public void remove(String host, String type, byte[] key) {
        }

        @Override
        public String getKnownHostsRepositoryID() {
            return TAG;
        }

        @Override
        public HostKey[] getHostKey() {
            return new HostKey[0];
        }

        @Override
        public HostKey[] getHostKey(String host, String type) {
            return new HostKey[0];
        }
    }

    /** Answers servers that ask for the password as a question (keyboard-interactive) */
    private static final class Answers implements UserInfo, UIKeyboardInteractive {
        private final String mPassword;
        private boolean mAsked;

        Answers(String password) {
            mPassword = password;
        }

        @Override
        public String[] promptKeyboardInteractive(String destination, String name,
                String instruction, String[] prompt, boolean[] echo) {
            if (prompt.length == 0) return new String[0];
            // Only one plain question can be the password. Asked again, it was wrong
            if (mAsked || prompt.length != 1 || echo[0]) return null;
            mAsked = true;
            return new String[] {mPassword};
        }

        @Override
        public String getPassphrase() {
            return null;
        }

        @Override
        public String getPassword() {
            return mPassword;
        }

        @Override
        public boolean promptPassword(String message) {
            return false;
        }

        @Override
        public boolean promptPassphrase(String message) {
            return false;
        }

        @Override
        public boolean promptYesNo(String message) {
            return false;
        }

        @Override
        public void showMessage(String message) {
        }
    }

    private final RemoteShare mShare;
    private final Object mConnectLock = new Object();
    private final ArrayDeque<ChannelSftp> mIdle = new ArrayDeque<ChannelSftp>();
    private Session mSession;
    private boolean mClosed;

    SftpBackend(RemoteShare share) {
        mShare = share;
    }

    private Session connect() throws IOException {
        Keys keys = new Keys(mShare.certificate);
        Session s = null;
        try {
            JSch jsch = new JSch();
            jsch.setHostKeyRepository(keys);
            s = jsch.getSession(mShare.user, mShare.host, mShare.port);
            s.setPassword(mShare.password);
            s.setUserInfo(new Answers(mShare.password));
            s.setConfig("StrictHostKeyChecking", "yes"); //$NON-NLS-1$ //$NON-NLS-2$
            s.setConfig("PreferredAuthentications", //$NON-NLS-1$
                    "password,keyboard-interactive"); //$NON-NLS-1$
            s.setDaemonThread(true);
            // Notices a server that went away, so nothing waits for it forever
            s.setServerAliveInterval(TIMEOUT_MS);
            s.setServerAliveCountMax(1);
            s.connect(TIMEOUT_MS);
            return s;
        } catch (JSchException | RuntimeException e) {
            if (s != null) s.disconnect();
            if (keys.mRejected != null) {
                throw new UntrustedCertificateException(keys.mRejected,
                        R.string.remote_error_host_key, e);
            }
            RemoteIOException known = RemoteIOException.from(e);
            if (known != null) throw known;
            if (e instanceof JSchAlgoNegoFailException) {
                throw new RemoteIOException("The server's encryption isn't supported", //$NON-NLS-1$
                        R.string.remote_error_ssh_algorithms, e);
            }
            String msg = String.valueOf(e.getMessage());
            if (msg.startsWith("Auth ")) throw RemoteIOException.login(e); //$NON-NLS-1$
            if (msg.contains("timeout") || msg.contains("timed out")) { //$NON-NLS-1$ //$NON-NLS-2$
                throw new RemoteIOException(msg, R.string.remote_error_not_answering, e);
            }
            throw new IOException(msg, e);
        }
    }

    private Session session() throws IOException {
        synchronized (mConnectLock) {
            Session s;
            synchronized (mIdle) {
                s = mSession;
            }
            if (s != null && s.isConnected()) return s;
            s = connect();
            synchronized (mIdle) {
                if (mClosed) {
                    s.disconnect();
                    throw new IOException("Closed"); //$NON-NLS-1$
                }
                mSession = s;
            }
            return s;
        }
    }

    private ChannelSftp open() throws IOException {
        Session s = session();
        try {
            ChannelSftp c = (ChannelSftp) s.openChannel("sftp"); //$NON-NLS-1$
            c.connect(TIMEOUT_MS);
            c.setBulkRequests(REQUESTS);
            return c;
        } catch (JSchException e) {
            RemoteIOException known = RemoteIOException.from(e);
            throw known != null ? known : new IOException(e.getMessage(), e);
        }
    }

    private ChannelSftp takeIdle() {
        while (true) {
            ChannelSftp c;
            synchronized (mIdle) {
                c = mIdle.pollFirst();
            }
            if (c == null || c.isConnected()) return c;
            c.disconnect();
        }
    }

    private void release(ChannelSftp c) {
        synchronized (mIdle) {
            if (!mClosed && c.isConnected() && mIdle.size() < MAX_IDLE) {
                mIdle.addFirst(c);
                return;
            }
        }
        c.disconnect();
    }

    private static IOException explain(SftpException e) {
        RemoteIOException known = RemoteIOException.from(e);
        if (known != null) return known;
        String msg = String.valueOf(e.getMessage());
        switch (e.id) {
            case ChannelSftp.SSH_FX_PERMISSION_DENIED:
                return RemoteIOException.denied(msg);
            case ChannelSftp.SSH_FX_NO_CONNECTION:
            case ChannelSftp.SSH_FX_CONNECTION_LOST:
                return new RemoteIOException(msg, R.string.remote_error_not_answering, e);
            default:
                return RemoteIOException.refused(msg);
        }
    }

    /** Runs a command; the channel goes back to the pool unless the command keeps it */
    private <T> T call(Op<T> op, boolean keep) throws IOException {
        ChannelSftp c = takeIdle();
        boolean reused = c != null;
        while (true) {
            if (c == null) c = open();
            boolean done = false;
            try {
                T r = op.run(c);
                done = true;
                if (!keep) release(c);
                return r;
            } catch (SftpException e) {
                if (c.isConnected() && e.getCause() == null) {
                    // The server said no; the connection is fine
                    Log.w(TAG, e.id + ": " + e.getMessage()); //$NON-NLS-1$
                    done = true;
                    release(c);
                    throw explain(e);
                }
                if (!reused) throw explain(e);
            } catch (RemoteIOException e) {
                done = true;
                release(c);
                throw e;
            } finally {
                if (!done) c.disconnect();
            }
            // The old connection had dropped: once more on a new one
            reused = false;
            c = null;
        }
    }

    private static String trimEnd(String p) {
        while (p.endsWith("/")) p = p.substring(0, p.length() - 1); //$NON-NLS-1$
        return p;
    }

    private String abs(ChannelSftp c, String path) throws SftpException {
        String base = mShare.path == null ? "" : trimEnd(mShare.path); //$NON-NLS-1$
        if (mShare.path == null || !mShare.path.startsWith("/")) { //$NON-NLS-1$
            String home = trimEnd(c.getHome());
            base = base.isEmpty() ? home : home + "/" + base; //$NON-NLS-1$
        }
        String p = path.isEmpty() ? base : base + "/" + path; //$NON-NLS-1$
        return p.isEmpty() ? "/" : p; //$NON-NLS-1$
    }

    /** JSch takes most paths as patterns; this makes one mean just itself */
    private static String quote(String p) {
        return p.replaceAll("([\\\\*?])", "\\\\$1"); //$NON-NLS-1$ //$NON-NLS-2$
    }

    private static SftpATTRS attrs(ChannelSftp c, String abs) throws SftpException {
        try {
            return c.stat(quote(abs));
        } catch (SftpException e) {
            if (e.id == ChannelSftp.SSH_FX_NO_SUCH_FILE) return null;
            throw e;
        }
    }

    private static Info toInfo(SftpATTRS a, String name) {
        return new Info(name, a.isDir(), Math.max(0, a.getSize()),
                (a.getMTime() & 0xffffffffL) * 1000);
    }

    @Override
    public void test() throws IOException {
        call(c -> {
            SftpATTRS a = attrs(c, abs(c, "")); //$NON-NLS-1$
            if (a == null || !a.isDir()) throw RemoteIOException.noFolder(mShare.path);
            return null;
        }, false);
    }

    @Override
    public Info stat(String path) throws IOException {
        return call(c -> {
            SftpATTRS a = attrs(c, abs(c, path));
            return a == null ? null : toInfo(a, null);
        }, false);
    }

    private static List<ChannelSftp.LsEntry> entries(ChannelSftp c, String abs)
            throws SftpException {
        final List<ChannelSftp.LsEntry> out = new ArrayList<ChannelSftp.LsEntry>();
        c.ls(quote(abs), e -> {
            String name = e.getFilename();
            if (!name.equals(".") && !name.equals("..") && !name.isEmpty() //$NON-NLS-1$ //$NON-NLS-2$
                    && name.indexOf('/') < 0) {
                out.add(e);
            }
            return ChannelSftp.LsEntrySelector.CONTINUE;
        });
        return out;
    }

    @Override
    public List<Info> list(String path) throws IOException {
        return call(c -> {
            String abs = abs(c, path);
            List<Info> out = new ArrayList<Info>();
            for (ChannelSftp.LsEntry e : entries(c, abs)) {
                SftpATTRS a = e.getAttrs();
                if (a.isLink()) {
                    // What it points to; a broken link stays as it is
                    SftpATTRS target = null;
                    try {
                        target = attrs(c, abs + "/" + e.getFilename()); //$NON-NLS-1$
                    } catch (SftpException x) {
                        if (!c.isConnected()) throw x;
                    }
                    if (target != null) a = target;
                }
                out.add(toInfo(a, e.getFilename()));
            }
            return out;
        }, false);
    }

    @Override
    public void mkdir(String path) throws IOException {
        call(c -> {
            // Not a pattern here
            c.mkdir(abs(c, path));
            return null;
        }, false);
    }

    @Override
    public void create(String path) throws IOException {
        if (stat(path) != null) throw RemoteIOException.exists(path);
        openOutput(path).close();
    }

    private static void deleteDir(ChannelSftp c, String abs) throws SftpException {
        for (ChannelSftp.LsEntry e : entries(c, abs)) {
            String child = abs + "/" + e.getFilename(); //$NON-NLS-1$
            // A link to a folder isn't one here, so only the link goes
            if (e.getAttrs().isDir()) {
                deleteDir(c, child);
            } else {
                c.rm(quote(child));
            }
        }
        c.rmdir(quote(abs));
    }

    @Override
    public void delete(String path, boolean directory) throws IOException {
        call(c -> {
            String abs = abs(c, path);
            if (c.lstat(quote(abs)).isDir()) {
                deleteDir(c, abs);
            } else {
                c.rm(quote(abs));
            }
            return null;
        }, false);
    }

    @Override
    public void rename(String from, String to, boolean directory) throws IOException {
        call(c -> {
            if (!from.equalsIgnoreCase(to) && attrs(c, abs(c, to)) != null) {
                throw RemoteIOException.exists(to);
            }
            c.rename(quote(abs(c, from)), quote(abs(c, to)));
            return null;
        }, false);
    }

    private InputStream openAt(String path, final long pos) throws IOException {
        final ChannelSftp[] used = new ChannelSftp[1];
        InputStream in = call(c -> {
            InputStream s = c.get(quote(abs(c, path)), (SftpProgressMonitor) null, pos);
            used[0] = c;
            return s;
        }, true);
        final ChannelSftp c = used[0];
        return new FilterInputStream(in) {
            private boolean mClosed;

            @Override
            public boolean markSupported() {
                return false;
            }

            @Override
            public void close() throws IOException {
                if (mClosed) return;
                mClosed = true;
                try {
                    in.close();
                } catch (IOException | RuntimeException e) {
                    c.disconnect();
                    return;
                }
                release(c);
            }
        };
    }

    @Override
    public Reader openReader(String path, long size) throws IOException {
        return new StreamReader(pos -> openAt(path, pos), size);
    }

    @Override
    public InputStream openInput(String path, long size) throws IOException {
        return openAt(path, 0);
    }

    @Override
    public OutputStream openOutput(String path) throws IOException {
        final ChannelSftp[] used = new ChannelSftp[1];
        OutputStream out = call(c -> {
            OutputStream s = c.put(quote(abs(c, path)), ChannelSftp.OVERWRITE);
            used[0] = c;
            return s;
        }, true);
        final ChannelSftp c = used[0];
        return new FilterOutputStream(out) {
            private boolean mClosed;

            @Override
            public void write(byte[] b, int off, int len) throws IOException {
                try {
                    out.write(b, off, len);
                } catch (IOException e) {
                    throw explainWrite(e);
                }
            }

            @Override
            public void close() throws IOException {
                if (mClosed) return;
                mClosed = true;
                try {
                    // Waits until the server has confirmed every part
                    out.close();
                } catch (IOException e) {
                    c.disconnect();
                    throw explainWrite(e);
                }
                release(c);
            }
        };
    }

    private static IOException explainWrite(IOException e) {
        for (Throwable t = e; t != null && t != t.getCause(); t = t.getCause()) {
            if (t instanceof SftpException) return explain((SftpException) t);
        }
        return e;
    }

    @Override
    public long[] space() throws IOException {
        return call(c -> {
            try {
                SftpStatVFS v = c.statVFS(quote(abs(c, ""))); //$NON-NLS-1$
                // In KB
                return new long[] {v.getSize() * 1024, v.getAvailForNonRoot() * 1024};
            } catch (SftpException e) {
                // An OpenSSH addition; other servers don't say
                if (!c.isConnected()) throw e;
                return null;
            }
        }, false);
    }

    @Override
    public void close() {
        final Session s;
        synchronized (mIdle) {
            mClosed = true;
            mIdle.clear();
            s = mSession;
            mSession = null;
        }
        if (s == null) return;
        new Thread("SftpClose") { //$NON-NLS-1$
            @Override
            public void run() {
                s.disconnect();
            }
        }.start();
    }
}
