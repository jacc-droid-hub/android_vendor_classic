package com.cyanogenmod.filemanager.archive;

import org.apache.commons.compress.archivers.tar.TarArchiveEntry;
import org.apache.commons.compress.archivers.tar.TarArchiveOutputStream;
import org.apache.commons.compress.archivers.zip.ZipArchiveEntry;
import org.apache.commons.compress.archivers.zip.ZipArchiveOutputStream;
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorOutputStream;
import org.apache.commons.compress.compressors.gzip.GzipCompressorOutputStream;
import org.apache.commons.compress.compressors.gzip.GzipParameters;

import java.io.BufferedOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.util.List;

/** Extracts and makes archives, in files the app itself can reach. */
public final class ArchiveOperations {

    /** Follows an operation and can end it; called on the operation's thread */
    public interface Progress {
        void onFile(String path);

        void onBytes(int count);

        boolean isCancelled();
    }

    /** Thrown when Progress says it's cancelled */
    public static final class CancelledException extends IOException {
    }

    private static final int BUFFER = 64 * 1024;

    private ArchiveOperations() {
    }

    private static void copy(InputStream in, OutputStream out, Progress p) throws IOException {
        byte[] b = new byte[BUFFER];
        int n;
        while ((n = in.read(b, 0, b.length)) >= 0) {
            if (p.isCancelled()) throw new CancelledException();
            out.write(b, 0, n);
            p.onBytes(n);
        }
    }

    static void deleteAll(File f) {
        if (!Files.isSymbolicLink(f.toPath())) {
            File[] files = f.listFiles();
            if (files != null) {
                for (File c : files) deleteAll(c);
            }
        }
        f.delete();
    }

    /**
     * Extracts an archive, or a part of it. If it fails, what it had put in place is removed
     * again.
     *
     * @param dst The file or folder to make, which mustn't be there yet
     * @param only The path in the archive of the one file or folder wanted, or null for all.
     *            It becomes dst itself
     */
    public static void extract(ArchiveReader reader, final File dst, final String only,
            boolean singleFile, final Progress p) throws IOException {
        if (dst.exists()) throw new IOException("Already there: " + dst); //$NON-NLS-1$
        final boolean[] found = new boolean[1];
        boolean ok = false;
        try {
            if (only == null && !singleFile && !dst.mkdirs()) {
                throw new IOException("Can't create " + dst); //$NON-NLS-1$
            }
            reader.read(new ArchiveReader.Visitor() {
                @Override
                public boolean visit(ArchiveReader.Entry e, InputStream in)
                        throws IOException {
                    if (p.isCancelled()) throw new CancelledException();
                    File f;
                    boolean last = false;
                    if (singleFile) {
                        f = dst;
                    } else if (only == null) {
                        f = new File(dst, e.path);
                    } else if (e.path.equals(only)) {
                        f = dst;
                        last = !e.directory;
                    } else if (e.path.startsWith(only + "/")) { //$NON-NLS-1$
                        f = new File(dst, e.path.substring(only.length() + 1));
                    } else {
                        return true;
                    }
                    found[0] = true;
                    p.onFile(e.path);
                    if (e.directory) {
                        if (!f.isDirectory() && !f.mkdirs()) {
                            throw new IOException("Can't create " + f); //$NON-NLS-1$
                        }
                        return true;
                    }
                    File parent = f.getParentFile();
                    if (!parent.isDirectory() && !parent.mkdirs()) {
                        throw new IOException("Can't create " + parent); //$NON-NLS-1$
                    }
                    try (OutputStream out = new FileOutputStream(f)) {
                        copy(in, out, p);
                    }
                    if (e.modified > 0) f.setLastModified(e.modified);
                    return !last;
                }
            });
            if (only != null && !found[0]) {
                throw new IOException("Not in the archive: " + only); //$NON-NLS-1$
            }
            ok = true;
        } finally {
            if (!ok) deleteAll(dst);
        }
    }

    // ---- Making archives

    /** Takes the files of an archive being made */
    private interface Sink {
        void folder(String name, File f) throws IOException;

        void file(String name, File f, InputStream in) throws IOException;
    }

    private static void add(Sink sink, String name, File f, File out, Progress p)
            throws IOException {
        if (p.isCancelled()) throw new CancelledException();
        // The archive itself may be in one of the folders. Links could go in circles
        if (f.equals(out) || Files.isSymbolicLink(f.toPath())) return;
        p.onFile(name);
        if (f.isDirectory()) {
            sink.folder(name, f);
            File[] files = f.listFiles();
            if (files == null) throw new IOException("Can't read " + f); //$NON-NLS-1$
            for (File c : files) add(sink, name + "/" + c.getName(), c, out, p); //$NON-NLS-1$
        } else if (f.isFile()) {
            try (InputStream in = new FileInputStream(f)) {
                sink.file(name, f, in);
            }
        }
    }

