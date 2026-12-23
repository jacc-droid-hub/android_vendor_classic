package com.cyanogenmod.filemanager.console.remote;

import android.content.Context;
import android.content.SharedPreferences;
import android.text.TextUtils;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * A network share the user added: where it is and how to log in. Saved shares appear as
 * folders under the remote storage mount point, by name.
 */
public class RemoteShare {

    /** Default SMB port */
    public static final int DEFAULT_SMB_PORT = 445;

    /** How to talk to the server; saved by these names */
    public static final String TYPE_SMB = "smb"; //$NON-NLS-1$
    public static final String TYPE_FTP = "ftp"; //$NON-NLS-1$
    public static final String TYPE_FTPS = "ftps"; //$NON-NLS-1$
    public static final String TYPE_SFTP = "sftp"; //$NON-NLS-1$
    public static final String TYPE_HTTP = "http"; //$NON-NLS-1$
    public static final String TYPE_HTTPS = "https"; //$NON-NLS-1$

    private static final String PREFS = "remote_shares"; //$NON-NLS-1$
    private static final String KEY_SHARES = "shares"; //$NON-NLS-1$

    private static List<RemoteShare> sShares;

    public String id;
    /** The folder name shown for it (unique) */
    public String name;
    public String type = TYPE_SMB;
    public String host;
    public int port = DEFAULT_SMB_PORT;
    /** SMB only: the share on the server, e.g. "media" for \\host\media */
    public String share;
    /**
     * The folder to start in, or empty: inside the share (SMB), under the login folder or
     * from the top with a leading slash (FTP, SFTP), or on the web server (WebDAV)
     */
    public String path = ""; //$NON-NLS-1$
    public String domain = ""; //$NON-NLS-1$
    /** Empty for a guest login */
    public String user = ""; //$NON-NLS-1$
    public String password = ""; //$NON-NLS-1$

    public boolean isGuest() {
        return TextUtils.isEmpty(user);
    }

    /**
     * The SHA-256 of a certificate the user chose to trust though no authority vouches for
     * it, as home servers' usually aren't, or of an SFTP server's key; or empty
     */
    public String certificate = ""; //$NON-NLS-1$

    public boolean isFtp() {
        return TYPE_FTP.equals(type) || TYPE_FTPS.equals(type);
    }

    public boolean isSftp() {
        return TYPE_SFTP.equals(type);
    }

    public boolean isWebDav() {
        return TYPE_HTTP.equals(type) || TYPE_HTTPS.equals(type);
    }

    public boolean isSmb() {
        return !isFtp() && !isSftp() && !isWebDav();
    }

    public static int defaultPort(String type) {
        if (TYPE_FTP.equals(type) || TYPE_FTPS.equals(type)) return 21;
        if (TYPE_SFTP.equals(type)) return 22;
        if (TYPE_HTTP.equals(type)) return 80;
        if (TYPE_HTTPS.equals(type)) return 443;
        return DEFAULT_SMB_PORT;
    }

    private JSONObject toJson() throws JSONException {
        JSONObject o = new JSONObject();
        o.put("id", id).put("name", name).put("host", host).put("port", port) //$NON-NLS-1$
                .put("share", share).put("path", path).put("domain", domain) //$NON-NLS-1$
                .put("user", user).put("password", password) //$NON-NLS-1$
                .put("type", type).put("certificate", certificate); //$NON-NLS-1$
        return o;
    }

    private static RemoteShare fromJson(JSONObject o) {
        RemoteShare s = new RemoteShare();
        s.id = o.optString("id", UUID.randomUUID().toString()); //$NON-NLS-1$
        s.name = o.optString("name"); //$NON-NLS-1$
        s.host = o.optString("host"); //$NON-NLS-1$
        s.type = o.optString("type", TYPE_SMB); //$NON-NLS-1$
        s.port = o.optInt("port", defaultPort(s.type)); //$NON-NLS-1$
        s.share = o.optString("share"); //$NON-NLS-1$
        s.path = o.optString("path"); //$NON-NLS-1$
        s.domain = o.optString("domain"); //$NON-NLS-1$
        s.user = o.optString("user"); //$NON-NLS-1$
        s.password = o.optString("password"); //$NON-NLS-1$
        s.certificate = o.optString("certificate"); //$NON-NLS-1$
        return s;
    }

    private static SharedPreferences prefs(Context ctx) {
        // App-private, like the rest of the settings
        return ctx.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    /** All saved shares, in the order they were added */
    public static synchronized List<RemoteShare> getAll(Context ctx) {
        if (sShares == null) {
            sShares = new ArrayList<RemoteShare>();
            try {
                JSONArray a = new JSONArray(prefs(ctx).getString(KEY_SHARES, "[]")); //$NON-NLS-1$
                for (int i = 0; i < a.length(); i++) {
                    sShares.add(fromJson(a.getJSONObject(i)));
                }
            } catch (JSONException e) {
                // Start empty
            }
        }
        return new ArrayList<RemoteShare>(sShares);
    }

    public static RemoteShare findByName(Context ctx, String name) {
        for (RemoteShare s : getAll(ctx)) {
            if (s.name.equals(name)) return s;
        }
        return null;
    }

    public static RemoteShare findById(Context ctx, String id) {
        for (RemoteShare s : getAll(ctx)) {
            if (s.id.equals(id)) return s;
        }
        return null;
    }

    /** Adds the share or replaces the saved one with the same id */
    public static synchronized void save(Context ctx, RemoteShare share) {
        getAll(ctx);
        if (share.id == null) share.id = UUID.randomUUID().toString();
        boolean replaced = false;
        for (int i = 0; i < sShares.size(); i++) {
            if (sShares.get(i).id.equals(share.id)) {
                sShares.set(i, share);
                replaced = true;
            }
        }
        if (!replaced) sShares.add(share);
        store(ctx);
    }

    public static synchronized void remove(Context ctx, RemoteShare share) {
        getAll(ctx);
        for (int i = sShares.size() - 1; i >= 0; i--) {
            if (sShares.get(i).id.equals(share.id)) sShares.remove(i);
        }
        store(ctx);
    }

    private static void store(Context ctx) {
        JSONArray a = new JSONArray();
        try {
            for (RemoteShare s : sShares) a.put(s.toJson());
        } catch (JSONException e) {
            return;
        }
        prefs(ctx).edit().putString(KEY_SHARES, a.toString()).apply();
    }

    /** A folder name for a new share that no other share uses, based on the wanted one */
    public static String uniqueName(Context ctx, String wanted, String exceptId) {
        String base = wanted.replace('/', '_').trim();
        if (base.isEmpty()) base = "share"; //$NON-NLS-1$
        String name = base;
        int n = 2;
        while (true) {
            RemoteShare other = findByName(ctx, name);
            if (other == null || other.id.equals(exceptId)) return name;
            name = base + " (" + (n++) + ")"; //$NON-NLS-1$ //$NON-NLS-2$
        }
    }
}
