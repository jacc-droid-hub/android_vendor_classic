package com.cyanogenmod.filemanager.ftpserver;

import android.util.Log;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.RandomAccessFile;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.text.ParseException;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.TimeZone;

/**
 * One FTP client: reads its commands and answers them. Paths are as the client sees them,
 * with the shared folder as "/"; nothing outside it can be reached, through links either.
 * Files go over connections the client opens (passive mode). The server never connects out:
 * active mode lets a client point a server at other machines.
 */
class FtpSession extends Thread {

    private static final String TAG = "FtpSession"; //$NON-NLS-1$

    private static final int IDLE_TIMEOUT_MS = 10 * 60 * 1000;
    private static final int DATA_TIMEOUT_MS = 30 * 1000;
    private static final int MAX_LINE = 8192;
    private static final int MAX_TRIES = 3;

    private final FtpServer mServer;
    private final Socket mControl;
    private InputStream mIn;
    private OutputStream mOut;

    private boolean mUserOk;
    private boolean mLoggedIn;
    private int mTries;

    private String mCwd = "/"; //$NON-NLS-1$
    private ServerSocket mPassive;
    private volatile Socket mData;
    private long mRestart;
    private File mRenameFrom;

    FtpSession(FtpServer server, Socket control) {
        super("FtpSession"); //$NON-NLS-1$
        mServer = server;
        mControl = control;
    }

    /** Ends it from another thread */
    void hangUp() {
        close(mControl);
        close(mData);
        ServerSocket p = mPassive;
        if (p != null) close(p);
    }

    private static void close(java.io.Closeable c) {
        if (c == null) return;
        try {
            c.close();
        } catch (IOException e) {
            // Done with it anyway
        }
    }

    @Override
    public void run() {
        try {
            mControl.setSoTimeout(IDLE_TIMEOUT_MS);
            mControl.setKeepAlive(true);
            mIn = new BufferedInputStream(mControl.getInputStream());
            mOut = mControl.getOutputStream();
            reply(220, "CM Files"); //$NON-NLS-1$
            String line;
            while ((line = readLine()) != null) {
                int sp = line.indexOf(' ');
                String cmd = (sp < 0 ? line : line.substring(0, sp)).toUpperCase(Locale.ROOT);
                String arg = sp < 0 ? "" : line.substring(sp + 1); //$NON-NLS-1$
                if (!handle(cmd, arg)) break;
            }
        } catch (IOException e) {
            // The client went away
        } catch (RuntimeException e) {
            Log.w(TAG, "Session failed", e); //$NON-NLS-1$
        } finally {
            hangUp();
            mServer.onSessionEnded(this);
        }
    }

    /** A command line, or null when the client is gone */
    private String readLine() throws IOException {
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        int c;
        while ((c = mIn.read()) >= 0) {
            if (c == '\n') {
                String s = new String(b.toByteArray(), StandardCharsets.UTF_8);
                return s.endsWith("\r") ? s.substring(0, s.length() - 1) : s; //$NON-NLS-1$
            }
            // Telnet's interrupt codes, which some clients send before ABOR
            if (c >= 0xf0 && b.size() == 0) continue;
            b.write(c);
            if (b.size() > MAX_LINE) throw new IOException("line too long"); //$NON-NLS-1$
        }
        return null;
    }

    private void send(String text) throws IOException {
        mOut.write((text + "\r\n").getBytes(StandardCharsets.UTF_8)); //$NON-NLS-1$
        mOut.flush();
    }

    private void reply(int code, String text) throws IOException {
        send(code + " " + text); //$NON-NLS-1$
    }

    // ---- Paths

    /** The client's path in full, with . and .. worked out; .. at the top stays there */
    private String resolve(String arg) {
        String p = arg.startsWith("/") ? arg : mCwd + "/" + arg; //$NON-NLS-1$ //$NON-NLS-2$
        java.util.ArrayDeque<String> parts = new java.util.ArrayDeque<String>();
        for (String s : p.split("/")) { //$NON-NLS-1$
            if (s.isEmpty() || s.equals(".")) continue; //$NON-NLS-1$
            if (s.equals("..")) { //$NON-NLS-1$
                parts.pollLast();
            } else {
                parts.addLast(s);
            }
        }
        StringBuilder sb = new StringBuilder();
        for (String s : parts) sb.append('/').append(s);
        return sb.length() == 0 ? "/" : sb.toString(); //$NON-NLS-1$
    }

