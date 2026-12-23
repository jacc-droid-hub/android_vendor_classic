package com.cyanogenmod.filemanager.console.remote;

import android.net.Uri;
import android.util.Base64;
import android.util.Log;
import android.util.Xml;

import org.xmlpull.v1.XmlPullParser;
import org.xmlpull.v1.XmlPullParserException;

import java.io.FilterOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.lang.reflect.Field;
import java.net.HttpURLConnection;
import java.net.URL;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.text.ParseException;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TimeZone;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import javax.net.ssl.HttpsURLConnection;

/** WebDAV servers, over HTTP or HTTPS, with Android's own HTTP client. */
class WebDavBackend implements RemoteBackend {

    private static final String TAG = "WebDavBackend"; //$NON-NLS-1$

    private static final int TIMEOUT_MS = 15000;
    /** For what a server may take a while over: storing, copying, deleting a folder */
    private static final int LONG_TIMEOUT_MS = 60000;

    private static final int SC_MULTI_STATUS = 207;
    private static final int SC_INSUFFICIENT_STORAGE = 507;

    private static final String DAV = "DAV:"; //$NON-NLS-1$

    private static final String PROPS =
            "<?xml version=\"1.0\" encoding=\"utf-8\"?>" //$NON-NLS-1$
            + "<D:propfind xmlns:D=\"DAV:\"><D:prop><D:resourcetype/>" //$NON-NLS-1$
            + "<D:getcontentlength/><D:getlastmodified/></D:prop></D:propfind>"; //$NON-NLS-1$
    private static final String QUOTA =
            "<?xml version=\"1.0\" encoding=\"utf-8\"?>" //$NON-NLS-1$
            + "<D:propfind xmlns:D=\"DAV:\"><D:prop><D:quota-available-bytes/>" //$NON-NLS-1$
            + "<D:quota-used-bytes/></D:prop></D:propfind>"; //$NON-NLS-1$

    private final RemoteShare mShare;
    private RemoteTls mTls;

    // How the server wants the login, once it has asked: null, "basic" or "digest"
    private String mAuth;
    private Map<String, String> mDigest;
    private int mNonceCount;

    WebDavBackend(RemoteShare share) {
        mShare = share;
    }

    /** One entry of a PROPFIND answer: its path and its properties by name */
    private static final class Entry {
        String path;
        boolean directory;
        final Map<String, String> props = new HashMap<String, String>();
    }

    // ---- Addresses

    private String serverUrl() {
        String host = mShare.host;
        if (host.indexOf(':') >= 0 && !host.startsWith("[")) host = "[" + host + "]"; //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
        String url = mShare.type + "://" + host; //$NON-NLS-1$
        return mShare.port == RemoteShare.defaultPort(mShare.type)
                ? url : url + ":" + mShare.port; //$NON-NLS-1$
    }

    /** The path on the server, not encoded, without a slash at the end; "" for the top */
    private String serverPath(String path) {
        StringBuilder sb = new StringBuilder();
        for (String part : ((mShare.path == null ? "" : mShare.path) //$NON-NLS-1$
                + "/" + path).split("/")) { //$NON-NLS-1$ //$NON-NLS-2$
            if (!part.isEmpty()) sb.append('/').append(part);
        }
        return sb.toString();
    }

    private String url(String path, boolean directory) {
        String p = Uri.encode(serverPath(path), "/"); //$NON-NLS-1$
        // A folder's address ends in a slash; without it servers redirect
        return serverUrl() + p + (directory || p.isEmpty() ? "/" : ""); //$NON-NLS-1$ //$NON-NLS-2$
    }

    // ---- Logging in

    private static String md5(String s) throws IOException {
        try {
            StringBuilder sb = new StringBuilder();
            for (byte b : MessageDigest.getInstance("MD5").digest(s.getBytes("UTF-8"))) { //$NON-NLS-1$ //$NON-NLS-2$
                sb.append(String.format(Locale.ROOT, "%02x", b & 0xff)); //$NON-NLS-1$
            }
            return sb.toString();
        } catch (GeneralSecurityException e) {
            throw new IOException(e.getMessage(), e);
        }
    }

