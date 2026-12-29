package com.jaccdroid.btinput;

import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothHidDevice;
import android.bluetooth.BluetoothHidDeviceAppSdpSettings;
import android.bluetooth.BluetoothProfile;
import android.content.Context;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;

/**
 * The connection to the other device. Android only lets an app in the foreground be a keyboard, so
 * this lives from the activity's onStart to its onStop. Reports go out in order on one thread.
 */
final class Link {
    static final int OFF = 0;
    static final int UNSUPPORTED = 1;
    static final int STARTING = 2;
    static final int BUSY = 3;
    static final int READY = 4;
    static final int CONNECTING = 5;
    static final int CONNECTED = 6;

    interface Listener {
        void onLinkChanged(int state, BluetoothDevice device, boolean failed);
    }

    private static final int KEY_GAP_MS = 8;
    private static final int PROFILE_TIMEOUT_MS = 5000;

    private final Context mContext;
    private final Listener mListener;
    private final BluetoothAdapter mAdapter = BluetoothAdapter.getDefaultAdapter();
    private final Handler mMain = new Handler(Looper.getMainLooper());
    private HandlerThread mThread;
    private Handler mSender;
    private volatile BluetoothHidDevice mHid;
    private volatile BluetoothDevice mDevice;
    private BluetoothDevice mWanted;
    private int mState = OFF;
    private int mSession;

    // Only touched on the sender thread
    private int mButtons;
    // Movement not sent yet: events come faster than the radio takes them
    private final Object mMoveLock = new Object();
    private float mDx, mDy, mWheel, mPan;
    private boolean mMoveQueued;

    Link(Context context, Listener listener) {
        mContext = context.getApplicationContext();
        mListener = listener;
    }

    int state() {
        return mState;
    }

    void start(BluetoothDevice reconnectTo) {
        stop();
        final int session = mSession;
        mWanted = reconnectTo;
        if (mAdapter == null || !mAdapter.isEnabled()) {
            set(mAdapter == null ? UNSUPPORTED : OFF, null, false);
            return;
        }
        mThread = new HandlerThread("hid");
        mThread.start();
        mSender = new Handler(mThread.getLooper());
        set(STARTING, null, false);
        boolean asked = mAdapter.getProfileProxy(mContext, new BluetoothProfile.ServiceListener() {
            @Override
            public void onServiceConnected(int profile, BluetoothProfile proxy) {
                if (session != mSession) {
                    mAdapter.closeProfileProxy(profile, proxy);
                    return;
                }
                mHid = (BluetoothHidDevice) proxy;
                register(session);
            }

            @Override
            public void onServiceDisconnected(int profile) {
                if (session != mSession) return;
                mHid = null;
                mDevice = null;
                set(OFF, null, false);
            }
        }, BluetoothProfile.HID_DEVICE);
        if (!asked) {
            set(UNSUPPORTED, null, false);
            return;
        }
        // A ROM built without the profile accepts the request but never answers it
        mMain.postDelayed(() -> {
            if (session == mSession && mState == STARTING) {
                set(mHid == null ? UNSUPPORTED : BUSY, null, false);
            }
        }, PROFILE_TIMEOUT_MS);
    }

    private void register(int session) {
        BluetoothHidDeviceAppSdpSettings sdp = new BluetoothHidDeviceAppSdpSettings(
                mContext.getString(R.string.app_name),
                mContext.getString(R.string.device_description), "Android",
                BluetoothHidDevice.SUBCLASS1_COMBO, Hid.DESCRIPTOR);
        mHid.registerApp(sdp, null, null, mMain::post, new BluetoothHidDevice.Callback() {
            @Override
            public void onAppStatusChanged(BluetoothDevice plugged, boolean registered) {
                if (session != mSession) return;
                if (!registered) {
                    mDevice = null;
                    set(BUSY, null, false);
                    return;
                }
                set(READY, null, false);
                if (mWanted != null) connect(mWanted);
            }

            @Override
            public void onConnectionStateChanged(BluetoothDevice device, int state) {
                if (session != mSession) return;
                if (state == BluetoothProfile.STATE_CONNECTED) {
                    mDevice = device;
                    set(CONNECTED, device, false);
                } else if (state == BluetoothProfile.STATE_CONNECTING) {
                    set(CONNECTING, device, false);
                } else if (state == BluetoothProfile.STATE_DISCONNECTED) {
                    boolean failed = mState == CONNECTING;
                    mDevice = null;
                    set(READY, null, failed);
                }
            }

            @Override
            public void onGetReport(BluetoothDevice device, byte type, byte id, int size) {
                if (session != mSession || mHid == null) return;
                int length = id == Hid.KEYBOARD ? 8 : id == Hid.MOUSE ? 5 : id == Hid.MEDIA ? 1 : 0;
                if (type != BluetoothHidDevice.REPORT_TYPE_INPUT || length == 0) {
                    mHid.reportError(device, BluetoothHidDevice.ERROR_RSP_INVALID_RPT_ID);
                } else {
                    mHid.replyReport(device, type, id, new byte[length]);
                }
            }

            @Override
            public void onSetReport(BluetoothDevice device, byte type, byte id, byte[] data) {
                if (session != mSession || mHid == null) return;
                mHid.reportError(device, BluetoothHidDevice.ERROR_RSP_SUCCESS);
            }
        });
    }

