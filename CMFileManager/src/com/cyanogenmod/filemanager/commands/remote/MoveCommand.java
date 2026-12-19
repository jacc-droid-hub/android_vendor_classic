package com.cyanogenmod.filemanager.commands.remote;

import com.cyanogenmod.filemanager.commands.MoveExecutable;
import com.cyanogenmod.filemanager.console.ExecutionException;
import com.cyanogenmod.filemanager.console.NoSuchFileOrDirectory;
import com.cyanogenmod.filemanager.console.remote.RemoteConsole;
import com.cyanogenmod.filemanager.model.MountPoint;
import com.cyanogenmod.filemanager.util.FileHelper;

import java.io.File;
import java.io.IOException;

/** Moves or renames on, to or from network shares */
public class MoveCommand extends Program implements MoveExecutable {

    private final String mSrc;
    private final String mDst;

    public MoveCommand(RemoteConsole console, String src, String dst) {
        super(console);
        mSrc = src;
        mDst = dst;
    }

    @Override
    public Boolean getResult() {
        return Boolean.TRUE;
    }

    @Override
    public void execute() throws NoSuchFileOrDirectory, ExecutionException {
        try {
            if (getConsole().isRemoteResource(mSrc) && getConsole().isRemoteResource(mDst)
                    && getConsole().file(mSrc).isSameShare(getConsole().file(mDst))) {
                // Within one share the server renames it
                getConsole().file(mSrc).renameTo(getConsole().file(mDst));
                return;
            }
            Transfer.copy(getConsole(), mSrc, mDst, getBufferSize());
            if (getConsole().isRemoteResource(mSrc)) {
                getConsole().file(mSrc).delete();
            } else if (!FileHelper.deleteFileOrFolder(new File(mSrc))) {
                throw new ExecutionException("copied, but can't delete " + mSrc); //$NON-NLS-1$
            }
        } catch (IOException e) {
            throw new ExecutionException(e.getMessage(), e);
        }
    }

    @Override
    public MountPoint getSrcWritableMountPoint() {
        return null;
    }

    @Override
    public MountPoint getDstWritableMountPoint() {
        return null;
    }
}