    private synchronized String authorization(String method, URL url) throws IOException {
        if (mAuth == null || mShare.isGuest()) return null;
        if (mAuth.equals("basic")) { //$NON-NLS-1$
            return "Basic " + Base64.encodeToString( //$NON-NLS-1$
                    (mShare.user + ":" + mShare.password).getBytes("UTF-8"), //$NON-NLS-1$ //$NON-NLS-2$
                    Base64.NO_WRAP);
        }
        String realm = value("realm"); //$NON-NLS-1$
        String nonce = value("nonce"); //$NON-NLS-1$
        String uri = url.getFile();
        String nc = String.format(Locale.ROOT, "%08x", ++mNonceCount); //$NON-NLS-1$
        String cnonce = Long.toHexString(new SecureRandom().nextLong());
        boolean qop = value("qop").toLowerCase(Locale.ROOT).contains("auth"); //$NON-NLS-1$ //$NON-NLS-2$
        String ha1 = md5(mShare.user + ":" + realm + ":" + mShare.password); //$NON-NLS-1$ //$NON-NLS-2$
        if (value("algorithm").equalsIgnoreCase("MD5-sess")) { //$NON-NLS-1$ //$NON-NLS-2$
            ha1 = md5(ha1 + ":" + nonce + ":" + cnonce); //$NON-NLS-1$ //$NON-NLS-2$
        }
        String ha2 = md5(method + ":" + uri); //$NON-NLS-1$
        String response = md5(ha1 + ":" + nonce + ":" //$NON-NLS-1$ //$NON-NLS-2$
                + (qop ? nc + ":" + cnonce + ":auth:" : "") + ha2); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
        StringBuilder sb = new StringBuilder("Digest username=\"") //$NON-NLS-1$
                .append(mShare.user.replace("\\", "\\\\").replace("\"", "\\\"")) //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$
                .append("\", realm=\"").append(realm) //$NON-NLS-1$
                .append("\", nonce=\"").append(nonce) //$NON-NLS-1$
                .append("\", uri=\"").append(uri) //$NON-NLS-1$
                .append("\", response=\"").append(response).append('"'); //$NON-NLS-1$
        if (!value("algorithm").isEmpty()) { //$NON-NLS-1$
            sb.append(", algorithm=").append(value("algorithm")); //$NON-NLS-1$ //$NON-NLS-2$
        }
        if (!value("opaque").isEmpty()) { //$NON-NLS-1$
            sb.append(", opaque=\"").append(value("opaque")).append('"'); //$NON-NLS-1$ //$NON-NLS-2$
        }
        if (qop) {
            sb.append(", qop=auth, nc=").append(nc) //$NON-NLS-1$
                    .append(", cnonce=\"").append(cnonce).append('"'); //$NON-NLS-1$
        }
        return sb.toString();
    }

    private String value(String key) {
        String v = mDigest.get(key);
        return v == null ? "" : v; //$NON-NLS-1$
    }

    private static final Pattern PARAM =
            Pattern.compile("(\\w+)\\s*=\\s*(?:\"([^\"]*)\"|([^\\s,]+))"); //$NON-NLS-1$

    /** Takes in what a 401 answer asks for; false if there's no way to log in as it wants */
    private synchronized boolean challenge(HttpURLConnection conn) {
        String basic = null;
        String digest = null;
        for (Map.Entry<String, List<String>> h : conn.getHeaderFields().entrySet()) {
            if (!"WWW-Authenticate".equalsIgnoreCase(h.getKey())) continue; //$NON-NLS-1$
            for (String v : h.getValue()) {
                String low = v.trim().toLowerCase(Locale.ROOT);
                if (low.startsWith("basic")) basic = v; //$NON-NLS-1$
                // Newer servers also offer SHA-256; they list MD5 as well
                if (low.startsWith("digest") && !low.contains("sha-")) digest = v; //$NON-NLS-1$ //$NON-NLS-2$
            }
        }
        if (digest != null) {
            Map<String, String> d = new HashMap<String, String>();
            Matcher m = PARAM.matcher(digest);
            while (m.find()) {
                d.put(m.group(1).toLowerCase(Locale.ROOT),
                        m.group(2) != null ? m.group(2) : m.group(3));
            }
            mAuth = "digest"; //$NON-NLS-1$
            mDigest = d;
            mNonceCount = 0;
            return true;
        }
        if (basic != null) {
            mAuth = "basic"; //$NON-NLS-1$
            return true;
        }
        return false;
    }