    void connect(BluetoothDevice device) {
        if (mHid == null || mState != READY) return;
        final int session = mSession;
        set(CONNECTING, device, false);
        if (!mHid.connect(device)) {
            set(READY, null, true);
            return;
        }
        mMain.postDelayed(() -> {
            if (session == mSession && mState == CONNECTING) {
                if (mHid != null) mHid.disconnect(device);
                set(READY, null, true);
            }
        }, 15000);
    }

    void disconnect() {
        if (mHid != null && mDevice != null) mHid.disconnect(mDevice);
    }

    void stop() {
        mSession++;
        final BluetoothHidDevice hid = mHid;
        final BluetoothDevice device = mDevice;
        final HandlerThread thread = mThread;
        mHid = null;
        mDevice = null;
        mState = OFF;
        if (thread == null) return;
        // Let go of every key before leaving, or the other side keeps repeating it
        mSender.post(() -> {
            mButtons = 0;
            if (hid != null) {
                if (device != null) {
                    hid.sendReport(device, Hid.KEYBOARD, new byte[8]);
                    hid.sendReport(device, Hid.MOUSE, new byte[5]);
                    hid.sendReport(device, Hid.MEDIA, new byte[1]);
                }
                hid.unregisterApp();
                mAdapter.closeProfileProxy(BluetoothProfile.HID_DEVICE, hid);
            }
        });
        thread.quitSafely();
        mThread = null;
        mSender = null;
    }

    private void set(int state, BluetoothDevice device, boolean failed) {
        mState = state;
        mListener.onLinkChanged(state, device, failed);
    }

    private void send(int id, byte... data) {
        BluetoothHidDevice hid = mHid;
        BluetoothDevice device = mDevice;
        if (hid != null && device != null) hid.sendReport(device, id, data);
    }

    private void post(Runnable r) {
        if (mSender != null && mDevice != null) mSender.post(r);
    }

    private static void pause() {
        try {
            Thread.sleep(KEY_GAP_MS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    /** Presses and lets go of one key. */
    void key(int modifiers, int usage) {
        post(() -> {
            send(Hid.KEYBOARD, (byte) modifiers, (byte) 0, (byte) usage,
                    (byte) 0, (byte) 0, (byte) 0, (byte) 0, (byte) 0);
            pause();
            send(Hid.KEYBOARD, new byte[8]);
            pause();
        });
    }

    void media(int bit) {
        post(() -> {
            send(Hid.MEDIA, (byte) bit);
            pause();
            send(Hid.MEDIA, (byte) 0);
        });
    }

    void button(int bit, boolean down) {
        post(() -> {
            flushMove();
            mButtons = down ? mButtons | bit : mButtons & ~bit;
            send(Hid.MOUSE, (byte) mButtons, (byte) 0, (byte) 0, (byte) 0, (byte) 0);
            pause();
        });
    }

    void click(int bit) {
        button(bit, true);
        button(bit, false);
    }

    void move(float dx, float dy, float wheel, float pan) {
        synchronized (mMoveLock) {
            mDx += dx;
            mDy += dy;
            mWheel += wheel;
            mPan += pan;
            if (mMoveQueued || mSender == null || mDevice == null) return;
            mMoveQueued = true;
        }
        mSender.post(() -> {
            synchronized (mMoveLock) {
                mMoveQueued = false;
            }
            flushMove();
        });
    }

    void clearMove() {
        synchronized (mMoveLock) {
            mDx = mDy = mWheel = mPan = 0;
            mMoveQueued = false;
        }
    }

    private void flushMove() {
        while (mDevice != null) {
            int x, y, w, p;
            synchronized (mMoveLock) {
                x = step(mDx);
                y = step(mDy);
                w = step(mWheel);
                p = step(mPan);
                mDx -= x;
                mDy -= y;
                mWheel -= w;
                mPan -= p;
            }
            if ((x | y | w | p) == 0) return;
            send(Hid.MOUSE, (byte) mButtons, (byte) x, (byte) y, (byte) w, (byte) p);
        }
    }

    private static int step(float v) {
        return (int) Math.max(-127, Math.min(127, v));
    }
}
