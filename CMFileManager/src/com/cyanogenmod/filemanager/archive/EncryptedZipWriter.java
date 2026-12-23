package com.cyanogenmod.filemanager.archive;

import java.io.Closeable;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.List;
import java.util.zip.Deflater;
import java.util.zip.DeflaterOutputStream;

/**
 * Writes zip files with every file encrypted with AES-256 (ZipAes). commons-compress, which
 * does the other archives, can't write encrypted ones. As in every zip the names of the
 * files can still be seen without the password.
 */
class EncryptedZipWriter implements Closeable {

    private static final int VERSION_AES = 51;
    private static final int FLAG_ENCRYPTED = 1;
    private static final int FLAG_UTF8 = 1 << 11;
    private static final int METHOD_DEFLATED = 8;
    private static final long MAX32 = 0xFFFFFFFFL;
    private static final int MAX16 = 0xFFFF;

    private static final class Entry {
        byte[] name;
        boolean directory;
        int time;
        long size;
        long compressed;
        long offset;
        /** The local header has room for 64-bit sizes */
        boolean zip64;
    }

    private final RandomAccessFile mFile;
    private final char[] mPassword;
    private final List<Entry> mEntries = new ArrayList<Entry>();

    EncryptedZipWriter(File file, char[] password) throws IOException {
        mFile = new RandomAccessFile(file, "rw"); //$NON-NLS-1$
        mFile.setLength(0);
        mPassword = password;
    }

    private static int dosTime(long millis) {
        Calendar c = Calendar.getInstance();
        c.setTimeInMillis(millis);
        int year = c.get(Calendar.YEAR);
        if (year < 1980) return (1 << 21) | (1 << 16);
        return (Math.min(year, 2107) - 1980) << 25 | (c.get(Calendar.MONTH) + 1) << 21
                | c.get(Calendar.DAY_OF_MONTH) << 16 | c.get(Calendar.HOUR_OF_DAY) << 11
                | c.get(Calendar.MINUTE) << 5 | c.get(Calendar.SECOND) >> 1;
    }

    private static ByteBuffer buffer(int size) {
        return ByteBuffer.allocate(size).order(ByteOrder.LITTLE_ENDIAN);
    }

    private static void putAesExtra(ByteBuffer b) {
        b.putShort((short) ZipAes.EXTRA_ID).putShort((short) 7);
        // Version 2: without the file's CRC, which would tell something about it
        b.putShort((short) 2).put((byte) 'A').put((byte) 'E');
        b.put((byte) ZipAes.STRENGTH_256).putShort((short) METHOD_DEFLATED);
    }

    private void writeLocalHeader(Entry e) throws IOException {
        int extra = (e.directory ? 0 : 11) + (e.zip64 ? 20 : 0);
        ByteBuffer b = buffer(30 + e.name.length + extra);
        b.putInt(0x04034b50);
        b.putShort((short) (e.directory ? 20 : VERSION_AES));
        b.putShort((short) (FLAG_UTF8 | (e.directory ? 0 : FLAG_ENCRYPTED)));
        b.putShort((short) (e.directory ? 0 : ZipAes.METHOD));
        b.putInt(e.time);
        b.putInt(0);
        b.putInt((int) (e.zip64 ? MAX32 : e.compressed));
        b.putInt((int) (e.zip64 ? MAX32 : e.size));
        b.putShort((short) e.name.length).putShort((short) extra);
        b.put(e.name);
        if (e.zip64) {
            b.putShort((short) 1).putShort((short) 16).putLong(e.size).putLong(e.compressed);
        }
        if (!e.directory) putAesExtra(b);
        mFile.write(b.array());
    }

    private Entry begin(String name, long modified) throws IOException {
        Entry e = new Entry();
        e.name = name.getBytes(StandardCharsets.UTF_8);
        if (e.name.length > MAX16) throw new IOException("Name too long: " + name); //$NON-NLS-1$
        e.time = dosTime(modified);
        e.offset = mFile.getFilePointer();
        return e;
    }

    void addFolder(String name, long modified) throws IOException {
        Entry e = begin(name + "/", modified); //$NON-NLS-1$
        e.directory = true;
        writeLocalHeader(e);
        mEntries.add(e);
    }

