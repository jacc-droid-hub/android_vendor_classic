package com.cyanogenmod.filemanager.commands.remote;

import com.cyanogenmod.filemanager.commands.ParentDirExecutable;
import com.cyanogenmod.filemanager.console.ExecutionException;
import com.cyanogenmod.filemanager.console.NoSuchFileOrDirectory;
import com.cyanogenmod.filemanager.console.remote.RemoteConsole;

import java.io.File;

/** The folder a remote file or folder is in */
public class ParentDirCommand extends Program implements ParentDirExecutable {

    private final String mSrc;
    private String mParentDir;

    public ParentDirCommand(RemoteConsole console, String src) {
        super(console);
        mSrc = src;
    }

    @Override
    public String getResult() {
        return mParentDir;
    }

    @Override
    public void execute() throws NoSuchFileOrDirectory, ExecutionException {
        mParentDir = new File(mSrc).getParent();
    }
}