    /** The file for a client's path; fails if a link leads out of the shared folder */
    private File file(String arg) throws IOException {
        if (arg.indexOf('\0') >= 0) throw new IOException("bad name"); //$NON-NLS-1$
        File f = new File(mServer.root, resolve(arg));
        String real = f.getCanonicalPath();
        String root = mServer.root.getPath();
        if (!real.equals(root) && !root.equals("/") //$NON-NLS-1$
                && !real.startsWith(root + "/")) { //$NON-NLS-1$
            throw new IOException("outside the shared folder"); //$NON-NLS-1$
        }
        return f;
    }

    private boolean isRoot(File f) throws IOException {
        return f.getCanonicalFile().equals(mServer.root);
    }

    // ---- Commands

    /** Returns false to end the session */
    private boolean handle(String cmd, String arg) throws IOException {
        switch (cmd) {
            case "USER": //$NON-NLS-1$
                mLoggedIn = false;
                mUserOk = same(arg, mServer.user);
                // The same answer for a wrong name, so it isn't given away
                reply(331, "Password please"); //$NON-NLS-1$
                return true;
            case "PASS": //$NON-NLS-1$
                return login(arg);
            case "QUIT": //$NON-NLS-1$
                reply(221, "Bye"); //$NON-NLS-1$
                return false;
            case "SYST": //$NON-NLS-1$
                reply(215, "UNIX Type: L8"); //$NON-NLS-1$
                return true;
            case "FEAT": //$NON-NLS-1$
                send("211-Features:\r\n UTF8\r\n SIZE\r\n MDTM\r\n MFMT\r\n REST STREAM\r\n" //$NON-NLS-1$
                        + " EPSV\r\n MLST type*;size*;modify*;\r\n211 End"); //$NON-NLS-1$
                return true;
            case "OPTS": //$NON-NLS-1$
                if (arg.toUpperCase(Locale.ROOT).startsWith("UTF8") //$NON-NLS-1$
                        || arg.toUpperCase(Locale.ROOT).startsWith("MLST")) { //$NON-NLS-1$
                    reply(200, "OK"); //$NON-NLS-1$
                } else {
                    reply(501, "Unknown option"); //$NON-NLS-1$
                }
                return true;
            case "NOOP": //$NON-NLS-1$
                reply(200, "OK"); //$NON-NLS-1$
                return true;
            case "AUTH": //$NON-NLS-1$
                reply(502, "No encryption"); //$NON-NLS-1$
                return true;
            default:
                break;
        }
        if (!mLoggedIn) {
            reply(530, "Log in first"); //$NON-NLS-1$
            return true;
        }
        long restart = mRestart;
        mRestart = 0;
        try {
            command(cmd, arg, restart);
        } catch (Denied e) {
            reply(550, e.getMessage());
        }
        return true;
    }

    /** Something can't be done; the client is told why */
    private static final class Denied extends IOException {
        Denied(String message) {
            super(message);
        }
    }

    private static boolean same(String a, String b) {
        return MessageDigest.isEqual(a.getBytes(StandardCharsets.UTF_8),
                b.getBytes(StandardCharsets.UTF_8));
    }

    private boolean login(String password) throws IOException {
        if (mUserOk && same(password, mServer.password)) {
            mLoggedIn = true;
            reply(230, "Logged in"); //$NON-NLS-1$
            return true;
        }
        // Slows down guessing
        try {
            sleep(1500);
        } catch (InterruptedException e) {
            return false;
        }
        reply(530, "Wrong user name or password"); //$NON-NLS-1$
        return ++mTries < MAX_TRIES;
    }

    private File existing(String arg) throws IOException {
        File f;
        try {
            f = file(arg);
        } catch (IOException e) {
            throw new Denied(e.getMessage());
        }
        if (!f.exists()) throw new Denied("Not found"); //$NON-NLS-1$
        return f;
    }

    /** A path to change; not allowed when read-only, nor for the shared folder itself */
    private File writable(String arg) throws IOException {
        if (mServer.readOnly) throw new Denied("Read only"); //$NON-NLS-1$
        if (arg.isEmpty()) throw new Denied("No name given"); //$NON-NLS-1$
        try {
            File f = file(arg);
            if (!isRoot(f)) return f;
        } catch (IOException e) {
            throw new Denied(e.getMessage());
        }
        throw new Denied("Not allowed"); //$NON-NLS-1$
    }

