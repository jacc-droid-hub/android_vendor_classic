package com.cyanogenmod.filemanager.console.remote;

import java.io.IOException;
import java.io.InputStream;

/** Reads a remote file from the start to its known size through a Reader. */
class ReaderInputStream extends InputStream {

    private final RemoteBackend.Reader mReader;
    private final long mSize;
    private long mPos;

    ReaderInputStream(RemoteBackend.Reader reader, long size) {
        mReader = reader;
        mSize = size;
    }

    @Override
    public int read() throws IOException {
        byte[] one = new byte[1];
        return read(one, 0, 1) < 0 ? -1 : one[0] & 0xff;
    }

    @Override
    public int read(byte[] b, int off, int len) throws IOException {
        if (len == 0) return 0;
        if (mPos >= mSize) return -1;
        int n = mReader.read(b, mPos, off, (int) Math.min(len, mSize - mPos));
        if (n <= 0) return -1;
        mPos += n;
        return n;
    }

    @Override
    public long skip(long n) {
        long k = Math.max(0, Math.min(n, mSize - mPos));
        mPos += k;
        return k;
    }

    @Override
    public int available() {
        return (int) Math.min(Integer.MAX_VALUE, mSize - mPos);
    }

    @Override
    public void close() {
        mReader.close();
    }
}
