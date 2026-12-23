package com.cyanogenmod.filemanager.ftpserver;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Environment;

import java.security.SecureRandom;

/** The FTP server's settings, in a file of their own. */
public final class FtpServerSettings {

    public static final String PREFS = "ftp_server"; //$NON-NLS-1$
    public static final String KEY_USER = "user"; //$NON-NLS-1$
    public static final String KEY_PASSWORD = "password"; //$NON-NLS-1$
    public static final String KEY_PORT = "port"; //$NON-NLS-1$
    public static final String KEY_FOLDER = "folder"; //$NON-NLS-1$
    public static final String KEY_READ_ONLY = "read_only"; //$NON-NLS-1$

    /** 21 is only for the system */
    private static final String DEFAULT_PORT = "2121"; //$NON-NLS-1$

    private FtpServerSettings() {
    }

    public static SharedPreferences get(Context ctx) {
        return ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    /** Fills in what isn't set yet, with a random password */
    public static void setDefaults(Context ctx) {
        SharedPreferences p = get(ctx);
        SharedPreferences.Editor e = p.edit();
        if (!p.contains(KEY_USER)) e.putString(KEY_USER, "android"); //$NON-NLS-1$
        if (!p.contains(KEY_PORT)) e.putString(KEY_PORT, DEFAULT_PORT);
        if (!p.contains(KEY_FOLDER)) {
            e.putString(KEY_FOLDER, Environment.getExternalStorageDirectory().getPath());
        }
        if (!p.contains(KEY_PASSWORD)) {
            // Without the characters that look alike
            String chars = "abcdefghjkmnpqrstuvwxyz23456789"; //$NON-NLS-1$
            SecureRandom r = new SecureRandom();
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < 8; i++) sb.append(chars.charAt(r.nextInt(chars.length())));
            e.putString(KEY_PASSWORD, sb.toString());
        }
        e.apply();
    }
}
