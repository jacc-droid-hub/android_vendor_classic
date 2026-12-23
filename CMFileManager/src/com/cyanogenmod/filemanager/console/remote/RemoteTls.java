package com.cyanogenmod.filemanager.console.remote;

import java.io.IOException;
import java.security.GeneralSecurityException;
import java.security.KeyStore;
import java.security.MessageDigest;
import java.security.cert.Certificate;
import java.security.cert.CertificateException;
import java.security.cert.X509Certificate;
import java.util.Locale;

import javax.net.ssl.HostnameVerifier;
import javax.net.ssl.HttpsURLConnection;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLSession;
import javax.net.ssl.TrustManager;
import javax.net.ssl.TrustManagerFactory;
import javax.net.ssl.X509TrustManager;

/**
 * Checks a server's certificate as Android does, and also accepts the one certificate the
 * user chose to trust for this share.
 */
class RemoteTls implements X509TrustManager, HostnameVerifier {

    private final String mAccepted;
    private final X509TrustManager mSystem;
    private final SSLContext mContext;
    /** The certificate turned down last, for the error message */
    private volatile String mRejected;

    RemoteTls(RemoteShare share) throws IOException {
        mAccepted = share.certificate;
        try {
            TrustManagerFactory f = TrustManagerFactory.getInstance(
                    TrustManagerFactory.getDefaultAlgorithm());
            f.init((KeyStore) null);
            X509TrustManager found = null;
            for (TrustManager t : f.getTrustManagers()) {
                if (t instanceof X509TrustManager) found = (X509TrustManager) t;
            }
            if (found == null) throw new IOException("No trust manager"); //$NON-NLS-1$
            mSystem = found;
            mContext = SSLContext.getInstance("TLS"); //$NON-NLS-1$
            mContext.init(null, new TrustManager[] {this}, null);
        } catch (GeneralSecurityException e) {
            throw new IOException(e.getMessage(), e);
        }
    }

    SSLContext getContext() {
        return mContext;
    }

    private static String fingerprint(Certificate c) throws CertificateException {
        try {
            byte[] d = MessageDigest.getInstance("SHA-256").digest(c.getEncoded()); //$NON-NLS-1$
            StringBuilder sb = new StringBuilder();
            for (byte b : d) sb.append(String.format(Locale.ROOT, "%02X", b & 0xff)); //$NON-NLS-1$
            return sb.toString();
        } catch (GeneralSecurityException e) {
            throw new CertificateException(e);
        }
    }

    @Override
    public void checkServerTrusted(X509Certificate[] chain, String authType)
            throws CertificateException {
        String fp = fingerprint(chain[0]);
        if (fp.equals(mAccepted)) return;
        try {
            mSystem.checkServerTrusted(chain, authType);
        } catch (CertificateException e) {
            mRejected = fp;
            throw e;
        }
    }

    @Override
    public void checkClientTrusted(X509Certificate[] chain, String authType)
            throws CertificateException {
        throw new CertificateException("Not a server"); //$NON-NLS-1$
    }

    @Override
    public X509Certificate[] getAcceptedIssuers() {
        return mSystem.getAcceptedIssuers();
    }

    @Override
    public boolean verify(String host, SSLSession session) {
        String fp;
        try {
            fp = fingerprint(session.getPeerCertificates()[0]);
        } catch (IOException | CertificateException e) {
            return false;
        }
        if (fp.equals(mAccepted)
                || HttpsURLConnection.getDefaultHostnameVerifier().verify(host, session)) {
            return true;
        }
        mRejected = fp;
        return false;
    }

    /** The failure with the certificate named, if that's what caused it */
    IOException explain(IOException e) {
        String fp = mRejected;
        mRejected = null;
        return fp == null ? e : new UntrustedCertificateException(fp, e);
    }
}
