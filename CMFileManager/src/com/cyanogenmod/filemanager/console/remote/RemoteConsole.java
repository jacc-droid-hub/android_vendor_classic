/*
 * Copyright (C) 2014 The CyanogenMod Project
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

package com.cyanogenmod.filemanager.console.remote;

import android.content.Context;
import android.os.Looper;
import android.util.Log;

import com.cyanogenmod.filemanager.commands.Executable;
import com.cyanogenmod.filemanager.commands.ExecutableFactory;
import com.cyanogenmod.filemanager.commands.remote.Program;
import com.cyanogenmod.filemanager.commands.remote.RemoteExecutableFactory;
import com.cyanogenmod.filemanager.console.CommandNotFoundException;
import com.cyanogenmod.filemanager.console.ConsoleAllocException;
import com.cyanogenmod.filemanager.console.ExecutionException;
import com.cyanogenmod.filemanager.console.InsufficientPermissionsException;
import com.cyanogenmod.filemanager.console.NoSuchFileOrDirectory;
import com.cyanogenmod.filemanager.console.OperationTimeoutException;
import com.cyanogenmod.filemanager.console.ReadOnlyFilesystemException;
import com.cyanogenmod.filemanager.console.VirtualMountPointConsole;
import com.cyanogenmod.filemanager.commands.MountExecutable;
import com.cyanogenmod.filemanager.model.Directory;
import com.cyanogenmod.filemanager.model.DiskUsage;
import com.cyanogenmod.filemanager.model.FileSystemObject;
import com.cyanogenmod.filemanager.model.Group;
import com.cyanogenmod.filemanager.model.Identity;
import com.cyanogenmod.filemanager.model.MountPoint;
import com.cyanogenmod.filemanager.model.Permissions;
import com.cyanogenmod.filemanager.model.RegularFile;
import com.cyanogenmod.filemanager.model.User;
import com.cyanogenmod.filemanager.util.AIDHelper;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;

/**
 * Network shares. The saved shares are folders under the remote storage mount point; the
 * commands in commands/remote run against them through a RemoteBackend.
 */
public class RemoteConsole extends VirtualMountPointConsole {

    private static final String TAG = "RemoteConsole"; //$NON-NLS-1$

    private static RemoteConsole sConsole;

    /** Longest the UI thread waits on the network; Android calls an app frozen after 5 s */
    private static final long MAX_UI_WAIT_MS = 4000L;

    private final int mBufferSize;
    private final Identity mIdentity;

    public static synchronized RemoteConsole getInstance(Context ctx, int bufferSize) {
        if (sConsole == null) {
            sConsole = new RemoteConsole(ctx.getApplicationContext(), bufferSize);
        }
        return sConsole;
    }

    /** The console if the app has set it up, else null */
    public static synchronized RemoteConsole peekInstance() {
        return sConsole;
    }

    /** The list of saved shares, e.g. /storage/remote */
    public String getMountPointPath() {
        return getVirtualMountPoint().getAbsolutePath();
    }

    /** Whether a path is the folder of a saved share (directly in the list of shares) */
    public boolean isShareRoot(String path) {
        return isRemoteResource(path) && file(path).isShareRoot();
    }

    /** The saved share a path is on, or null */
    public RemoteShare getShare(String path) {
        return isRemoteResource(path) ? file(path).getShare() : null;
    }

    private RemoteConsole(Context ctx, int bufferSize) {
        super(ctx);
        mBufferSize = bufferSize;
        mIdentity = AIDHelper.createVirtualIdentity();
    }

    @Override
    public String getName() {
        return "Remote"; //$NON-NLS-1$
    }

    @Override
    public boolean isSecure() {
        return false;
    }

    @Override
    public boolean isRemote() {
        return true;
    }

    @Override
    public boolean isMounted() {
        // Always there; each share connects when it's first used
        return true;
    }

    @Override
    public boolean unmount() {
        for (RemoteShare s : RemoteShare.getAll(getCtx())) {
            RemoteBackends.drop(s);
        }
        return true;
    }

    @Override
    public List<MountPoint> getMountPoints() {
        List<MountPoint> mountPoints = new ArrayList<MountPoint>();
        mountPoints.add(new MountPoint(getVirtualMountPoint().getAbsolutePath(),
                "remote", "smb", MountExecutable.READWRITE, 0, 0, false, true)); //$NON-NLS-1$ //$NON-NLS-2$
        return mountPoints;
    }

