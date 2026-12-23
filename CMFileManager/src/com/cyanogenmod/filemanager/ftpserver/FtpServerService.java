package com.cyanogenmod.filemanager.ftpserver;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.media.MediaScannerConnection;
import android.net.wifi.WifiManager;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import android.preference.PreferenceActivity;
import android.util.Log;
import android.widget.Toast;

import com.cyanogenmod.filemanager.R;
import com.cyanogenmod.filemanager.activities.preferences.FtpServerPreferenceFragment;
import com.cyanogenmod.filemanager.activities.preferences.SettingsPreferences;

import java.io.File;
import java.io.IOException;

/** Runs the FTP server, with a notification to see and stop it. */
public class FtpServerService extends Service implements FtpServer.Listener {

    /** Sent inside the app when the server starts or stops */
    public static final String ACTION_CHANGED =
            "com.cyanogenmod.filemanager.FTP_SERVER_CHANGED"; //$NON-NLS-1$

    private static final String TAG = "FtpServerService"; //$NON-NLS-1$
    private static final String ACTION_STOP = "stop"; //$NON-NLS-1$
    private static final String CHANNEL = "ftp_server"; //$NON-NLS-1$
    private static final int NOTIFICATION_ID = 2121;

    private static FtpServerService sRunning;

    private final Handler mHandler = new Handler(Looper.getMainLooper());
    private FtpServer mServer;
    private PowerManager.WakeLock mWakeLock;
    private WifiManager.WifiLock mWifiLock;

    public static boolean isRunning() {
        return sRunning != null;
    }

    public static void start(Context ctx) {
        ctx.startForegroundService(new Intent(ctx, FtpServerService.class));
    }

    public static void stop(Context ctx) {
        ctx.stopService(new Intent(ctx, FtpServerService.class));
    }

    /** ftp://address:port for the running server, or null without a local network */
    public static String getAddress(Context ctx) {
        String a = FtpAddresses.find();
        return a == null ? null : "ftp://" + a + ":" //$NON-NLS-1$ //$NON-NLS-2$
                + FtpServerSettings.get(ctx).getString(FtpServerSettings.KEY_PORT, ""); //$NON-NLS-1$
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public void onCreate() {
        super.onCreate();
        NotificationChannel ch = new NotificationChannel(CHANNEL,
                getString(R.string.pref_ftp_server), NotificationManager.IMPORTANCE_LOW);
        ch.setShowBadge(false);
        getSystemService(NotificationManager.class).createNotificationChannel(ch);
        mWakeLock = getSystemService(PowerManager.class).newWakeLock(
                PowerManager.PARTIAL_WAKE_LOCK, "CMFileManager:ftp"); //$NON-NLS-1$
        mWakeLock.setReferenceCounted(false);
        mWifiLock = ((WifiManager) getApplicationContext().getSystemService(WIFI_SERVICE))
                .createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "CMFileManager:ftp"); //$NON-NLS-1$
        mWifiLock.setReferenceCounted(false);
    }

    private Notification notification() {
        PendingIntent open = PendingIntent.getActivity(this, 0,
                new Intent(this, SettingsPreferences.class)
                        .putExtra(PreferenceActivity.EXTRA_SHOW_FRAGMENT,
                                FtpServerPreferenceFragment.class.getName())
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                PendingIntent.FLAG_UPDATE_CURRENT);
        PendingIntent stop = PendingIntent.getService(this, 1,
                new Intent(this, FtpServerService.class).setAction(ACTION_STOP),
                PendingIntent.FLAG_UPDATE_CURRENT);
        String address = getAddress(this);
        return new Notification.Builder(this, CHANNEL)
                .setSmallIcon(R.drawable.ic_holo_light_remote)
                .setContentTitle(getString(R.string.ftp_server_notification))
                .setContentText(address != null ? address
                        : getString(R.string.ftp_server_no_network))
                .setContentIntent(open)
                .setOngoing(true)
                .setShowWhen(false)
                .addAction(new Notification.Action.Builder(null,
                        getString(R.string.ftp_server_stop), stop).build())
                .build();
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        startForeground(NOTIFICATION_ID, notification());
        if (intent != null && ACTION_STOP.equals(intent.getAction())) {
            stopSelf();
            return START_NOT_STICKY;
        }
        if (mServer != null) return START_NOT_STICKY;
        FtpServerSettings.setDefaults(this);
        SharedPreferences p = FtpServerSettings.get(this);
        try {
            mServer = new FtpServer(new File(p.getString(FtpServerSettings.KEY_FOLDER, "")), //$NON-NLS-1$
                    Integer.parseInt(p.getString(FtpServerSettings.KEY_PORT, "")), //$NON-NLS-1$
                    p.getString(FtpServerSettings.KEY_USER, ""), //$NON-NLS-1$
                    p.getString(FtpServerSettings.KEY_PASSWORD, ""), //$NON-NLS-1$
                    p.getBoolean(FtpServerSettings.KEY_READ_ONLY, false), this);
            mServer.start();
        } catch (IOException | NumberFormatException e) {
            Log.w(TAG, "Can't start", e); //$NON-NLS-1$
            mServer = null;
            failed(e);
            return START_NOT_STICKY;
        }
        sRunning = this;
        sendChanged();
        return START_NOT_STICKY;
    }

    private void failed(Exception e) {
        Toast.makeText(this, getString(R.string.ftp_server_failed, e.getMessage()),
                Toast.LENGTH_LONG).show();
        stopSelf();
        sendChanged();
    }

    private void sendChanged() {
        sendBroadcast(new Intent(ACTION_CHANGED).setPackage(getPackageName()));
    }

    @Override
    public void onDestroy() {
        sRunning = null;
        if (mServer != null) {
            final FtpServer s = mServer;
            mServer = null;
            // Closing connections counts as network use, not for this thread
            new Thread("FtpServerStop") { //$NON-NLS-1$
                @Override
                public void run() {
                    s.stop();
                }
            }.start();
        }
        mHandler.removeCallbacksAndMessages(null);
        mWakeLock.release();
        mWifiLock.release();
        sendChanged();
        super.onDestroy();
    }

    // ---- From the server's threads

    @Override
    public void onClients(final int count) {
        mHandler.post(new Runnable() {
            @Override
            public void run() {
                if (sRunning == null) return;
                // Only stay awake while someone is connected
                if (count > 0) {
                    mWakeLock.acquire();
                    mWifiLock.acquire();
                } else {
                    mWakeLock.release();
                    mWifiLock.release();
                }
            }
        });
    }

    @Override
    public void onChanged(File file) {
        // So pictures and music show up in their apps
        MediaScannerConnection.scanFile(this, new String[] {file.getPath()}, null, null);
    }

    @Override
    public void onFailed(final IOException e) {
        mHandler.post(new Runnable() {
            @Override
            public void run() {
                failed(e);
            }
        });
    }
}