    // ---- Requests

    private synchronized RemoteTls tls() throws IOException {
        if (mTls == null) mTls = new RemoteTls(mShare);
        return mTls;
    }

    /** HttpURLConnection only lets the common methods through; the engine under it doesn't mind */
    private static void setMethod(HttpURLConnection conn, String method) throws IOException {
        if (method.equals("GET") || method.equals("PUT") //$NON-NLS-1$ //$NON-NLS-2$
                || method.equals("DELETE")) { //$NON-NLS-1$
            conn.setRequestMethod(method);
            return;
        }
        try {
            Field f = HttpURLConnection.class.getDeclaredField("method"); //$NON-NLS-1$
            f.setAccessible(true);
            f.set(conn, method);
            if (conn instanceof HttpsURLConnection) {
                // That one hands everything to a plain one inside
                for (Class<?> c = conn.getClass(); c != null; c = c.getSuperclass()) {
                    try {
                        Field d = c.getDeclaredField("delegate"); //$NON-NLS-1$
                        d.setAccessible(true);
                        f.set(d.get(conn), method);
                        return;
                    } catch (NoSuchFieldException e) {
                        // Its parent has it
                    }
                }
                throw new IOException("No delegate in " + conn.getClass()); //$NON-NLS-1$
            }
        } catch (ReflectiveOperationException e) {
            throw new IOException("Can't send " + method, e); //$NON-NLS-1$
        }
    }

    private HttpURLConnection prepare(String method, String address, String... headers)
            throws IOException {
        URL url = new URL(address);
        HttpURLConnection conn = (HttpURLConnection) url.openConnection();
        if (conn instanceof HttpsURLConnection) {
            HttpsURLConnection s = (HttpsURLConnection) conn;
            s.setSSLSocketFactory(tls().getContext().getSocketFactory());
            s.setHostnameVerifier(tls());
        }
        setMethod(conn, method);
        conn.setConnectTimeout(TIMEOUT_MS);
        conn.setReadTimeout(method.equals("PROPFIND") || method.equals("GET") //$NON-NLS-1$ //$NON-NLS-2$
                ? TIMEOUT_MS : LONG_TIMEOUT_MS);
        conn.setInstanceFollowRedirects(false);
        conn.setUseCaches(false);
        // Without this Android asks for gzip, and then sizes and ranges are off
        conn.setRequestProperty("Accept-Encoding", "identity"); //$NON-NLS-1$ //$NON-NLS-2$
        for (int i = 0; i + 1 < headers.length; i += 2) {
            conn.setRequestProperty(headers[i], headers[i + 1]);
        }
        String auth = authorization(method, url);
        if (auth != null) conn.setRequestProperty("Authorization", auth); //$NON-NLS-1$
        return conn;
    }

    private IOException explain(IOException e) throws IOException {
        IOException x = RemoteShare.TYPE_HTTPS.equals(mShare.type) ? tls().explain(e) : e;
        RemoteIOException known = RemoteIOException.from(x);
        return known != null ? known : x;
    }