    /**
     * Makes an archive. If it fails, the unfinished file is removed.
     *
     * @param type Its extension: zip, tar, tar.gz, tgz, tar.bz2, gz or bz2; the last two take
     *            one file
     * @param password For zip only; null for none
     */
    public static void create(final File out, String type, char[] password, List<File> sources,
            final Progress p) throws IOException {
        if (out.exists()) throw new IOException("Already there: " + out); //$NON-NLS-1$
        boolean ok = false;
        try {
            if (type.equals("zip") && password != null) { //$NON-NLS-1$
                createEncryptedZip(out, password, sources, p);
            } else if (type.equals("zip")) { //$NON-NLS-1$
                createZip(out, sources, p);
            } else if (type.equals("gz") || type.equals("bz2")) { //$NON-NLS-1$ //$NON-NLS-2$
                File f = sources.get(0);
                p.onFile(f.getName());
                try (InputStream in = new FileInputStream(f);
                        OutputStream o = compress(out, type, f.getName(), f.lastModified())) {
                    copy(in, o, p);
                }
            } else {
                createTar(out, type, sources, p);
            }
            ok = true;
        } finally {
            if (!ok) out.delete();
        }
    }

    private static OutputStream compress(File out, String type, String name, long modified)
            throws IOException {
        OutputStream o = new BufferedOutputStream(new FileOutputStream(out), BUFFER);
        if (type.endsWith("gz")) { //$NON-NLS-1$
            GzipParameters g = new GzipParameters();
            if (name != null) {
                g.setFilename(name);
                g.setModificationTime(modified);
            }
            return new GzipCompressorOutputStream(o, g);
        }
        return type.endsWith("bz2") ? new BZip2CompressorOutputStream(o) : o; //$NON-NLS-1$
    }

    private static void createTar(File out, String type, List<File> sources, final Progress p)
            throws IOException {
        try (final TarArchiveOutputStream tar = new TarArchiveOutputStream(
                compress(out, type, null, 0), "UTF-8")) { //$NON-NLS-1$
            // Long names and files over 8 GB, in the way everything reads today
            tar.setLongFileMode(TarArchiveOutputStream.LONGFILE_POSIX);
            tar.setBigNumberMode(TarArchiveOutputStream.BIGNUMBER_POSIX);
            tar.setAddPaxHeadersForNonAsciiNames(true);
            Sink sink = new Sink() {
                @Override
                public void folder(String name, File f) throws IOException {
                    tar.putArchiveEntry(new TarArchiveEntry(f, name + "/")); //$NON-NLS-1$
                    tar.closeArchiveEntry();
                }

                @Override
                public void file(String name, File f, InputStream in) throws IOException {
                    tar.putArchiveEntry(new TarArchiveEntry(f, name));
                    copy(in, tar, p);
                    tar.closeArchiveEntry();
                }
            };
            for (File f : sources) add(sink, f.getName(), f, out, p);
            tar.finish();
        }
    }

    private static void createZip(File out, List<File> sources, final Progress p)
            throws IOException {
        try (final ZipArchiveOutputStream zip = new ZipArchiveOutputStream(out)) {
            Sink sink = new Sink() {
                @Override
                public void folder(String name, File f) throws IOException {
                    zip.putArchiveEntry(new ZipArchiveEntry(f, name + "/")); //$NON-NLS-1$
                    zip.closeArchiveEntry();
                }

                @Override
                public void file(String name, File f, InputStream in) throws IOException {
                    zip.putArchiveEntry(new ZipArchiveEntry(f, name));
                    copy(in, zip, p);
                    zip.closeArchiveEntry();
                }
            };
            for (File f : sources) add(sink, f.getName(), f, out, p);
            zip.finish();
        }
    }

    private static void createEncryptedZip(File out, char[] password, List<File> sources,
            final Progress p) throws IOException {
        try (final EncryptedZipWriter zip = new EncryptedZipWriter(out, password)) {
            Sink sink = new Sink() {
                @Override
                public void folder(String name, File f) throws IOException {
                    zip.addFolder(name, f.lastModified());
                }

                @Override
                public void file(String name, File f, InputStream in) throws IOException {
                    zip.addFile(name, f.lastModified(), f.length(),
                            new java.io.FilterInputStream(in) {
                        @Override
                        public int read(byte[] b, int off, int len) throws IOException {
                            if (p.isCancelled()) throw new CancelledException();
                            int n = in.read(b, off, len);
                            if (n > 0) p.onBytes(n);
                            return n;
                        }
                    });
                }
            };
            for (File f : sources) add(sink, f.getName(), f, out, p);
            zip.finish();
        }
    }
}
