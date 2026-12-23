package com.cyanogenmod.filemanager.archive;

import org.apache.commons.compress.PasswordRequiredException;
import org.apache.commons.compress.archivers.sevenz.SevenZArchiveEntry;
import org.apache.commons.compress.archivers.sevenz.SevenZFile;
import org.apache.commons.compress.archivers.tar.TarArchiveEntry;
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream;
import org.apache.commons.compress.archivers.zip.ZipArchiveEntry;
import org.apache.commons.compress.archivers.zip.ZipExtraField;
import org.apache.commons.compress.archivers.zip.ZipFile;
import org.apache.commons.compress.archivers.zip.ZipMethod;
import org.apache.commons.compress.archivers.zip.ZipShort;
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorInputStream;
import org.apache.commons.compress.compressors.gzip.GzipCompressorInputStream;
import org.apache.commons.compress.compressors.lzma.LZMACompressorInputStream;
import org.apache.commons.compress.compressors.xz.XZCompressorInputStream;
import org.apache.commons.compress.compressors.z.ZCompressorInputStream;

import java.io.BufferedInputStream;
import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.SequenceInputStream;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.zip.CRC32;
import java.util.zip.Inflater;
import java.util.zip.InflaterInputStream;

/** Goes through what's in an archive, whichever kind it is. */
public final class ArchiveReader {

    /** One file or folder in an archive */
    public static final class Entry {
        /** From the top of the archive, with no slash at either end */
        public final String path;
        public final boolean directory;
        /** -1 if the archive doesn't say */
        public final long size;
        /** 0 if the archive doesn't say */
        public final long modified;
        public final boolean encrypted;

        Entry(String path, boolean directory, long size, long modified, boolean encrypted) {
            this.path = path;
            this.directory = directory;
            this.size = size;
            this.modified = modified;
            this.encrypted = encrypted;
        }
    }

    /** Gets the entries one by one */
    public interface Visitor {
        /**
         * @param in The file's contents, to read here and not close; null for folders, and
         *           for files when only listing
         * @return false to stop
         */
        boolean visit(Entry entry, InputStream in) throws IOException;
    }

    /** The extensions of the kinds it reads, longest first */
    private static final String[] TYPES = {
        "tar.lzma", "tar.bz2", "tar.gz", "tar.xz", "tar.z", "tbz2", "tgz", "txz", "tar", //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$ //$NON-NLS-5$ //$NON-NLS-6$ //$NON-NLS-7$ //$NON-NLS-8$ //$NON-NLS-9$
        "zip", "jar", "apk", "7z", "gz", "bz2", "xz", "lzma", "z"}; //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$ //$NON-NLS-5$ //$NON-NLS-6$ //$NON-NLS-7$ //$NON-NLS-8$ //$NON-NLS-9$

    private final File mFile;
    private final String mType;
    private final char[] mPassword;

    /** @param password null if there isn't one, or it isn't known yet */
    public ArchiveReader(File file, char[] password) throws IOException {
        mFile = file;
        mType = typeOf(file.getName());
        mPassword = password;
        if (mType == null) throw new IOException("Not a known archive"); //$NON-NLS-1$
    }

    /** The archive extension a file name ends with, or null */
    public static String typeOf(String name) {
        String n = name.toLowerCase(Locale.ROOT);
        for (String t : TYPES) {
            if (n.length() > t.length() + 1 && n.endsWith("." + t)) return t; //$NON-NLS-1$
        }
        return null;
    }

    /** Whether it's a kind that holds one compressed file, not files and folders */
    public static boolean isSingleFile(String type) {
        return type.equals("gz") || type.equals("bz2") || type.equals("xz") //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
                || type.equals("lzma") || type.equals("z"); //$NON-NLS-1$ //$NON-NLS-2$
    }

    /** The file's name without the archive extension */
    public static String baseName(String name) {
        String t = typeOf(name);
        return t == null ? name : name.substring(0, name.length() - t.length() - 1);
    }

    /**
     * An entry's path made safe to use under a folder. Null for one that's nothing (./), and
     * an error for one that climbs out with "..", which no honest archive has.
     */
    private static String clean(String name) throws IOException {
        StringBuilder sb = new StringBuilder();
        for (String s : name.replace('\\', '/').split("/")) { //$NON-NLS-1$
            if (s.isEmpty() || s.equals(".")) continue; //$NON-NLS-1$
            if (s.equals("..") || s.indexOf('\0') >= 0) { //$NON-NLS-1$
                throw new IOException("Unsafe name in the archive: " + name); //$NON-NLS-1$
            }
            if (sb.length() > 0) sb.append('/');
            sb.append(s);
        }
        return sb.length() == 0 ? null : sb.toString();
    }

    /** Goes through the names only; quick, except for tar files */
    public void list(Visitor v) throws IOException {
        run(v, false);
    }

    /** Goes through the entries with their contents */
    public void read(Visitor v) throws IOException {
        run(v, true);
    }

