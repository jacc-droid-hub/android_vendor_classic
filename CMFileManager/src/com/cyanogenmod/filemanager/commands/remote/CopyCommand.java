package com.cyanogenmod.filemanager.commands.remote;

import com.cyanogenmod.filemanager.commands.CopyExecutable;
import com.cyanogenmod.filemanager.console.ExecutionException;
import com.cyanogenmod.filemanager.console.NoSuchFileOrDirectory;
import com.cyanogenmod.filemanager.console.remote.RemoteConsole;
import com.cyanogenmod.filemanager.model.MountPoint;
import com.cyanogenmod.filemanager.util.FileHelper;

import java.io.File;
import java.io.IOException;

/** Copies to, from or between network shares */
public class CopyCommand extends Program implements CopyExecutable {

    private final String mSrc;
    private final String mDst;

    public CopyCommand(RemoteConsole console, String src, String dst) {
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
            Transfer.copy(getConsole(), mSrc, mDst, getBufferSize());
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
