package org.apache.commons.io;

import java.io.BufferedReader;
import java.io.Closeable;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.io.Reader;
import java.io.Writer;
import java.net.Socket;
import java.util.ArrayList;
import java.util.List;

/**
 * The few calls commons-net makes into commons-io, written here so the app doesn't need all of
 * that library. See libs/commons-net/README.md.
 */
public class IOUtils {

    public static void close(Closeable c) throws IOException {
        if (c != null) c.close();
    }

    public static void close(Closeable... all) throws IOException {
        IOException first = null;
        if (all == null) return;
        for (Closeable c : all) {
            try {
                close(c);
            } catch (IOException e) {
                if (first == null) first = e;
            }
        }
        if (first != null) throw first;
    }

    public static void closeQuietly(Closeable c) {
        try {
            close(c);
        } catch (IOException e) {
            // Nothing left to do with it
        }
    }

    public static void closeQuietly(InputStream in) {
        closeQuietly((Closeable) in);
    }

    public static void closeQuietly(OutputStream out) {
        closeQuietly((Closeable) out);
    }

    public static void closeQuietly(Socket s) {
        closeQuietly((Closeable) s);
    }

    public static long copyLarge(InputStream in, OutputStream out, byte[] buffer)
            throws IOException {
        long total = 0;
        int n;
        while ((n = in.read(buffer)) != -1) {
            out.write(buffer, 0, n);
            total += n;
        }
        return total;
    }

    public static long copyLarge(Reader in, Writer out, char[] buffer) throws IOException {
        long total = 0;
        int n;
        while ((n = in.read(buffer)) != -1) {
            out.write(buffer, 0, n);
            total += n;
        }
        return total;
    }

    public static List<String> readLines(InputStream in, String charset) throws IOException {
        BufferedReader r = new BufferedReader(
                new InputStreamReader(in, Charsets.toCharset(charset)));
        List<String> lines = new ArrayList<String>();
        String line;
        while ((line = r.readLine()) != null) lines.add(line);
        return lines;
    }
}
