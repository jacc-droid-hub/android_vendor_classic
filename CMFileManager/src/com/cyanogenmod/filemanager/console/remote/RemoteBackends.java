package com.cyanogenmod.filemanager.console.remote;

import java.util.HashMap;
import java.util.Map;

/** Keeps one backend, with its open connections, per saved share. */
public final class RemoteBackends {

    private static final Map<String, RemoteBackend> sBackends =
            new HashMap<String, RemoteBackend>();

    private RemoteBackends() {
    }

    static RemoteBackend create(RemoteShare share) {
        if (share.isFtp()) return new FtpBackend(share);
        if (share.isSftp()) return new SftpBackend(share);
        if (share.isWebDav()) return new WebDavBackend(share);
        return new SmbBackend(share);
    }

    static RemoteBackend get(RemoteShare share) {
        synchronized (sBackends) {
            RemoteBackend b = sBackends.get(share.id);
            if (b == null) {
                b = create(share);
                sBackends.put(share.id, b);
            }
            return b;
        }
    }

    /** Closes a share's connections (it was removed, or its settings changed) */
    public static void drop(RemoteShare share) {
        RemoteBackend b;
        synchronized (sBackends) {
            b = sBackends.remove(share.id);
        }
        if (b != null) b.close();
    }

    /** Connects and logs in with settings that aren't saved yet */
    public static void test(RemoteShare share) throws java.io.IOException {
        RemoteBackend b = create(share);
        try {
            b.test();
        } finally {
            b.close();
        }
    }
}
