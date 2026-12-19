package com.cyanogenmod.filemanager.commands.remote;

import com.cyanogenmod.filemanager.console.remote.RemoteConsole;
import com.cyanogenmod.filemanager.console.remote.RemoteFile;
import com.cyanogenmod.filemanager.util.TransferProgress;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;

/**
 * Copies files and folders to, from and between network shares. The app copies between
 * storages through a local temporary file, so one side may be a local path.
 */
final class Transfer {

    private Transfer() {
    }

    /** Copies src to dst (both full paths); each may be remote or local */
    static void copy(RemoteConsole console, String src, String dst, int bufferSize)
            throws IOException {
        boolean rs = console.isRemoteResource(src);
        boolean rd = console.isRemoteResource(dst);
        // The size, for the progress bar: a file's own; a folder's isn't known up front
        long total = 0;
        if (rs) {
            RemoteFile f = console.file(src);
            if (f.isFile()) total = f.length();
        } else {
            File f = new File(src);
            if (f.isFile()) total = f.length();
        }
        TransferProgress.begin(total);
        try {
            if (rs && rd) {
                copyRemote(console.file(src), console.file(dst), bufferSize);
            } else if (rs) {
                download(console.file(src), new File(dst), bufferSize);
            } else if (rd) {
                upload(new File(src), console.file(dst), bufferSize);
            } else {
                throw new IOException("neither path is on a network share"); //$NON-NLS-1$
            }
        } finally {
            TransferProgress.end();
        }
    }

    private static void copyRemote(RemoteFile src, RemoteFile dst, int bufferSize)
            throws IOException {
        if (src.isDirectory()) {
            if (!dst.exists()) dst.mkdir();
            for (RemoteFile child : src.listFiles()) {
                copyRemote(child, dst.child(child.getName()), bufferSize);
            }
            return;
        }
        pump(src.openInputStream(), dst.openOutputStream(), bufferSize);
    }

    private static void download(RemoteFile src, File dst, int bufferSize) throws IOException {
        if (src.isDirectory()) {
            if (!dst.isDirectory() && !dst.mkdirs()) {
                throw new IOException("can't create " + dst); //$NON-NLS-1$
            }
            for (RemoteFile child : src.listFiles()) {
                download(child, new File(dst, child.getName()), bufferSize);
            }
            return;
        }
        pump(src.openInputStream(), new FileOutputStream(dst), bufferSize);
        long modified = src.lastModified();
        if (modified > 0) dst.setLastModified(modified);
    }

    private static void upload(File src, RemoteFile dst, int bufferSize) throws IOException {
        if (src.isDirectory()) {
            if (!dst.exists()) dst.mkdir();
            File[] children = src.listFiles();
            if (children == null) throw new IOException("can't read " + src); //$NON-NLS-1$
            for (File child : children) {
                upload(child, dst.child(child.getName()), bufferSize);
            }
            return;
        }
        pump(new FileInputStream(src), dst.openOutputStream(), bufferSize);
    }

    private static void pump(InputStream in, OutputStream out, int bufferSize)
            throws IOException {
        int size = Math.max(bufferSize, 64 * 1024);
        InputStream bin = new BufferedInputStream(in, size);
        OutputStream bout = new BufferedOutputStream(out, size);
        try {
            byte[] buf = new byte[size];
            int n;
            while ((n = bin.read(buf)) != -1) {
                if (Thread.currentThread().isInterrupted()) {
                    throw new IOException("cancelled"); //$NON-NLS-1$
                }
                bout.write(buf, 0, n);
                TransferProgress.add(n);
            }
            bout.flush();
        } finally {
            try {
                bin.close();
            } finally {
                bout.close();
            }
        }
    }
}