    private void command(String cmd, String arg, long restart) throws IOException {
        File f;
        switch (cmd) {
            case "PWD": //$NON-NLS-1$
            case "XPWD": //$NON-NLS-1$
                reply(257, '"' + mCwd.replace("\"", "\"\"") + '"'); //$NON-NLS-1$ //$NON-NLS-2$
                break;
            case "CDUP": //$NON-NLS-1$
            case "XCUP": //$NON-NLS-1$
                arg = ".."; //$NON-NLS-1$
                // fall through
            case "CWD": //$NON-NLS-1$
            case "XCWD": //$NON-NLS-1$
                f = existing(arg);
                if (!f.isDirectory()) throw new Denied("Not a folder"); //$NON-NLS-1$
                if (!f.canRead()) throw new Denied("No access"); //$NON-NLS-1$
                mCwd = resolve(arg);
                reply(250, "OK"); //$NON-NLS-1$
                break;
            case "TYPE": //$NON-NLS-1$
                // Text mode is taken to be binary too: files go over unchanged
                reply(200, "OK"); //$NON-NLS-1$
                break;
            case "MODE": //$NON-NLS-1$
                reply(arg.equalsIgnoreCase("S") ? 200 : 504, "Stream only"); //$NON-NLS-1$ //$NON-NLS-2$
                break;
            case "STRU": //$NON-NLS-1$
                reply(arg.equalsIgnoreCase("F") ? 200 : 504, "File only"); //$NON-NLS-1$ //$NON-NLS-2$
                break;
            case "PASV": //$NON-NLS-1$
                passive(false);
                break;
            case "EPSV": //$NON-NLS-1$
                if (arg.equalsIgnoreCase("ALL")) { //$NON-NLS-1$
                    reply(200, "OK"); //$NON-NLS-1$
                } else {
                    passive(true);
                }
                break;
            case "PORT": //$NON-NLS-1$
            case "EPRT": //$NON-NLS-1$
                reply(502, "Use passive mode"); //$NON-NLS-1$
                break;
            case "ABOR": //$NON-NLS-1$
                closePassive();
                reply(226, "OK"); //$NON-NLS-1$
                break;
            case "ALLO": //$NON-NLS-1$
                reply(202, "Not needed"); //$NON-NLS-1$
                break;
            case "LIST": //$NON-NLS-1$
            case "NLST": //$NON-NLS-1$
                list(cmd, listArgument(arg));
                break;
            case "MLSD": //$NON-NLS-1$
                f = existing(arg);
                if (!f.isDirectory()) {
                    reply(501, "Not a folder"); //$NON-NLS-1$
                    break;
                }
                list(cmd, arg);
                break;
            case "MLST": //$NON-NLS-1$
                f = existing(arg);
                send("250-Listing\r\n " + facts(f) + " " + resolve(arg) //$NON-NLS-1$ //$NON-NLS-2$
                        + "\r\n250 End"); //$NON-NLS-1$
                break;
            case "SIZE": //$NON-NLS-1$
                f = existing(arg);
                if (!f.isFile()) throw new Denied("Not a file"); //$NON-NLS-1$
                reply(213, String.valueOf(f.length()));
                break;
            case "MDTM": //$NON-NLS-1$
                reply(213, time().format(new Date(existing(arg).lastModified())));
                break;
            case "MFMT": //$NON-NLS-1$
                setModified(arg);
                break;
            case "REST": //$NON-NLS-1$
                try {
                    mRestart = Math.max(0, Long.parseLong(arg.trim()));
                    reply(350, "OK"); //$NON-NLS-1$
                } catch (NumberFormatException e) {
                    reply(501, "Not a number"); //$NON-NLS-1$
                }
                break;
            case "RETR": //$NON-NLS-1$
                retrieve(existing(arg), restart);
                break;
            case "STOR": //$NON-NLS-1$
                store(writable(arg), restart);
                break;
            case "APPE": //$NON-NLS-1$
                f = writable(arg);
                store(f, f.length());
                break;
            case "DELE": //$NON-NLS-1$
                f = writable(arg);
                if (f.isDirectory()) throw new Denied("Is a folder"); //$NON-NLS-1$
                if (!f.delete()) throw new Denied("Can't delete it"); //$NON-NLS-1$
                mServer.listener.onChanged(f);
                reply(250, "Deleted"); //$NON-NLS-1$
                break;
            case "RMD": //$NON-NLS-1$
            case "XRMD": //$NON-NLS-1$
                f = writable(arg);
                if (!f.isDirectory()) throw new Denied("Not a folder"); //$NON-NLS-1$
                // Java won't delete a folder that has something in it
                if (!f.delete()) throw new Denied("Can't delete it; is it empty?"); //$NON-NLS-1$
                mServer.listener.onChanged(f);
                reply(250, "Deleted"); //$NON-NLS-1$
                break;
            case "MKD": //$NON-NLS-1$
            case "XMKD": //$NON-NLS-1$
                f = writable(arg);
                if (f.exists()) throw new Denied("Already there"); //$NON-NLS-1$
                if (!f.mkdir()) throw new Denied("Can't create it"); //$NON-NLS-1$
                mServer.listener.onChanged(f);
                reply(257, '"' + resolve(arg).replace("\"", "\"\"") + '"'); //$NON-NLS-1$ //$NON-NLS-2$
                break;
            case "RNFR": //$NON-NLS-1$
                f = writable(arg);
                if (!f.exists()) throw new Denied("Not found"); //$NON-NLS-1$
                mRenameFrom = f;
                reply(350, "To what?"); //$NON-NLS-1$
                break;
            case "RNTO": //$NON-NLS-1$
                File from = mRenameFrom;
                mRenameFrom = null;
                if (from == null) {
                    reply(503, "RNFR first"); //$NON-NLS-1$
                    break;
                }
                f = writable(arg);
                // Changing only upper and lower case finds itself there
                if (f.exists() && !f.getCanonicalPath().equalsIgnoreCase(
                        from.getCanonicalPath())) {
                    throw new Denied("Already there"); //$NON-NLS-1$
                }
                if (!from.renameTo(f)) throw new Denied("Can't rename it"); //$NON-NLS-1$
                mServer.listener.onChanged(from);
                mServer.listener.onChanged(f);
                reply(250, "Renamed"); //$NON-NLS-1$
                break;
            default:
                reply(502, "Not supported"); //$NON-NLS-1$
                break;
        }
    }

