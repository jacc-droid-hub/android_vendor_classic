package com.cyanogenmod.filemanager.archive;

import java.io.IOException;

/** The archive needs a password, or the one given is wrong. */
public class ArchivePasswordException extends IOException {

    private final boolean mWrong;

    ArchivePasswordException(boolean wrong) {
        super(wrong ? "Wrong password" : "Password needed"); //$NON-NLS-1$ //$NON-NLS-2$
        mWrong = wrong;
    }

    /** Whether a password was given and didn't work */
    public boolean isWrong() {
        return mWrong;
    }
}
