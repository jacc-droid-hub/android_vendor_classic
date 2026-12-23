package com.cyanogenmod.filemanager.console.remote;

import com.cyanogenmod.filemanager.R;
import com.hierynomus.mssmb2.SMBApiException;
import com.hierynomus.mserref.NtStatus;

import java.io.IOException;
import java.net.ConnectException;
import java.net.NoRouteToHostException;
import java.net.SocketTimeoutException;
import java.net.UnknownHostException;
import java.util.concurrent.TimeoutException;

/**
 * A network share failure with a plain message for the user. ExceptionUtil looks for one
 * in the cause chain and shows its message instead of "The operation failed".
 */
public class RemoteIOException extends IOException {

    private final int mMessageResId;

    public RemoteIOException(String message, int messageResId, Throwable cause) {
        super(message, cause);
        mMessageResId = messageResId;
    }

    public int getMessageResId() {
        return mMessageResId;
    }

    /** Whether the failure means the server didn't answer in time */
    public boolean isTimeout() {
        return mMessageResId == R.string.remote_error_not_answering;
    }

    static RemoteIOException login(Throwable cause) {
        return new RemoteIOException("Wrong user name or password", //$NON-NLS-1$
                R.string.remote_error_login, cause);
    }

    static RemoteIOException denied(String detail) {
        return new RemoteIOException("The server denied access: " + detail, //$NON-NLS-1$
                R.string.remote_error_denied, null);
    }

    static RemoteIOException refused(String detail) {
        return new RemoteIOException("The server refused: " + detail, //$NON-NLS-1$
                R.string.remote_error_refused, null);
    }

    static RemoteIOException noFolder(String detail) {
        return new RemoteIOException("The folder isn't on the server: " + detail, //$NON-NLS-1$
                R.string.remote_error_no_folder, null);
    }

    static RemoteIOException exists(String path) {
        return new RemoteIOException("Something is already there: " + path, //$NON-NLS-1$
                R.string.remote_error_exists, null);
    }

    static RemoteIOException full(String detail) {
        return new RemoteIOException("No space left on the server: " + detail, //$NON-NLS-1$
                R.string.remote_error_full, null);
    }

    /** Whether a Windows share says there's nothing at the path */
    static boolean isMissing(SMBApiException e) {
        NtStatus st = e.getStatus();
        return st == NtStatus.STATUS_OBJECT_NAME_NOT_FOUND
                || st == NtStatus.STATUS_OBJECT_PATH_NOT_FOUND
                || st == NtStatus.STATUS_NO_SUCH_FILE;
    }

    /** Classifies any failure; returns null when there's nothing more useful to say */
    public static RemoteIOException from(Throwable e) {
        for (Throwable t = e; t != null; t = t.getCause()) {
            if (t instanceof RemoteIOException) {
                return (RemoteIOException) t;
            }
            if (t instanceof SMBApiException) {
                NtStatus st = ((SMBApiException) t).getStatus();
                if (st == NtStatus.STATUS_LOGON_FAILURE) {
                    return new RemoteIOException("Wrong user name or password", //$NON-NLS-1$
                            R.string.remote_error_login, e);
                } else if (st == NtStatus.STATUS_BAD_NETWORK_NAME) {
                    return new RemoteIOException("No such share on the server", //$NON-NLS-1$
                            R.string.remote_error_no_share, e);
                } else if (st == NtStatus.STATUS_ACCESS_DENIED) {
                    return new RemoteIOException("The server denied access", //$NON-NLS-1$
                            R.string.remote_error_denied, e);
                } else if (st == NtStatus.STATUS_OBJECT_NAME_COLLISION) {
                    return new RemoteIOException("Something is already there", //$NON-NLS-1$
                            R.string.remote_error_exists, e);
                }
                return null;
            }
            if (t instanceof TimeoutException || t instanceof SocketTimeoutException) {
                return new RemoteIOException("The server isn't answering", //$NON-NLS-1$
                        R.string.remote_error_not_answering, e);
            }
            if (t instanceof ConnectException || t instanceof NoRouteToHostException
                    || t instanceof UnknownHostException) {
                return new RemoteIOException("Can't reach the server", //$NON-NLS-1$
                        R.string.remote_error_unreachable, e);
            }
            if (t.getCause() == t) break;
        }
        return null;
    }
}