    private void setModified(String arg) throws IOException {
        int sp = arg.indexOf(' ');
        if (sp < 0) {
            reply(501, "Time and name please"); //$NON-NLS-1$
            return;
        }
        String when = arg.substring(0, sp);
        File f = writable(arg.substring(sp + 1));
        if (!f.exists()) throw new Denied("Not found"); //$NON-NLS-1$
        try {
            if (!f.setLastModified(time().parse(when).getTime())) {
                throw new Denied("Can't set it"); //$NON-NLS-1$
            }
        } catch (ParseException e) {
            reply(501, "Bad time"); //$NON-NLS-1$
            return;
        }
        reply(213, "Modify=" + when + "; " + resolve(arg.substring(sp + 1))); //$NON-NLS-1$ //$NON-NLS-2$
    }

    // ---- Data connections

    private void closePassive() {
        if (mPassive != null) close(mPassive);
        mPassive = null;
    }

    private void passive(boolean extended) throws IOException {
        closePassive();
        InetAddress local = mControl.getLocalAddress();
        ServerSocket s = new ServerSocket();
        s.bind(new InetSocketAddress(local, 0), 1);
        s.setSoTimeout(DATA_TIMEOUT_MS);
        mPassive = s;
        int port = s.getLocalPort();
        if (extended) {
            reply(229, "Entering extended passive mode (|||" + port + "|)"); //$NON-NLS-1$ //$NON-NLS-2$
        } else if (local instanceof Inet4Address) {
            reply(227, "Entering passive mode (" //$NON-NLS-1$
                    + local.getHostAddress().replace('.', ',') + "," //$NON-NLS-1$
                    + (port >> 8) + "," + (port & 0xff) + ")"); //$NON-NLS-1$ //$NON-NLS-2$
        } else {
            closePassive();
            reply(425, "Use EPSV"); //$NON-NLS-1$
        }
    }

    private interface Transfer {
        void run(Socket data) throws IOException;
    }

    /** Waits for the client's data connection, moves the data and says how it went */
    private void transfer(Transfer t) throws IOException {
        ServerSocket p = mPassive;
        if (p == null) {
            reply(425, "PASV or EPSV first"); //$NON-NLS-1$
            return;
        }
        reply(150, "Go ahead"); //$NON-NLS-1$
        Socket data = null;
        try {
            // Only from the client itself: someone else could be trying the ports
            while (data == null) {
                Socket s = p.accept();
                if (s.getInetAddress().equals(mControl.getInetAddress())) {
                    data = s;
                } else {
                    close(s);
                }
            }
            mData = data;
            data.setSoTimeout(DATA_TIMEOUT_MS);
            t.run(data);
            data.close();
        } catch (Denied e) {
            close(data);
            reply(550, e.getMessage());
            return;
        } catch (IOException e) {
            close(data);
            reply(426, "Transfer stopped"); //$NON-NLS-1$
            return;
        } finally {
            mData = null;
            closePassive();
        }
        reply(226, "Done"); //$NON-NLS-1$
    }

