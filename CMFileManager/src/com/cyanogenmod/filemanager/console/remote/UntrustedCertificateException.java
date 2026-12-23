package com.cyanogenmod.filemanager.console.remote;

import com.cyanogenmod.filemanager.R;

/** No authority vouches for the server's certificate (or SSH key), and the user hasn't accepted it. */
public class UntrustedCertificateException extends RemoteIOException {

    private final String mFingerprint;

    UntrustedCertificateException(String fingerprint, Throwable cause) {
        this(fingerprint, R.string.remote_error_certificate, cause);
    }

    UntrustedCertificateException(String fingerprint, int messageResId, Throwable cause) {
        super("The server's identity isn't trusted: " + fingerprint, //$NON-NLS-1$
                messageResId, cause);
        mFingerprint = fingerprint;
    }

    /** Its SHA-256: in hex for a certificate, "SHA256:" and base64 for an SSH key */
    public String getFingerprint() {
        return mFingerprint;
    }
}