    /** Sends a request, logging in when asked, and returns the answer whatever it says */
    private HttpURLConnection send(String method, String address, String body,
            String... headers) throws IOException {
        int logins = 0;
        int redirects = 0;
        while (true) {
            HttpURLConnection conn = prepare(method, address, headers);
            int code;
            try {
                if (body != null) {
                    byte[] b = body.getBytes("UTF-8"); //$NON-NLS-1$
                    conn.setDoOutput(true);
                    conn.setRequestProperty("Content-Type", //$NON-NLS-1$
                            "application/xml; charset=\"utf-8\""); //$NON-NLS-1$
                    conn.setFixedLengthStreamingMode(b.length);
                    OutputStream out = conn.getOutputStream();
                    out.write(b);
                    out.close();
                }
                code = conn.getResponseCode();
            } catch (IOException e) {
                conn.disconnect();
                throw explain(e);
            }
            if (code == HttpURLConnection.HTTP_UNAUTHORIZED) {
                boolean can = !mShare.isGuest() && logins < 2 && challenge(conn);
                finish(conn);
                logins++;
                // Twice, as the first may only have had an outdated digest nonce
                if (can) continue;
                throw RemoteIOException.login(new IOException("HTTP 401")); //$NON-NLS-1$
            }
            if (code == 301 || code == 302 || code == 307 || code == 308) {
                String to = conn.getHeaderField("Location"); //$NON-NLS-1$
                finish(conn);
                URL from = new URL(address);
                URL next = to == null ? null : new URL(from, to);
                // Only on the same server, so the login doesn't go anywhere else
                if (next == null || redirects++ > 2 || !next.getHost().equals(from.getHost())
                        || !next.getProtocol().equals(from.getProtocol())
                        || next.getPort() != from.getPort()) {
                    throw RemoteIOException.refused("redirected to " + to); //$NON-NLS-1$
                }
                address = next.toString();
                continue;
            }
            return conn;
        }
    }

    /** Reads what's left of an answer, so the connection can be used again */
    private static void finish(HttpURLConnection conn) {
        try {
            InputStream in = conn.getErrorStream();
            if (in == null) in = conn.getInputStream();
            if (in == null) return;
            byte[] b = new byte[4096];
            int total = 0;
            int n;
            while (total < 65536 && (n = in.read(b)) > 0) total += n;
            in.close();
        } catch (IOException e) {
            conn.disconnect();
        }
    }

    private static IOException error(int code, String message) {
        String detail = "HTTP " + code + " " + message; //$NON-NLS-1$ //$NON-NLS-2$
        Log.w(TAG, detail);
        switch (code) {
            case HttpURLConnection.HTTP_UNAUTHORIZED:
                return RemoteIOException.login(new IOException(detail));
            case HttpURLConnection.HTTP_FORBIDDEN:
                return RemoteIOException.denied(detail);
            case SC_INSUFFICIENT_STORAGE:
                return RemoteIOException.full(detail);
            default:
                return RemoteIOException.refused(detail);
        }
    }

    /** Sends a request that only needs to succeed */
    private void run(String method, String address, String existing, String... headers)
            throws IOException {
        HttpURLConnection conn = send(method, address, null, headers);
        int code = conn.getResponseCode();
        String message = conn.getResponseMessage();
        finish(conn);
        // For a folder, 207 lists the things in it that couldn't be done
        if (code >= 200 && code < 300 && code != SC_MULTI_STATUS) return;
        if (existing != null && code == HttpURLConnection.HTTP_PRECON_FAILED) {
            throw RemoteIOException.exists(existing);
        }
        throw error(code, message);
    }

    // ---- PROPFIND

    /** Returns null if there's nothing there */
    private List<Entry> propfind(String address, String depth, String body)
            throws IOException {
        HttpURLConnection conn = send("PROPFIND", address, body, "Depth", depth); //$NON-NLS-1$ //$NON-NLS-2$
        int code = conn.getResponseCode();
        if (code == HttpURLConnection.HTTP_NOT_FOUND) {
            finish(conn);
            return null;
        }
        if (code != SC_MULTI_STATUS) {
            String message = conn.getResponseMessage();
            finish(conn);
            throw error(code, message);
        }
        InputStream in = conn.getInputStream();
        try {
            return parse(in);
        } catch (XmlPullParserException e) {
            throw new IOException("Unreadable answer: " + e.getMessage(), e); //$NON-NLS-1$
        } finally {
            in.close();
        }
    }

