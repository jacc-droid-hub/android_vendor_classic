package com.cyanogenmod.filemanager.commands.shell;

import com.cyanogenmod.filemanager.console.CommandNotFoundException;
import com.cyanogenmod.filemanager.console.ExecutionException;
import com.cyanogenmod.filemanager.console.InsufficientPermissionsException;

import java.text.ParseException;

/** Reads the SELinux context of a file with ls -Z, for files only root can look at. */
public class SelinuxContextCommand extends SyncResultProgram {

    private static final String ID = "selinuxcontext"; //$NON-NLS-1$

    private String mContext;

    public SelinuxContextCommand(String path) throws InvalidCommandDefinitionException {
        super(ID, path);
    }

    @Override
    public void parse(String in, String err) throws ParseException {
        // "u:object_r:type:s0 /the/path"
        String s = in == null ? "" : in.trim(); //$NON-NLS-1$
        int end = s.indexOf(' ');
        if (end > 0 && s.lastIndexOf(':', end) > 0) mContext = s.substring(0, end);
    }

    /** The context, or null */
    public String getResult() {
        return mContext;
    }

    @Override
    public void checkExitCode(int exitCode)
            throws InsufficientPermissionsException, CommandNotFoundException, ExecutionException {
        // No context is answer enough
    }
}