    @Override
    public List<DiskUsage> getDiskUsage() {
        return new ArrayList<DiskUsage>();
    }

    @Override
    public DiskUsage getDiskUsage(String path) {
        if (!isRemoteResource(path)) return null;
        RemoteFile f = file(path);
        if (f.isMountPoint()) return null;
        long[] space = f.getSpace();
        if (space == null) return null;
        return new DiskUsage(path, space[0], space[0] - space[1], space[1]);
    }

    @Override
    public String getMountPointName() {
        return "remote"; //$NON-NLS-1$
    }

    @Override
    public ExecutableFactory getExecutableFactory() {
        return new RemoteExecutableFactory(this);
    }

    /** Whether a path in the app is on remote storage */
    public boolean isRemoteResource(String path) {
        return RemoteFile.isRemotePath(getVirtualMountPoint().getAbsolutePath(), path);
    }

    /** The remote file or folder for a path in the app */
    public RemoteFile file(String path) {
        return new RemoteFile(getCtx(), getVirtualMountPoint().getAbsolutePath(), path);
    }

    /** The app's model of a remote file or folder */
    public FileSystemObject toFso(RemoteFile f) {
        User user = mIdentity.getUser();
        Group group = mIdentity.getGroup();
        long modified = 0;
        boolean dir = true;
        long size = 0;
        try {
            dir = f.isDirectory();
            modified = f.lastModified();
            size = f.length();
        } catch (IOException e) {
            // Show what we have
        }
        if (modified <= 0) modified = System.currentTimeMillis();
        Date date = new Date(modified);
        FileSystemObject fso = dir
                ? new Directory(f.getName(), f.getParent(), user, group,
                        Permissions.createDefaultFolderPermissions(), date, date, date)
                : new RegularFile(f.getName(), f.getParent(), user, group,
                        Permissions.createDefaultFilePermissions(), size, date, date, date);
        fso.setRemote(true);
        return fso;
    }

    @Override
    public void execute(Executable executable, Context ctx)
            throws ConsoleAllocException, InsufficientPermissionsException, NoSuchFileOrDirectory,
            OperationTimeoutException, ExecutionException, CommandNotFoundException,
            ReadOnlyFilesystemException {
        if (!(executable instanceof Program)) {
            throw new CommandNotFoundException("executable is not a program"); //$NON-NLS-1$
        }
        final Program program = (Program) executable;
        program.setBufferSize(mBufferSize);
        program.setTrace(isTrace());
        if (program.isAsynchronous()) {
            new Thread() {
                @Override
                public void run() {
                    try {
                        program.execute();
                    } catch (Exception e) {
                        Log.w(TAG, "Remote command failed: " + program.getClass(), e); //$NON-NLS-1$
                    }
                }
            }.start();
        } else if (Looper.myLooper() == Looper.getMainLooper()) {
            // Some app code asks for file info on the UI thread, where Android forbids the
            // network: do it on a worker thread and wait for it, but not long enough for
            // an "app isn't responding" dialog (a lost network takes 15 s to notice)
            final Exception[] error = new Exception[1];
            Thread t = new Thread("RemoteSync") { //$NON-NLS-1$
                @Override
                public void run() {
                    try {
                        program.execute();
                    } catch (Exception e) {
                        error[0] = e;
                    }
                }
            };
            t.start();
            try {
                t.join(MAX_UI_WAIT_MS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new ExecutionException("interrupted", e); //$NON-NLS-1$
            }
            if (t.isAlive()) {
                Log.w(TAG, "Gave up waiting on the UI thread for " //$NON-NLS-1$
                        + program.getClass().getSimpleName());
                throw new OperationTimeoutException(MAX_UI_WAIT_MS,
                        program.getClass().getSimpleName());
            }
            Exception e = error[0];
            if (e instanceof NoSuchFileOrDirectory) throw (NoSuchFileOrDirectory) e;
            if (e instanceof ExecutionException) throw (ExecutionException) e;
            if (e instanceof CommandNotFoundException) throw (CommandNotFoundException) e;
            if (e instanceof InsufficientPermissionsException) {
                throw (InsufficientPermissionsException) e;
            }
            if (e instanceof ReadOnlyFilesystemException) throw (ReadOnlyFilesystemException) e;
            if (e != null) throw new ExecutionException(e.getMessage(), e);
        } else {
            program.execute();
        }
    }
}
