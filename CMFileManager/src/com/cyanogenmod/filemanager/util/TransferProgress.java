package com.cyanogenmod.filemanager.util;

/**
 * How far the running file transfer is, for the progress dialog. Transfers the app does
 * itself (network shares) count their bytes here; one transfer at a time.
 */
public final class TransferProgress {

    /** Nothing known: hide the bar */
    public static final float UNKNOWN = -1f;
    /** Running, but how far can't be told: animate the bar */
    public static final float INDETERMINATE = -2f;

    private static volatile boolean sActive;
    private static volatile long sTotal;
    private static volatile long sDone;

    private TransferProgress() {
    }

    /** Starts counting; total &lt;= 0 if not known */
    public static void begin(long total) {
        sTotal = total;
        sDone = 0;
        sActive = true;
    }

    public static void add(long bytes) {
        sDone += bytes;
    }

    public static void end() {
        sActive = false;
    }

    /** {done, total} of the running transfer, or null */
    public static long[] bytes() {
        if (!sActive || sTotal <= 0) return null;
        return new long[] {sDone, sTotal};
    }

    /** 0..1, or UNKNOWN / INDETERMINATE */
    public static float fraction() {
        if (!sActive) return UNKNOWN;
        long total = sTotal;
        if (total <= 0) return INDETERMINATE;
        return Math.min(1f, (float) sDone / total);
    }
}
