package com.cyanogenmod.filemanager.archive;

import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;

/**
 * Decrypts zip's old encryption, for archives made with it. It's weak, so CM Files only
 * reads it; its own archives use ZipAes.
 */
class ZipCryptoInputStream extends InputStream {

    private static final int HEADER = 12;
    private static final int[] TABLE = new int[256];

    static {
        for (int i = 0; i < 256; i++) {
            int c = i;
            for (int k = 0; k < 8; k++) c = (c & 1) != 0 ? (c >>> 1) ^ 0xEDB88320 : c >>> 1;
            TABLE[i] = c;
        }
    }

    private final InputStream mIn;
    private int mKey0 = 0x12345678;
    private int mKey1 = 0x23456789;
    private int mKey2 = 0x34567890;

    /** @param check What the header's last byte has to be if the password is right */
    ZipCryptoInputStream(InputStream in, byte[] password, int check) throws IOException {
        mIn = in;
        for (byte b : password) update(b);
        int last = 0;
        for (int i = 0; i < HEADER; i++) {
            last = read();
            if (last < 0) throw new EOFException();
        }
        if (last != (check & 0xff)) throw new ArchivePasswordException(true);
    }

    private static int crc(int crc, int b) {
        return (crc >>> 8) ^ TABLE[(crc ^ b) & 0xff];
    }

    private void update(int b) {
        mKey0 = crc(mKey0, b);
        mKey1 = (mKey1 + (mKey0 & 0xff)) * 134775813 + 1;
        mKey2 = crc(mKey2, mKey1 >>> 24);
    }

    private int decrypt(int c) {
        int t = (mKey2 | 2) & 0xffff;
        int p = (c ^ ((t * (t ^ 1)) >>> 8)) & 0xff;
        update(p);
        return p;
    }

    @Override
    public int read() throws IOException {
        int c = mIn.read();
        return c < 0 ? -1 : decrypt(c);
    }

    @Override
    public int read(byte[] b, int off, int len) throws IOException {
        int n = mIn.read(b, off, len);
        for (int i = 0; i < n; i++) b[off + i] = (byte) decrypt(b[off + i]);
        return n;
    }

    @Override
    public void close() throws IOException {
        mIn.close();
    }
}
