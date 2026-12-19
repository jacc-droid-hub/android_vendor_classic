package com.cyanogenmod.filemanager.commands.remote;

import com.cyanogenmod.filemanager.commands.ListExecutable;
import com.cyanogenmod.filemanager.console.ExecutionException;
import com.cyanogenmod.filemanager.console.NoSuchFileOrDirectory;
import com.cyanogenmod.filemanager.console.remote.RemoteConsole;
import com.cyanogenmod.filemanager.console.remote.RemoteFile;
import com.cyanogenmod.filemanager.model.FileSystemObject;
import com.cyanogenmod.filemanager.model.ParentDirectory;
import com.cyanogenmod.filemanager.util.FileHelper;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

/** Lists a folder on a network share, or tells about one file or folder */
public class ListCommand extends Program implements ListExecutable {

    private final String mSrc;
    private final LIST_MODE mMode;
    private final List<FileSystemObject> mFiles = new ArrayList<FileSystemObject>();

    public ListCommand(RemoteConsole console, String src, LIST_MODE mode) {
        super(console);
        mSrc = src;
        mMode = mode;
    }

    @Override
    public List<FileSystemObject> getResult() {
        return mFiles;
    }

    public FileSystemObject getSingleResult() {
        return mFiles.get(0);
    }

    @Override
    public void execute() throws NoSuchFileOrDirectory, ExecutionException {
        RemoteFile f = getConsole().file(mSrc);
        try {
            if (!f.exists()) throw new NoSuchFileOrDirectory(mSrc);
            if (mMode.compareTo(LIST_MODE.DIRECTORY) == 0) {
                for (RemoteFile child : f.listFiles()) {
                    mFiles.add(getConsole().toFso(child));
                }
                if (mSrc.compareTo(FileHelper.ROOT_DIRECTORY) != 0) {
                    mFiles.add(0, new ParentDirectory(new File(mSrc).getParent()));
                }
            } else {
                mFiles.add(getConsole().toFso(f));
            }
        } catch (IOException e) {
            throw new ExecutionException(e.getMessage(), e);
        }
    }
}