    private void run(Visitor v, boolean contents) throws IOException {
        try {
            if (mType.equals("zip") || mType.equals("jar") || mType.equals("apk")) { //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
                zip(v, contents);
            } else if (mType.equals("7z")) { //$NON-NLS-1$
                sevenZip(v, contents);
            } else if (isSingleFile(mType)) {
                try (InputStream in = decompress()) {
                    v.visit(new Entry(baseName(mFile.getName()), false, -1,
                            mFile.lastModified(), false), contents ? in : null);
                }
            } else {
                tar(v, contents);
            }
        } catch (PasswordRequiredException e) {
            throw new ArchivePasswordException(false);
        } catch (RuntimeException e) {
            // The library trips over some damaged files
            throw new IOException("Damaged archive", e); //$NON-NLS-1$
        } catch (OutOfMemoryError e) {
            throw new IOException("It needs more memory than there is", e); //$NON-NLS-1$
        }
    }

    // ---- Zip

    private void zip(Visitor v, boolean contents) throws IOException {
        try (ZipFile zip = new ZipFile(mFile)) {
            // In the order they are in the file, so it's read straight through
            List<ZipArchiveEntry> all = Collections.list(zip.getEntriesInPhysicalOrder());
            for (ZipArchiveEntry z : all) {
                String path = clean(z.getName());
                if (path == null || z.isUnixSymlink()) continue;
                boolean encrypted = z.getGeneralPurposeBit().usesEncryption();
                Entry e = new Entry(path, z.isDirectory(), z.getSize(), z.getTime(), encrypted);
                InputStream in = null;
                try {
                    if (contents && !e.directory) {
                        in = encrypted ? decrypted(zip, z) : new CrcInputStream(
                                zip.getInputStream(z), z.getCrc());
                    }
                    if (!v.visit(e, in)) return;
                } finally {
                    if (in != null) in.close();
                }
            }
        }
    }

    private InputStream decrypted(ZipFile zip, ZipArchiveEntry z) throws IOException {
        if (mPassword == null) throw new ArchivePasswordException(false);
        InputStream raw = new BufferedInputStream(zip.getRawInputStream(z), 64 * 1024);
        int method = z.getMethod();
        long crc = z.getCrc();
        InputStream plain;
        if (method == ZipAes.METHOD) {
            ZipExtraField f = z.getExtraField(new ZipShort(ZipAes.EXTRA_ID));
            byte[] d = f == null ? null : f.getCentralDirectoryData();
            if (d == null || d.length < 7) throw new IOException("Damaged archive"); //$NON-NLS-1$
            method = (d[5] & 0xff) | (d[6] & 0xff) << 8;
            // The second version leaves the CRC out
            if ((d[0] & 0xff) == 2) crc = -1;
            plain = ZipAes.decrypt(raw, z.getCompressedSize(), d[4], mPassword);
        } else {
            // The check byte is from the CRC, or from the time if that came after the data
            int check = z.getGeneralPurposeBit().usesDataDescriptor()
                    ? (int) (dosTime(z) >> 8) : (int) (crc >> 24);
            plain = new ZipCryptoInputStream(raw,
                    new String(mPassword).getBytes(StandardCharsets.UTF_8), check);
        }
        InputStream out;
        if (method == ZipMethod.STORED.getCode()) {
            out = plain;
        } else if (method == ZipMethod.DEFLATED.getCode()) {
            // Java's inflater wants a byte more than there is
            final Inflater inflater = new Inflater(true);
            out = new InflaterInputStream(new SequenceInputStream(plain,
                    new ByteArrayInputStream(new byte[1])), inflater, 64 * 1024) {
                @Override
                public void close() throws IOException {
                    super.close();
                    inflater.end();
                }
            };
        } else if (method == ZipMethod.BZIP2.getCode()) {
            out = new BZip2CompressorInputStream(plain);
        } else {
            throw new IOException("Unsupported compression method " + method); //$NON-NLS-1$
        }
        // With the old encryption 1 wrong password in 256 gets this far
        return new CrcInputStream(new DrainingInputStream(out, plain), crc);
    }

    private static long dosTime(ZipArchiveEntry z) {
        java.util.Calendar c = java.util.Calendar.getInstance();
        c.setTimeInMillis(z.getTime());
        return c.get(java.util.Calendar.HOUR_OF_DAY) << 11
                | c.get(java.util.Calendar.MINUTE) << 5 | c.get(java.util.Calendar.SECOND) >> 1;
    }

    /** At the end also reads the encrypted data to its end, where its check code is */
    private static final class DrainingInputStream extends java.io.FilterInputStream {
        private final InputStream mInner;

        DrainingInputStream(InputStream in, InputStream inner) {
            super(in);
            mInner = inner;
        }

        @Override
        public int read() throws IOException {
            byte[] one = new byte[1];
            return read(one, 0, 1) < 0 ? -1 : one[0] & 0xff;
        }

