package com.cyanogenmod.filemanager.console.remote;

import com.hierynomus.security.AEADBlockCipher;
import com.hierynomus.security.Cipher;
import com.hierynomus.security.DerivationFunction;
import com.hierynomus.security.Mac;
import com.hierynomus.security.MessageDigest;
import com.hierynomus.security.SecurityException;
import com.hierynomus.security.SecurityProvider;
import com.hierynomus.security.bc.BCSecurityProvider;
import com.hierynomus.security.jce.JceSecurityProvider;

import java.io.ByteArrayOutputStream;
import java.security.GeneralSecurityException;
import java.util.Arrays;

import javax.crypto.spec.SecretKeySpec;

/**
 * smbj's BouncyCastle provider, with what Android's cut-down BouncyCastle lacks: MD4 (for
 * NTLM logins), AES-CMAC (SMB 3 signing) and the SP 800-108 key derivation (SMB 3 keys,
 * from smbj's own JCE version on HMAC-SHA256).
 */
public class SmbSecurityProvider implements SecurityProvider {

    private final BCSecurityProvider mBc = new BCSecurityProvider();
    private final JceSecurityProvider mJce = new JceSecurityProvider();

    @Override
    public MessageDigest getDigest(String name) throws SecurityException {
        if ("MD4".equalsIgnoreCase(name)) return new Md4(); //$NON-NLS-1$
        return mBc.getDigest(name);
    }

    @Override
    public Mac getMac(String name) throws SecurityException {
        if ("AESCMAC".equalsIgnoreCase(name)) return new AesCmac(); //$NON-NLS-1$
        return mBc.getMac(name);
    }

    @Override
    public Cipher getCipher(String name) throws SecurityException {
        return mBc.getCipher(name);
    }

    @Override
    public AEADBlockCipher getAEADBlockCipher(String name) throws SecurityException {
        return mBc.getAEADBlockCipher(name);
    }

    @Override
    public DerivationFunction getDerivationFunction(String name) throws SecurityException {
        return mJce.getDerivationFunction(name);
    }

    /** MD4 (RFC 1320) */
    static final class Md4 implements MessageDigest {
        private final ByteArrayOutputStream mData = new ByteArrayOutputStream();

        @Override
        public void update(byte[] bytes) {
            mData.write(bytes, 0, bytes.length);
        }

        @Override
        public void reset() {
            mData.reset();
        }

        @Override
        public int getDigestLength() {
            return 16;
        }

        private static int rotl(int x, int s) {
            return (x << s) | (x >>> (32 - s));
        }

        @Override
        public byte[] digest() {
            byte[] msg = mData.toByteArray();
            mData.reset();
            long bits = (long) msg.length * 8;
            int padded = ((msg.length + 8) / 64 + 1) * 64;
            byte[] m = Arrays.copyOf(msg, padded);
            m[msg.length] = (byte) 0x80;
            for (int i = 0; i < 8; i++) m[padded - 8 + i] = (byte) (bits >>> (8 * i));

            int a = 0x67452301, b = 0xefcdab89, c = 0x98badcfe, d = 0x10325476;
            int[] x = new int[16];
            for (int off = 0; off < padded; off += 64) {
                for (int i = 0; i < 16; i++) {
                    int p = off + i * 4;
                    x[i] = (m[p] & 0xff) | (m[p + 1] & 0xff) << 8
                            | (m[p + 2] & 0xff) << 16 | (m[p + 3] & 0xff) << 24;
                }
                int aa = a, bb = b, cc = c, dd = d;
                int[] r1 = {3, 7, 11, 19};
                for (int i = 0; i < 16; i++) {
                    int t = a + ((b & c) | (~b & d)) + x[i];
                    a = d; d = c; c = b; b = rotl(t, r1[i % 4]);
                }
                int[] r2 = {3, 5, 9, 13};
                int[] o2 = {0, 4, 8, 12, 1, 5, 9, 13, 2, 6, 10, 14, 3, 7, 11, 15};
                for (int i = 0; i < 16; i++) {
                    int t = a + ((b & c) | (b & d) | (c & d)) + x[o2[i]] + 0x5a827999;
                    a = d; d = c; c = b; b = rotl(t, r2[i % 4]);
                }
                int[] r3 = {3, 9, 11, 15};
                int[] o3 = {0, 8, 4, 12, 2, 10, 6, 14, 1, 9, 5, 13, 3, 11, 7, 15};
                for (int i = 0; i < 16; i++) {
                    int t = a + (b ^ c ^ d) + x[o3[i]] + 0x6ed9eba1;
                    a = d; d = c; c = b; b = rotl(t, r3[i % 4]);
                }
                a += aa; b += bb; c += cc; d += dd;
            }
            byte[] out = new byte[16];
            int[] h = {a, b, c, d};
            for (int i = 0; i < 4; i++) {
                for (int j = 0; j < 4; j++) out[i * 4 + j] = (byte) (h[i] >>> (8 * j));
            }
            return out;
        }
    }

