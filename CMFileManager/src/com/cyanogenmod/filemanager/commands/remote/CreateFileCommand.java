package com.cyanogenmod.filemanager.commands.remote;

import com.cyanogenmod.filemanager.commands.CreateFileExecutable;
import com.cyanogenmod.filemanager.console.ExecutionException;
import com.cyanogenmod.filemanager.console.NoSuchFileOrDirectory;
import com.cyanogenmod.filemanager.console.remote.RemoteConsole;
import com.cyanogenmod.filemanager.console.remote.RemoteFile;
import com.cyanogenmod.filemanager.model.MountPoint;

import java.io.IOException;

/** Creates an empty file on a network share */
public class CreateFileCommand extends Program implements CreateFileExecutable {

    private final String mPath;

    public CreateFileCommand(RemoteConsole console, String path) {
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
            // Like the other consoles: an existing file is fine (the editor creates the
            // file before writing it), only a folder in the way is an error
            if (f.exists()) {
                if (!f.isFile()) {
                    throw new ExecutionException(
                            "the path exists but is not a file"); //$NON-NLS-1$
                }
                return;
            }
            f.createNewFile();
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
