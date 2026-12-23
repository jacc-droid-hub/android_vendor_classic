package com.cyanogenmod.filemanager.console.remote;

import java.io.IOException;
import java.io.InputStream;

/**
 * Reads at any position over protocols that only send a file as a stream (FTP, HTTP):
 * carries on with the open stream while reads follow each other, and asks for a new one
 * from the wanted position when they jump.
 */
class StreamReader implements RemoteBackend.Reader {

    /** Opens the file for reading from a position */
    interface Opener {
        InputStream open(long pos) throws IOException;
    }

    /** Reading on past a gap this small is quicker than asking again */
    private static final int MAX_READ_ON = 256 * 1024;

    private final Opener mOpener;
    private final long mSize;
    private InputStream mIn;
    private long mPos;

    StreamReader(Opener opener, long size) {
        mOpener = opener;
        mSize = size;
    }

    @Override
    public synchronized int read(byte[] b, long pos, int off, int len) throws IOException {
        if (pos >= mSize) return -1;
        if (mIn != null && pos > mPos && pos - mPos <= MAX_READ_ON) {
            byte[] skip = new byte[8192];
            while (mPos < pos) {
                int n = mIn.read(skip, 0, (int) Math.min(skip.length, pos - mPos));
                if (n <= 0) break;
                mPos += n;
            }
        }
        if (mIn == null || mPos != pos) {
            close();
            mIn = mOpener.open(pos);
            mPos = pos;
        }
        int n = mIn.read(b, off, (int) Math.min(len, mSize - pos));
        if (n > 0) mPos += n;
        return n;
    }

    @Override
    public synchronized void close() {
        if (mIn == null) return;
        try {
            mIn.close();
        } catch (IOException e) {
            // Done with it anyway
        }
        mIn = null;
    }
}
