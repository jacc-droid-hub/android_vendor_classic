/*
 * Copyright (C) 2012 The CyanogenMod Project
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package com.cyanogenmod.filemanager.commands.remote;

import android.os.Looper;
import android.util.Log;

import com.cyanogenmod.filemanager.commands.AsyncResultListener;
import com.cyanogenmod.filemanager.commands.WriteExecutable;
import com.cyanogenmod.filemanager.console.ExecutionException;
import com.cyanogenmod.filemanager.console.NoSuchFileOrDirectory;
import com.cyanogenmod.filemanager.console.remote.RemoteConsole;

import com.cyanogenmod.filemanager.console.remote.RemoteFile;

import java.io.BufferedOutputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;

/**
 * A class for write data to disk.<br/>
 * <br/>
 * User MUST call the {@link #createOutputStream()} to get the output stream where
 * write the data.<br/>. When no more exist then user MUST call the onEnd method
 * of the asynchronous listener.<br/>
 */
public class WriteCommand extends Program implements WriteExecutable {

    private static final String TAG = "WriteCommand"; //$NON-NLS-1$

    private final String mFile;
    private BufferedOutputStream mBuffer;
    private ByteArrayOutputStream mData;
    private final AsyncResultListener mAsyncResultListener;

    private boolean mCancelled;
    private final Object mSync = new Object();

    private static final long TIMEOUT = 1000L;

    private final Object mWriteSync = new Object();
    private boolean mReady;

    /**
     * Constructor of <code>WriteCommand</code>.
     *
     * @param console The current console
     * @param file The file where to write the data
     * @param asyncResultListener The partial result listener
     */
    public WriteCommand(RemoteConsole console, String file,
            AsyncResultListener asyncResultListener) {
        super(console);
        this.mFile = file;
        this.mAsyncResultListener = asyncResultListener;
        this.mCancelled = false;
        this.mReady = false;
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public boolean isAsynchronous() {
        return true;
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public OutputStream createOutputStream() throws IOException {
        // Wait until command is ready
        synchronized (this.mWriteSync) {
            if (!this.mReady) {
                try {
                    this.mWriteSync.wait(TIMEOUT);
                } catch (Exception e) {/**NON BLOCK**/}
            }
        }
        // Collect the data here and send it to the server in end(): callers (the
        // editor) write on the main thread, where network access isn't allowed
        this.mData = new ByteArrayOutputStream();
        this.mBuffer = new BufferedOutputStream(this.mData, getBufferSize());
        return this.mBuffer;
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public void execute() throws NoSuchFileOrDirectory, ExecutionException {
        // createOutputStream() waits on mWriteSync for this; notifying mSync instead
        // left every write waiting out the full timeout first
        synchronized (this.mWriteSync) {
            this.mReady = true;
            this.mWriteSync.notifyAll();
        }

        if (isTrace()) {
            Log.v(TAG,
                    String.format("Writing file %s", this.mFile)); //$NON-NLS-1$

        }
        if (this.mAsyncResultListener != null) {
            this.mAsyncResultListener.onAsyncStart();
        }

        // Wait the finalization
        try {
            synchronized (this.mSync) {
                this.mSync.wait();
            }
        } catch (Throwable _throw) {/**NON BLOCK**/}

        if (this.mAsyncResultListener != null) {
            this.mAsyncResultListener.onAsyncEnd(this.mCancelled);
        }
        if (this.mAsyncResultListener != null) {
            this.mAsyncResultListener.onAsyncExitCode(0);
        }

        if (isTrace()) {
            Log.v(TAG, "Result: OK"); //$NON-NLS-1$
        }
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public boolean isCancelled() {
        synchronized (this.mSync) {
            return this.mCancelled;
        }
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public boolean cancel() {
        closeBuffer();
        this.mCancelled = true;
        try {
            synchronized (this.mSync) {
                this.mSync.notify();
            }
        } catch (Throwable _throw) {/**NON BLOCK**/}
        return true;
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public boolean end() {
        closeBuffer();
        boolean ok = upload();
        try {
            synchronized (this.mSync) {
                this.mSync.notify();
            }
        } catch (Throwable _throw) {/**NON BLOCK**/}
        return ok;
    }

    /**
     * Method that close the buffer
     */
    /** Sends the collected data to the server, off the main thread, and waits for it. */
    private boolean upload() {
        if (this.mData == null || this.mCancelled) {
            return false;
        }
        final byte[] bytes = this.mData.toByteArray();
        this.mData = null;
        final IOException[] error = new IOException[1];
        Runnable send = new Runnable() {
            @Override
            public void run() {
                try {
                    OutputStream os = getConsole().file(mFile).openOutputStream();
                    try {
                        os.write(bytes);
                    } finally {
                        os.close();
                    }
                } catch (IOException e) {
                    error[0] = e;
                }
            }
        };
        if (Looper.myLooper() == Looper.getMainLooper()) {
            Thread t = new Thread(send, "RemoteWrite"); //$NON-NLS-1$
            t.start();
            try {
                t.join();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                error[0] = new IOException("interrupted"); //$NON-NLS-1$
            }
        } else {
            send.run();
        }
        if (error[0] != null) {
            Log.e(TAG, "Write to " + mFile + " failed", error[0]); //$NON-NLS-1$ //$NON-NLS-2$
            if (this.mAsyncResultListener != null) {
                this.mAsyncResultListener.onException(error[0]);
            }
            return false;
        }
        return true;
    }

    private void closeBuffer() {
        try {
            if (this.mBuffer != null) {
                this.mBuffer.close();
            }
        } catch (Exception ex) {/**NON BLOCK**/}
        try {
            Thread.yield();
        } catch (Exception ex) {/**NON BLOCK**/}
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public void setOnEndListener(OnEndListener onEndListener) {
        //Ignore. Java console don't use this
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public void setOnCancelListener(OnCancelListener onCancelListener) {
        //Ignore. Java console don't use this
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public boolean isCancellable() {
        return true;
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public AsyncResultListener getAsyncResultListener() {
        return this.mAsyncResultListener;
    }
}