    /** @param size About how long it is, to know whether it needs 64-bit sizes */
    void addFile(String name, long modified, long size, InputStream in) throws IOException {
        Entry e = begin(name, modified);
        e.zip64 = size > MAX32 - (64 << 20);
        writeLocalHeader(e);
        long start = mFile.getFilePointer();
        OutputStream raw = new OutputStream() {
            @Override
            public void write(int b) throws IOException {
                mFile.write(b);
            }

            @Override
            public void write(byte[] b, int off, int len) throws IOException {
                mFile.write(b, off, len);
            }
        };
        OutputStream aes = ZipAes.encrypt(raw, mPassword);
        Deflater deflater = new Deflater(Deflater.DEFAULT_COMPRESSION, true);
        try {
            DeflaterOutputStream out = new DeflaterOutputStream(aes, deflater, 64 * 1024);
            byte[] b = new byte[64 * 1024];
            int n;
            while ((n = in.read(b)) > 0) {
                out.write(b, 0, n);
                e.size += n;
            }
            out.finish();
        } finally {
            deflater.end();
        }
        aes.close();
        long end = mFile.getFilePointer();
        e.compressed = end - start;
        if (!e.zip64 && (e.compressed >= MAX32 || e.size >= MAX32)) {
            throw new IOException("It grew while it was read: " + name); //$NON-NLS-1$
        }
        // Now that the sizes are known
        mFile.seek(e.offset);
        writeLocalHeader(e);
        mFile.seek(end);
        mEntries.add(e);
    }

    /** Writes the list of files that ends a zip; without it the file is no use */
    void finish() throws IOException {
        long start = mFile.getFilePointer();
        for (Entry e : mEntries) {
            boolean bigSize = e.size >= MAX32;
            boolean bigCompressed = e.compressed >= MAX32;
            boolean bigOffset = e.offset >= MAX32;
            int wide = 8 * ((bigSize ? 1 : 0) + (bigCompressed ? 1 : 0) + (bigOffset ? 1 : 0));
            int extra = (e.directory ? 0 : 11) + (wide > 0 ? 4 + wide : 0);
            ByteBuffer b = buffer(46 + e.name.length + extra);
            b.putInt(0x02014b50);
            b.putShort((short) (3 << 8 | VERSION_AES));
            b.putShort((short) (e.directory ? 20 : VERSION_AES));
            b.putShort((short) (FLAG_UTF8 | (e.directory ? 0 : FLAG_ENCRYPTED)));
            b.putShort((short) (e.directory ? 0 : ZipAes.METHOD));
            b.putInt(e.time);
            b.putInt(0);
            b.putInt((int) (bigCompressed ? MAX32 : e.compressed));
            b.putInt((int) (bigSize ? MAX32 : e.size));
            b.putShort((short) e.name.length).putShort((short) extra);
            b.putShort((short) 0).putShort((short) 0).putShort((short) 0);
            // Unix permissions, and the folder flag of DOS
            b.putInt(e.directory ? 040755 << 16 | 0x10 : 0100644 << 16);
            b.putInt((int) (bigOffset ? MAX32 : e.offset));
            b.put(e.name);
            if (wide > 0) {
                b.putShort((short) 1).putShort((short) wide);
                if (bigSize) b.putLong(e.size);
                if (bigCompressed) b.putLong(e.compressed);
                if (bigOffset) b.putLong(e.offset);
            }
            if (!e.directory) putAesExtra(b);
            mFile.write(b.array());
        }
        long end = mFile.getFilePointer();
        long length = end - start;
        int count = mEntries.size();
        if (count >= MAX16 || start >= MAX32 || length >= MAX32) {
            ByteBuffer b = buffer(56 + 20);
            b.putInt(0x06064b50).putLong(44);
            b.putShort((short) (3 << 8 | VERSION_AES)).putShort((short) VERSION_AES);
            b.putInt(0).putInt(0).putLong(count).putLong(count);
            b.putLong(length).putLong(start);
            b.putInt(0x07064b50).putInt(0).putLong(end).putInt(1);
            mFile.write(b.array());
        }
        ByteBuffer b = buffer(22);
        b.putInt(0x06054b50).putInt(0);
        short n = (short) Math.min(count, MAX16);
        b.putShort(n).putShort(n);
        b.putInt((int) Math.min(length, MAX32)).putInt((int) Math.min(start, MAX32));
        b.putShort((short) 0);
        mFile.write(b.array());
    }

    @Override
    public void close() throws IOException {
        mFile.close();
    }
}
