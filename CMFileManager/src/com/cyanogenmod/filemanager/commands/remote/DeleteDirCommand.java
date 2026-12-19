package com.cyanogenmod.filemanager.commands.remote;

import com.cyanogenmod.filemanager.commands.DeleteDirExecutable;
import com.cyanogenmod.filemanager.console.ExecutionException;
import com.cyanogenmod.filemanager.console.NoSuchFileOrDirectory;
import com.cyanogenmod.filemanager.console.remote.RemoteConsole;
import com.cyanogenmod.filemanager.console.remote.RemoteFile;
import com.cyanogenmod.filemanager.model.MountPoint;

import java.io.IOException;

/** Deletes a folder on a network share, with what is in it */
public class DeleteDirCommand extends Program implements DeleteDirExecutable {

    private final String mPath;

    public DeleteDirCommand(RemoteConsole console, String path) {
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
            if (!f.exists()) throw new NoSuchFileOrDirectory(mPath);
            if (!f.isDirectory()) {
                throw new ExecutionException("the path exists but is not a folder"); //$NON-NLS-1$
            }
            f.delete();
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
