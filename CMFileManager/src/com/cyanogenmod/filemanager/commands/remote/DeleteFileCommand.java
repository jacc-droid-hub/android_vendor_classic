package com.cyanogenmod.filemanager.commands.remote;

import com.cyanogenmod.filemanager.commands.DeleteFileExecutable;
import com.cyanogenmod.filemanager.console.ExecutionException;
import com.cyanogenmod.filemanager.console.NoSuchFileOrDirectory;
import com.cyanogenmod.filemanager.console.remote.RemoteConsole;
import com.cyanogenmod.filemanager.console.remote.RemoteFile;
import com.cyanogenmod.filemanager.model.MountPoint;

import java.io.IOException;

/** Deletes a file on a network share */
public class DeleteFileCommand extends Program implements DeleteFileExecutable {

    private final String mPath;

    public DeleteFileCommand(RemoteConsole console, String path) {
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
            if (f.isDirectory()) {
                throw new ExecutionException("the path exists but is a folder"); //$NON-NLS-1$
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