    private static List<Entry> parse(InputStream in)
            throws XmlPullParserException, IOException {
        List<Entry> out = new ArrayList<Entry>();
        XmlPullParser p = Xml.newPullParser();
        p.setInput(in, null);
        Entry entry = null;
        // A propstat's status comes after its properties, so hold them until then
        Entry pending = null;
        StringBuilder text = new StringBuilder();
        for (int ev = p.getEventType(); ev != XmlPullParser.END_DOCUMENT; ev = p.next()) {
            if (ev == XmlPullParser.TEXT) {
                text.append(p.getText());
                continue;
            }
            if (ev != XmlPullParser.START_TAG && ev != XmlPullParser.END_TAG) continue;
            boolean dav = DAV.equals(p.getNamespace());
            String name = p.getName();
            if (ev == XmlPullParser.START_TAG) {
                text.setLength(0);
                if (!dav) continue;
                if (name.equals("response")) { //$NON-NLS-1$
                    entry = new Entry();
                } else if (name.equals("propstat")) { //$NON-NLS-1$
                    pending = new Entry();
                } else if (name.equals("collection") && pending != null) { //$NON-NLS-1$
                    pending.directory = true;
                }
                continue;
            }
            String value = text.toString().trim();
            text.setLength(0);
            if (!dav || entry == null) continue;
            if (name.equals("response")) { //$NON-NLS-1$
                if (entry.path != null) out.add(entry);
                entry = null;
            } else if (name.equals("href") && entry.path == null && pending == null) { //$NON-NLS-1$
                entry.path = pathOf(value);
            } else if (name.equals("status") && pending != null) { //$NON-NLS-1$
                if (value.contains(" 200")) { //$NON-NLS-1$
                    pending.path = "ok"; //$NON-NLS-1$
                }
            } else if (name.equals("propstat") && pending != null) { //$NON-NLS-1$
                if (pending.path != null) {
                    entry.directory |= pending.directory;
                    entry.props.putAll(pending.props);
                }
                pending = null;
            } else if (pending != null && !value.isEmpty()) {
                pending.props.put(name, value);
            }
        }
        return out;
    }

    /** An address in an answer (whole or only the path) as a path, without a slash at the end */
    private static String pathOf(String href) {
        String p = href;
        int scheme = p.indexOf("://"); //$NON-NLS-1$
        if (scheme > 0) {
            int slash = p.indexOf('/', scheme + 3);
            p = slash < 0 ? "" : p.substring(slash); //$NON-NLS-1$
        }
        p = Uri.decode(p);
        while (p.endsWith("/")) p = p.substring(0, p.length() - 1); //$NON-NLS-1$
        return p;
    }