    private void retrieve(File f, long from) throws IOException {
        if (!f.isFile()) throw new Denied("Not a file"); //$NON-NLS-1$
        if (!f.canRead()) throw new Denied("No access"); //$NON-NLS-1$
        transfer(data -> {
            try (FileInputStream in = new FileInputStream(f)) {
                in.getChannel().position(from);
                OutputStream out = data.getOutputStream();
                byte[] b = new byte[64 * 1024];
                int n;
                while ((n = in.read(b)) > 0) out.write(b, 0, n);
                out.flush();
            }
        });
    }

    private void store(File f, long from) throws IOException {
        if (f.isDirectory()) throw new Denied("Is a folder"); //$NON-NLS-1$
        if (mPassive == null) {
            reply(425, "PASV or EPSV first"); //$NON-NLS-1$
            return;
        }
        // Open it before saying go ahead, so a failure is answered straight away
        final RandomAccessFile out;
        try {
            out = new RandomAccessFile(f, "rw"); //$NON-NLS-1$
        } catch (IOException e) {
            throw new Denied("Can't write it"); //$NON-NLS-1$
        }
        try {
            out.setLength(Math.min(from, out.length()));
            out.seek(out.length());
            transfer(data -> {
                InputStream in = data.getInputStream();
                byte[] b = new byte[64 * 1024];
                int n;
                while ((n = in.read(b)) > 0) {
                    try {
                        out.write(b, 0, n);
                    } catch (IOException e) {
                        throw new Denied("Can't write; is the storage full?"); //$NON-NLS-1$
                    }
                }
            });
        } finally {
            close(out);
        }
        mServer.listener.onChanged(f);
    }

    // ---- Listings

    /** LIST's argument without the ls options clients like to add (-a, -la) */
    private static String listArgument(String arg) {
        while (arg.startsWith("-")) { //$NON-NLS-1$
            int sp = arg.indexOf(' ');
            if (sp < 0) return ""; //$NON-NLS-1$
            arg = arg.substring(sp + 1).trim();
        }
        return arg;
    }

    private void list(String cmd, String arg) throws IOException {
        File f = existing(arg);
        File[] files = f.isDirectory() ? f.listFiles() : new File[] {f};
        if (files == null) throw new Denied("No access"); //$NON-NLS-1$
        final StringBuilder sb = new StringBuilder();
        SimpleDateFormat recent = new SimpleDateFormat("MMM dd HH:mm", Locale.US); //$NON-NLS-1$
        SimpleDateFormat old = new SimpleDateFormat("MMM dd  yyyy", Locale.US); //$NON-NLS-1$
        long halfYearAgo = System.currentTimeMillis() - 182L * 24 * 3600 * 1000;
        for (File c : files) {
            // A line break in a name would look like another entry
            if (c.getName().indexOf('\n') >= 0 || c.getName().indexOf('\r') >= 0) continue;
            if (cmd.equals("MLSD")) { //$NON-NLS-1$
                sb.append(facts(c)).append(' ');
            } else if (cmd.equals("LIST")) { //$NON-NLS-1$
                boolean d = c.isDirectory();
                long m = c.lastModified();
                boolean isNew = m > halfYearAgo && m < System.currentTimeMillis() + 86400000L;
                sb.append(d ? "drwxrwx--- 2" : "-rw-rw---- 1") //$NON-NLS-1$ //$NON-NLS-2$
                        .append(String.format(Locale.US, " ftp ftp %13d ", d ? 4096 : c.length())) //$NON-NLS-1$
                        .append((isNew ? recent : old).format(new Date(m))).append(' ');
            }
            sb.append(c.getName()).append("\r\n"); //$NON-NLS-1$
        }
        transfer(data -> {
            OutputStream out = data.getOutputStream();
            out.write(sb.toString().getBytes(StandardCharsets.UTF_8));
            out.flush();
        });
    }

    private static String facts(File f) {
        boolean d = f.isDirectory();
        return "type=" + (d ? "dir" : "file") + ";" //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$
                + (d ? "" : "size=" + f.length() + ";") //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
                + "modify=" + time().format(new Date(f.lastModified())) + ";"; //$NON-NLS-1$ //$NON-NLS-2$
    }

    private static SimpleDateFormat time() {
        SimpleDateFormat f = new SimpleDateFormat("yyyyMMddHHmmss", Locale.US); //$NON-NLS-1$
        f.setTimeZone(TimeZone.getTimeZone("UTC")); //$NON-NLS-1$
        return f;
    }
}
