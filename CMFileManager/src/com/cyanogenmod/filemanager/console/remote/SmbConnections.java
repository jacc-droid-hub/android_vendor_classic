package com.cyanogenmod.filemanager.console.remote;

import android.text.TextUtils;
import android.util.Log;

import com.hierynomus.mserref.NtStatus;
import com.hierynomus.mssmb2.SMBApiException;
import com.hierynomus.smbj.SMBClient;
import com.hierynomus.smbj.SmbConfig;
import com.hierynomus.smbj.auth.AuthenticationContext;
import com.hierynomus.smbj.connection.Connection;
import com.hierynomus.smbj.session.Session;
import com.hierynomus.smbj.share.DiskShare;
import com.hierynomus.smbj.share.Share;

import java.io.IOException;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.TimeUnit;

/**
 * Keeps one logged-in SMB share open per saved share, and opens it again when the
 * connection has dropped (the network changed, the server restarted, the phone slept).
 */
public final class SmbConnections {

    private static final String TAG = "SmbConnections"; //$NON-NLS-1$

    private static final SMBClient CLIENT = new SMBClient(SmbConfig.builder()
            // BouncyCastle, plus MD4 and AES-CMAC that Android's copy of it lacks
            .withSecurityProvider(new SmbSecurityProvider())
            .withTimeout(30, TimeUnit.SECONDS)
            .withSoTimeout(60, TimeUnit.SECONDS)
            .withMultiProtocolNegotiate(true)
            .build());

    private static final Map<String, DiskShare> sOpen = new HashMap<String, DiskShare>();

    private SmbConnections() {
    }

    /** The open share for a saved one, connecting and logging in if needed */
    public static DiskShare get(RemoteShare share) throws IOException {
        synchronized (sOpen) {
            DiskShare ds = sOpen.get(share.id);
            if (ds != null && ds.isConnected()
                    && ds.getTreeConnect().getSession().getConnection().isConnected()) {
                return ds;
            }
            sOpen.remove(share.id);
            ds = open(share);
            sOpen.put(share.id, ds);
            return ds;
        }
    }

    /** Forgets the open share (after an error, or when its settings change) */
    public static void drop(RemoteShare share) {
        DiskShare ds;
        synchronized (sOpen) {
            ds = sOpen.remove(share.id);
        }
        if (ds != null) {
            try {
                ds.getTreeConnect().getSession().getConnection().close(true);
            } catch (Exception e) {
                // Already gone
            }
        }
    }

    /** Connects and logs in to a share, for a saved share or to test new settings */
    public static DiskShare open(RemoteShare share) throws IOException {
        Connection conn = CLIENT.connect(share.host, share.port);
        try {
            AuthenticationContext auth = share.isGuest()
                    ? AuthenticationContext.guest()
                    : new AuthenticationContext(share.user,
                            share.password.toCharArray(),
                            TextUtils.isEmpty(share.domain) ? null : share.domain);
            Session session = conn.authenticate(auth);
            Share s = session.connectShare(share.share);
            if (!(s instanceof DiskShare)) {
                s.close();
                throw new IOException("Not a disk share: " + share.share); //$NON-NLS-1$
            }
            return (DiskShare) s;
        } catch (SMBApiException e) {
            try {
                conn.close(true);
            } catch (Exception ex) {
                // Ignore
            }
            throw toIOException(e);
        } catch (RuntimeException e) {
            try {
                conn.close(true);
            } catch (Exception ex) {
                // Ignore
            }
            throw new IOException(e.getMessage(), e);
        }
    }

    /** An SMB error as an IOException with a plain message */
    public static IOException toIOException(SMBApiException e) {
        NtStatus st = e.getStatus();
        String msg;
        if (st == NtStatus.STATUS_LOGON_FAILURE) {
            msg = "Wrong user name or password"; //$NON-NLS-1$
        } else if (st == NtStatus.STATUS_BAD_NETWORK_NAME) {
            msg = "No such share on the server"; //$NON-NLS-1$
        } else if (st == NtStatus.STATUS_ACCESS_DENIED) {
            msg = "Access denied"; //$NON-NLS-1$
        } else {
            msg = String.valueOf(st);
        }
        Log.w(TAG, msg, e);
        return new IOException(msg, e);
    }
}