        @Override
        public int read(byte[] b, int off, int len) throws IOException {
            int n = in.read(b, off, len);
            if (n < 0) {
                byte[] rest = new byte[1024];
                while (mInner.read(rest, 0, rest.length) >= 0) {
                    // Nothing should be left
                }
            }
            return n;
        }
    }

    /** Fails at the end if the contents aren't what went into the archive */
    private static final class CrcInputStream extends java.io.FilterInputStream {
        private final long mExpected;
        private final CRC32 mCrc = new CRC32();

        CrcInputStream(InputStream in, long expected) {
            super(in);
            mExpected = expected;
        }

        @Override
        public int read() throws IOException {
            byte[] one = new byte[1];
            return read(one, 0, 1) < 0 ? -1 : one[0] & 0xff;
        }

        @Override
        public int read(byte[] b, int off, int len) throws IOException {
            int n = in.read(b, off, len);
            if (n > 0) {
                mCrc.update(b, off, n);
            } else if (n < 0 && mExpected != -1 && mCrc.getValue() != mExpected) {
                throw new IOException("Damaged: the checksum is wrong"); //$NON-NLS-1$
            }
            return n;
        }
    }

    // ---- 7z

    private void sevenZip(Visitor v, boolean contents) throws IOException {
        SevenZFile z;
        try {
            z = mPassword == null ? new SevenZFile(mFile) : new SevenZFile(mFile, mPassword);
        } catch (PasswordRequiredException e) {
            throw e;
        } catch (IOException | RuntimeException e) {
            // With the names encrypted too, a wrong password makes nonsense of them
            if (mPassword != null) throw new ArchivePasswordException(true);
            throw e;
        }
        try {
            if (!contents) {
                for (SevenZArchiveEntry s : z.getEntries()) {
                    Entry e = entry(s);
                    if (e != null && !v.visit(e, null)) return;
                }
                return;
            }
            final SevenZFile file = z;
            SevenZArchiveEntry s;
            while ((s = z.getNextEntry()) != null) {
                Entry e = entry(s);
                if (e == null) continue;
                final boolean[] failed = new boolean[1];
                InputStream in = e.directory ? null : new InputStream() {
                    @Override
                    public int read() throws IOException {
                        byte[] one = new byte[1];
                        return read(one, 0, 1) < 0 ? -1 : one[0] & 0xff;
                    }

                    @Override
                    public int read(byte[] b, int off, int len) throws IOException {
                        try {
                            return file.read(b, off, len);
                        } catch (PasswordRequiredException ex) {
                            throw ex;
                        } catch (IOException | RuntimeException ex) {
                            failed[0] = true;
                            throw ex;
                        }
                    }
                };
                try {
                    if (!v.visit(e, in)) return;
                } catch (IOException | RuntimeException ex) {
                    // 7z has no check for the password itself: it just comes out damaged
                    if (failed[0] && mPassword != null) throw new ArchivePasswordException(true);
                    throw ex;
                }
            }
        } finally {
            z.close();
        }
    }

    private static Entry entry(SevenZArchiveEntry s) throws IOException {
        if (s.isAntiItem() || s.getName() == null) return null;
        String path = clean(s.getName());
        return path == null ? null : new Entry(path, s.isDirectory(), s.getSize(),
                s.getHasLastModifiedDate() ? s.getLastModifiedDate().getTime() : 0, false);
    }

    // ---- Tar and single files

    private InputStream decompress() throws IOException {
        InputStream in = new BufferedInputStream(new FileInputStream(mFile), 64 * 1024);
        try {
            String t = mType;
            if (t.endsWith("gz")) return new GzipCompressorInputStream(in, true); //$NON-NLS-1$
            if (t.endsWith("bz2")) return new BZip2CompressorInputStream(in, true); //$NON-NLS-1$
            if (t.endsWith("xz")) return new XZCompressorInputStream(in, true); //$NON-NLS-1$
            if (t.endsWith("lzma")) return new LZMACompressorInputStream(in); //$NON-NLS-1$
            if (t.endsWith("z")) return new ZCompressorInputStream(in); //$NON-NLS-1$
            return in;
        } catch (IOException | RuntimeException e) {
            in.close();
            throw e;
        }
    }

    private void tar(Visitor v, boolean contents) throws IOException {
        try (TarArchiveInputStream tar = new TarArchiveInputStream(
                new BufferedInputStream(decompress(), 64 * 1024), "UTF-8")) { //$NON-NLS-1$
            TarArchiveEntry t;
            while ((t = tar.getNextTarEntry()) != null) {
                // Links and devices are left out: shared storage can't have them, and a link
                // could lead the files after it somewhere else
                if (!t.isDirectory() && !t.isFile() || t.isSymbolicLink() || t.isLink()
                        || t.isCharacterDevice() || t.isBlockDevice() || t.isFIFO()) {
                    continue;
                }
                String path = clean(t.getName());
                if (path == null) continue;
                Entry e = new Entry(path, t.isDirectory(), t.getSize(),
                        t.getModTime().getTime(), false);
                if (!v.visit(e, contents && !e.directory ? tar : null)) return;
            }
        }
    }
}