    private static long number(String s) {
        if (s == null) return -1;
        try {
            return Long.parseLong(s);
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    private static Info toInfo(Entry e, String name) {
        long modified = 0;
        String date = e.props.get("getlastmodified"); //$NON-NLS-1$
        if (date != null) {
            SimpleDateFormat f = new SimpleDateFormat("EEE, dd MMM yyyy HH:mm:ss zzz", //$NON-NLS-1$
                    Locale.US);
            f.setTimeZone(TimeZone.getTimeZone("GMT")); //$NON-NLS-1$
            try {
                modified = f.parse(date).getTime();
            } catch (ParseException ex) {
                // Leave it unknown
            }
        }
        return new Info(name, e.directory,
                Math.max(0, number(e.props.get("getcontentlength"))), modified); //$NON-NLS-1$
    }

    // ---- RemoteBackend

    @Override
    public void test() throws IOException {
        Info i = stat(""); //$NON-NLS-1$
        if (i == null || !i.directory) {
            throw RemoteIOException.noFolder(serverPath("")); //$NON-NLS-1$
        }
    }

    @Override
    public Info stat(String path) throws IOException {
        List<Entry> l = propfind(url(path, path.isEmpty()), "0", PROPS); //$NON-NLS-1$
        return l == null || l.isEmpty() ? null : toInfo(l.get(0), null);
    }

    @Override
    public List<Info> list(String path) throws IOException {
        List<Entry> l = propfind(url(path, true), "1", PROPS); //$NON-NLS-1$
        if (l == null) throw RemoteIOException.noFolder(serverPath(path));
        String self = serverPath(path);
        List<Info> out = new ArrayList<Info>();
        for (Entry e : l) {
            // The folder itself comes back too
            if (e.path.equals(self)) continue;
            String name = e.path.substring(e.path.lastIndexOf('/') + 1);
            if (!name.isEmpty()) out.add(toInfo(e, name));
        }
        return out;
    }

    @Override
    public void mkdir(String path) throws IOException {
        run("MKCOL", url(path, true), null); //$NON-NLS-1$
    }

    @Override
    public void create(String path) throws IOException {
        if (stat(path) != null) throw RemoteIOException.exists(path);
        openOutput(path).close();
    }

    @Override
    public void delete(String path, boolean directory) throws IOException {
        run("DELETE", url(path, directory), null); //$NON-NLS-1$
    }

    @Override
    public void rename(String from, String to, boolean directory) throws IOException {
        run("MOVE", url(from, directory), to, //$NON-NLS-1$
                "Destination", url(to, directory), "Overwrite", "F"); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
    }

    private InputStream openAt(String path, long pos) throws IOException {
        String[] headers = pos > 0
                ? new String[] {"Range", "bytes=" + pos + "-"} : new String[0]; //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
        HttpURLConnection conn = send("GET", url(path, false), null, headers); //$NON-NLS-1$
        int code = conn.getResponseCode();
        if (code != HttpURLConnection.HTTP_OK && code != HttpURLConnection.HTTP_PARTIAL) {
            String message = conn.getResponseMessage();
            finish(conn);
            throw error(code, message);
        }
        InputStream in = conn.getInputStream();
        if (pos > 0 && code == HttpURLConnection.HTTP_OK) {
            // The server doesn't do ranges and starts over: read up to the place
            long left = pos;
            byte[] b = new byte[8192];
            while (left > 0) {
                int n = in.read(b, 0, (int) Math.min(b.length, left));
                if (n < 0) break;
                left -= n;
            }
        }
        final HttpURLConnection c = conn;
        return new java.io.FilterInputStream(in) {
            private boolean mEnd;

            @Override
            public int read() throws IOException {
                int n = in.read();
                if (n < 0) mEnd = true;
                return n;
            }

            @Override
            public int read(byte[] b, int off, int len) throws IOException {
                int n = in.read(b, off, len);
                if (n < 0) mEnd = true;
                return n;
            }

            @Override
            public void close() throws IOException {
                // Closing part way would first read the rest of the file
                if (!mEnd) c.disconnect();
                try {
                    super.close();
                } catch (IOException e) {
                    if (mEnd) throw e;
                }
            }
        };
    }

    @Override
    public Reader openReader(String path, long size) throws IOException {
        return new StreamReader(pos -> openAt(path, pos), size);
    }

    @Override
    public InputStream openInput(String path, long size) throws IOException {
        return openAt(path, 0);
    }

    @Override
    public OutputStream openOutput(String path) throws IOException {
        // The file can't be sent twice, so have the login settled before it goes out
        stat(""); //$NON-NLS-1$
        final HttpURLConnection conn = prepare("PUT", url(path, false), //$NON-NLS-1$
                "Content-Type", "application/octet-stream"); //$NON-NLS-1$ //$NON-NLS-2$
        conn.setDoOutput(true);
        conn.setChunkedStreamingMode(64 * 1024);
        OutputStream out;
        try {
            out = conn.getOutputStream();
        } catch (IOException e) {
            conn.disconnect();
            throw explain(e);
        }
        return new FilterOutputStream(out) {
            private boolean mClosed;

            @Override
            public void write(byte[] b, int off, int len) throws IOException {
                out.write(b, off, len);
            }

            @Override
            public void close() throws IOException {
                if (mClosed) return;
                mClosed = true;
                int code;
                String message;
                try {
                    out.close();
                    code = conn.getResponseCode();
                    message = conn.getResponseMessage();
                } catch (IOException e) {
                    conn.disconnect();
                    throw explain(e);
                }
                finish(conn);
                if (code < 200 || code >= 300) throw error(code, message);
            }
        };
    }

    @Override
    public long[] space() throws IOException {
        List<Entry> l = propfind(url("", true), "0", QUOTA); //$NON-NLS-1$ //$NON-NLS-2$
        if (l == null || l.isEmpty()) return null;
        long free = number(l.get(0).props.get("quota-available-bytes")); //$NON-NLS-1$
        long used = number(l.get(0).props.get("quota-used-bytes")); //$NON-NLS-1$
        return free < 0 || used < 0 ? null : new long[] {free + used, free};
    }

    @Override
    public void close() {
        // Android keeps the connections and closes idle ones itself
    }
}
