package com.cyanogenmod.filemanager.console.remote;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.List;

/**
 * One way of talking to a server (SMB, FTP, WebDAV), for one saved share. Paths are
 * relative to the folder the share opens in, with forward slashes; "" is that folder.
 * It can be used from several threads at once.
 */
public interface RemoteBackend {

    /** What a listing or a stat says about a file or folder */
    final class Info {
        final String name;
        final boolean directory;
        final long length;
        /** Milliseconds since 1970, or 0 if the server doesn't say */
        final long modified;

        Info(String name, boolean directory, long length, long modified) {
            this.name = name;
            this.directory = directory;
            this.length = directory ? 0 : length;
            this.modified = modified;
        }
    }

    /** Reads a file at any position */
    interface Reader {
        /** Returns the bytes read, or -1 at the end */
        int read(byte[] b, long pos, int off, int len) throws IOException;

        void close();
    }

    /** Connects and logs in, to check the settings; fails if the start folder isn't there */
    void test() throws IOException;

    /** Returns null if there's nothing there */
    Info stat(String path) throws IOException;

    List<Info> list(String path) throws IOException;

    void mkdir(String path) throws IOException;

    /** Creates an empty file; fails if something is already there */
    void create(String path) throws IOException;

    /** Deletes a file, or a folder with everything in it */
    void delete(String path, boolean directory) throws IOException;

    /** Renames or moves; fails if something is already there */
    void rename(String from, String to, boolean directory) throws IOException;

    Reader openReader(String path, long size) throws IOException;

    InputStream openInput(String path, long size) throws IOException;

    /** Writes from the start, creating the file or replacing what's there */
    OutputStream openOutput(String path) throws IOException;

    /** Total and free bytes, or null if the server doesn't say */
    long[] space() throws IOException;

    /** Closes the connections; safe to call from the UI thread */
    void close();
}
