package com.cyanogenmod.filemanager.ftpserver;

import java.io.File;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.HashSet;
import java.util.Set;

/**
 * A small FTP server for one folder and one login, so a computer on the same network can
 * reach the phone's files. Each client gets a thread (FtpSession).
 */
class FtpServer {

    /** Told about what happens, from the server's threads */
    interface Listener {
        /** How many clients are connected now */
        void onClients(int count);

        /** A file or folder appeared, changed or went away */
        void onChanged(File file);

        /** It stopped by itself */
        void onFailed(IOException e);
    }

    private static final int MAX_CLIENTS = 10;

    final File root;
    final String user;
    final String password;
    final boolean readOnly;
    final Listener listener;

    private final int mPort;
    private ServerSocket mSocket;
    private volatile boolean mStopped;
    private final Set<FtpSession> mSessions = new HashSet<FtpSession>();

    FtpServer(File root, int port, String user, String password, boolean readOnly,
            Listener listener) throws IOException {
        this.root = root.getCanonicalFile();
        this.mPort = port;
        this.user = user;
        this.password = password;
        this.readOnly = readOnly;
        this.listener = listener;
    }

    /** Opens the port and starts answering */
    void start() throws IOException {
        mSocket = new ServerSocket();
        mSocket.setReuseAddress(true);
        mSocket.bind(new InetSocketAddress((InetAddress) null, mPort));
        new Thread("FtpServer") { //$NON-NLS-1$
            @Override
            public void run() {
                accept();
            }
        }.start();
    }

    private void accept() {
        while (!mStopped) {
            try {
                Socket s = mSocket.accept();
                if (!FtpAddresses.isLocalNetwork(s.getLocalAddress())) {
                    // Not over mobile data, where anyone could be calling
                    s.close();
                    continue;
                }
                FtpSession session = new FtpSession(this, s);
                boolean full;
                int count;
                synchronized (mSessions) {
                    full = mSessions.size() >= MAX_CLIENTS;
                    if (!full) mSessions.add(session);
                    count = mSessions.size();
                }
                if (full) {
                    s.close();
                    continue;
                }
                listener.onClients(count);
                session.start();
            } catch (IOException e) {
                if (!mStopped) {
                    stop();
                    listener.onFailed(e);
                }
                return;
            }
        }
    }

    void onSessionEnded(FtpSession session) {
        int count;
        synchronized (mSessions) {
            mSessions.remove(session);
            count = mSessions.size();
        }
        if (!mStopped) listener.onClients(count);
    }

    /** Hangs up on everyone and closes the port */
    void stop() {
        mStopped = true;
        try {
            if (mSocket != null) mSocket.close();
        } catch (IOException e) {
            // Closed anyway
        }
        synchronized (mSessions) {
            for (FtpSession s : mSessions) s.hangUp();
        }
    }
}
