package com.cyanogenmod.filemanager.archive;

import java.io.EOFException;
import java.io.FilterOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Arrays;

import javax.crypto.Cipher;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * The WinZip AES encryption of zip files, as 7-Zip, WinZip and others read and write it: the
 * data is a salt, two bytes to check the password, the file encrypted with AES in counter
 * mode, and a 10 byte HMAC-SHA1 of that.
 */
final class ZipAes {

    /** The compression method that says a file is encrypted this way */
    static final int METHOD = 99;
    /** The extra field with the real method */
    static final int EXTRA_ID = 0x9901;

    static final int STRENGTH_256 = 3;

    private static final int ITERATIONS = 1000;
    private static final int CHECK_LENGTH = 2;
    private static final int MAC_LENGTH = 10;
    private static final int BLOCK = 16;

    private ZipAes() {
    }

    static int saltLength(int strength) throws IOException {
        if (strength < 1 || strength > 3) throw new IOException("Unknown AES strength"); //$NON-NLS-1$
        return 4 + 4 * strength;
    }

    static int overhead(int strength) throws IOException {
        return saltLength(strength) + CHECK_LENGTH + MAC_LENGTH;
    }

    /** The keys for a password and salt, and the counter mode, which Java has the other way round */
    private static final class Engine {
        final byte[] check;
        final Mac mac;
        private final Cipher mCipher;
        private final byte[] mPad = new byte[BLOCK * 1024];
        private int mUsed = mPad.length;
        private long mCounter = 1;

        Engine(char[] password, byte[] salt, int strength) throws IOException {
            int keyLength = 8 + 8 * strength;
            byte[] k = pbkdf2(password, salt, 2 * keyLength + CHECK_LENGTH);
            try {
                mCipher = Cipher.getInstance("AES/ECB/NoPadding"); //$NON-NLS-1$
                mCipher.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(k, 0, keyLength, "AES")); //$NON-NLS-1$
                mac = Mac.getInstance("HmacSHA1"); //$NON-NLS-1$
                mac.init(new SecretKeySpec(k, keyLength, keyLength, "HmacSHA1")); //$NON-NLS-1$
            } catch (GeneralSecurityException e) {
                throw new IOException(e.getMessage(), e);
            }
            check = Arrays.copyOfRange(k, 2 * keyLength, k.length);
        }

        private static byte[] pbkdf2(char[] password, byte[] salt, int length)
                throws IOException {
            try {
                byte[] p = new String(password).getBytes(StandardCharsets.UTF_8);
                Mac mac = Mac.getInstance("HmacSHA1"); //$NON-NLS-1$
                mac.init(new SecretKeySpec(p, "HmacSHA1")); //$NON-NLS-1$
                byte[] out = new byte[length];
                for (int pos = 0, block = 1; pos < length; block++) {
                    mac.update(salt);
                    byte[] u = mac.doFinal(new byte[] {(byte) (block >> 24),
                            (byte) (block >> 16), (byte) (block >> 8), (byte) block});
                    byte[] t = u.clone();
                    for (int i = 1; i < ITERATIONS; i++) {
                        u = mac.doFinal(u);
                        for (int j = 0; j < t.length; j++) t[j] ^= u[j];
                    }
                    int n = Math.min(t.length, length - pos);
                    System.arraycopy(t, 0, out, pos, n);
                    pos += n;
                }
                return out;
            } catch (GeneralSecurityException e) {
                throw new IOException(e.getMessage(), e);
            }
        }

        /** Encrypts or decrypts, which is the same thing */
        void apply(byte[] b, int off, int len) throws IOException {
            while (len > 0) {
                if (mUsed == mPad.length) {
                    byte[] counters = new byte[mPad.length];
                    for (int i = 0; i < counters.length; i += BLOCK, mCounter++) {
                        for (int j = 0; j < 8; j++) {
                            counters[i + j] = (byte) (mCounter >>> (8 * j));
                        }
                    }
                    try {
                        mCipher.doFinal(counters, 0, counters.length, mPad, 0);
                    } catch (GeneralSecurityException e) {
                        throw new IOException(e.getMessage(), e);
                    }
                    mUsed = 0;
                }
                int n = Math.min(len, mPad.length - mUsed);
                for (int i = 0; i < n; i++) b[off + i] ^= mPad[mUsed + i];
                mUsed += n;
                off += n;
                len -= n;
            }
        }
    }

    private static void readFully(InputStream in, byte[] b) throws IOException {
        int pos = 0;
        while (pos < b.length) {
            int n = in.read(b, pos, b.length - pos);
            if (n < 0) throw new EOFException();
            pos += n;
        }
    }

    /** Decrypts the raw data of an entry; reading to the end checks it's intact */
    static InputStream decrypt(final InputStream raw, long rawLength, int strength,
            char[] password) throws IOException {
        byte[] salt = new byte[saltLength(strength)];
        byte[] check = new byte[CHECK_LENGTH];
        readFully(raw, salt);
        readFully(raw, check);
        final Engine e = new Engine(password, salt, strength);
        if (!MessageDigest.isEqual(check, e.check)) throw new ArchivePasswordException(true);
        final long length = rawLength - overhead(strength);
        if (length < 0) throw new EOFException();
        return new InputStream() {
            private long mLeft = length;
            private boolean mChecked;

            @Override
            public int read() throws IOException {
                byte[] one = new byte[1];
                return read(one, 0, 1) < 0 ? -1 : one[0] & 0xff;
            }

            @Override
            public int read(byte[] b, int off, int len) throws IOException {
                if (len == 0) return 0;
                if (mLeft == 0) {
                    if (!mChecked) {
                        mChecked = true;
                        byte[] mac = new byte[MAC_LENGTH];
                        readFully(raw, mac);
                        if (!MessageDigest.isEqual(mac,
                                Arrays.copyOf(e.mac.doFinal(), MAC_LENGTH))) {
                            throw new IOException("Damaged: the check code is wrong"); //$NON-NLS-1$
                        }
                    }
                    return -1;
                }
                int n = raw.read(b, off, (int) Math.min(len, mLeft));
                if (n < 0) throw new EOFException();
                mLeft -= n;
                e.mac.update(b, off, n);
                e.apply(b, off, n);
                return n;
            }

            @Override
            public void close() throws IOException {
                raw.close();
            }
        };
    }

    /** Encrypts what's written to it; close() ends the entry and leaves the file open */
    static OutputStream encrypt(final OutputStream raw, char[] password) throws IOException {
        byte[] salt = new byte[saltLength(STRENGTH_256)];
        new SecureRandom().nextBytes(salt);
        final Engine e = new Engine(password, salt, STRENGTH_256);
        raw.write(salt);
        raw.write(e.check);
        return new FilterOutputStream(raw) {
            private boolean mClosed;

            @Override
            public void write(int b) throws IOException {
                write(new byte[] {(byte) b}, 0, 1);
            }

            @Override
            public void write(byte[] b, int off, int len) throws IOException {
                byte[] c = Arrays.copyOfRange(b, off, off + len);
                e.apply(c, 0, len);
                e.mac.update(c, 0, len);
                raw.write(c, 0, len);
            }

            @Override
            public void close() throws IOException {
                if (mClosed) return;
                mClosed = true;
                raw.write(e.mac.doFinal(), 0, MAC_LENGTH);
            }
        };
    }
}