    /** AES-CMAC (RFC 4493) */
    static final class AesCmac implements Mac {
        private javax.crypto.Cipher mAes;
        private byte[] mK1, mK2;
        private final ByteArrayOutputStream mData = new ByteArrayOutputStream();

        private static byte[] dbl(byte[] in) {
            byte[] out = new byte[16];
            int carry = 0;
            for (int i = 15; i >= 0; i--) {
                int v = (in[i] & 0xff) << 1 | carry;
                out[i] = (byte) v;
                carry = (v >> 8) & 1;
            }
            if ((in[0] & 0x80) != 0) out[15] ^= (byte) 0x87;
            return out;
        }

        @Override
        public void init(byte[] key) throws SecurityException {
            try {
                mAes = javax.crypto.Cipher.getInstance("AES/ECB/NoPadding"); //$NON-NLS-1$
                mAes.init(javax.crypto.Cipher.ENCRYPT_MODE, new SecretKeySpec(key, "AES")); //$NON-NLS-1$
                byte[] l = mAes.doFinal(new byte[16]);
                mK1 = dbl(l);
                mK2 = dbl(mK1);
            } catch (GeneralSecurityException e) {
                throw new SecurityException(e);
            }
            mData.reset();
        }

        @Override
        public void update(byte b) {
            mData.write(b);
        }

        @Override
        public void update(byte[] bytes) {
            mData.write(bytes, 0, bytes.length);
        }

        @Override
        public void update(byte[] bytes, int off, int len) {
            mData.write(bytes, off, len);
        }

        @Override
        public void reset() {
            mData.reset();
        }

        @Override
        public byte[] doFinal() {
            byte[] m = mData.toByteArray();
            mData.reset();
            int n = (m.length + 15) / 16;
            boolean complete = n > 0 && m.length % 16 == 0;
            if (n == 0) n = 1;
            byte[] last = new byte[16];
            int lastOff = (n - 1) * 16;
            if (complete) {
                for (int i = 0; i < 16; i++) last[i] = (byte) (m[lastOff + i] ^ mK1[i]);
            } else {
                int rem = m.length - lastOff;
                System.arraycopy(m, lastOff, last, 0, rem);
                last[rem] = (byte) 0x80;
                for (int i = 0; i < 16; i++) last[i] ^= mK2[i];
            }
            try {
                byte[] x = new byte[16];
                byte[] y = new byte[16];
                for (int blk = 0; blk < n - 1; blk++) {
                    for (int i = 0; i < 16; i++) y[i] = (byte) (x[i] ^ m[blk * 16 + i]);
                    x = mAes.doFinal(y);
                }
                for (int i = 0; i < 16; i++) y[i] = (byte) (x[i] ^ last[i]);
                return mAes.doFinal(y);
            } catch (GeneralSecurityException e) {
                throw new IllegalStateException(e);
            }
        }
    }
}
