package com.cyanogenmod.filemanager.ftpserver;

import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.net.SocketException;
import java.util.Collections;

/** The phone's addresses on local networks (Wi-Fi, hotspot, USB, Ethernet, Bluetooth). */
final class FtpAddresses {

    /** What Android names those interfaces; mobile data's (rmnet and others) aren't here */
    private static final String[] LOCAL = {"wlan", "swlan", "softap", "ap", "p2p", "eth", //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$ //$NON-NLS-5$ //$NON-NLS-6$
            "usb", "rndis", "ncm", "bt-pan", "lo"}; //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$ //$NON-NLS-5$

    private FtpAddresses() {
    }

    private static boolean isLocal(NetworkInterface i) {
        if (i == null) return false;
        for (String s : LOCAL) {
            if (i.getName().startsWith(s)) return true;
        }
        return false;
    }

    static boolean isLocalNetwork(InetAddress a) {
        try {
            return isLocal(NetworkInterface.getByInetAddress(a));
        } catch (SocketException e) {
            return false;
        }
    }

    /** An IPv4 address to reach the phone at, or null */
    static String find() {
        String found = null;
        try {
            for (NetworkInterface i : Collections.list(NetworkInterface.getNetworkInterfaces())) {
                if (!isLocal(i) || i.isLoopback() || !i.isUp()) continue;
                for (InetAddress a : Collections.list(i.getInetAddresses())) {
                    if (!(a instanceof Inet4Address) || a.isLinkLocalAddress()) continue;
                    // Wi-Fi before the others
                    if (found == null || i.getName().startsWith("wlan")) { //$NON-NLS-1$
                        found = a.getHostAddress();
                    }
                }
            }
        } catch (SocketException e) {
            return null;
        }
        return found;
    }
}
