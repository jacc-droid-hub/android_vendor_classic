package com.cyanogenmod.filemanager.commands.remote;

import com.cyanogenmod.filemanager.commands.CreateDirExecutable;
import com.cyanogenmod.filemanager.console.ExecutionException;
import com.cyanogenmod.filemanager.console.NoSuchFileOrDirectory;
import com.cyanogenmod.filemanager.console.remote.RemoteConsole;
import com.cyanogenmod.filemanager.console.remote.RemoteFile;
import com.cyanogenmod.filemanager.model.MountPoint;

import java.io.IOException;

/** Creates a folder on a network share */
public class CreateDirCommand extends Program implements CreateDirExecutable {

    private final String mPath;

    public CreateDirCommand(RemoteConsole console, String path) {
        super(console);
        mPath = path;
    }

    @Override
    public Boolean getResult() {
        return Boolean.TRUE;
    }

    @Override
    public void execute() throws NoSuchFileOrDirectory, ExecutionException {
        RemoteFile f = getConsole().file(mPath);
        try {
            if (f.exists()) {
                if (!f.isDirectory()) {
                    throw new ExecutionException("the path exists but is not a folder"); //$NON-NLS-1$
                }
                return;
            }
            f.mkdir();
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
