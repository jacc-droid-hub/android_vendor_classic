package com.cyanogenmod.filemanager.ui.dialogs;

import android.app.AlertDialog;
import android.content.Context;
import android.content.DialogInterface;
import android.os.AsyncTask;
import android.text.TextUtils;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.TextView;

import com.cyanogenmod.filemanager.R;
import com.cyanogenmod.filemanager.console.remote.RemoteShare;
import com.cyanogenmod.filemanager.console.remote.SmbConnections;
import com.cyanogenmod.filemanager.ui.ThemeManager;
import com.cyanogenmod.filemanager.ui.ThemeManager.Theme;
import com.cyanogenmod.filemanager.util.DialogHelper;

import java.io.IOException;

/**
 * Adds a network share, or edits a saved one. Saving tries to connect first; if that
 * fails it says why, and a second tap on Save keeps the share anyway.
 */
public class RemoteShareDialog {

    /** Called with the saved share */
    public interface OnSavedListener {
        void onSaved(RemoteShare share);
    }

    private final Context mContext;
    private final RemoteShare mEditing;
    private final OnSavedListener mListener;
    private final AlertDialog mDialog;
    private final EditText mServer, mShare, mUser, mPassword, mDomain, mPath, mName;
    private final TextView mMessage;

    // The settings that last failed to connect: Save again with them unchanged keeps them
    private String mFailedFor;
    private boolean mBusy;
    private boolean mSaved;
    private Runnable mOnCancelled;

    public RemoteShareDialog(Context context, RemoteShare editing, OnSavedListener listener) {
        mContext = context;
        mEditing = editing;
        mListener = listener;

        View v = LayoutInflater.from(context).inflate(R.layout.remote_share_dialog, null);
        mServer = (EditText) v.findViewById(R.id.remote_share_server);
        mShare = (EditText) v.findViewById(R.id.remote_share_share);
        mUser = (EditText) v.findViewById(R.id.remote_share_user);
        mPassword = (EditText) v.findViewById(R.id.remote_share_password);
        mDomain = (EditText) v.findViewById(R.id.remote_share_domain);
        mPath = (EditText) v.findViewById(R.id.remote_share_path);
        mName = (EditText) v.findViewById(R.id.remote_share_name);
        mMessage = (TextView) v.findViewById(R.id.remote_share_message);

        if (editing != null) {
            mServer.setText(editing.port == RemoteShare.DEFAULT_SMB_PORT
                    ? editing.host : editing.host + ":" + editing.port); //$NON-NLS-1$
            mShare.setText(editing.share);
            mUser.setText(editing.user);
            mPassword.setText(editing.password);
            mDomain.setText(editing.domain);
            mPath.setText(editing.path);
            mName.setText(editing.name);
        }

        // Apply the current theme
        Theme theme = ThemeManager.getCurrentTheme(context);
        theme.setBackgroundDrawable(context, v, "background_drawable"); //$NON-NLS-1$
        int[] labels = {R.id.remote_share_server_label, R.id.remote_share_share_label,
                R.id.remote_share_user_label, R.id.remote_share_password_label,
                R.id.remote_share_domain_label, R.id.remote_share_path_label,
                R.id.remote_share_name_label, R.id.remote_share_message};
        for (int id : labels) {
            theme.setTextColor(context, (TextView) v.findViewById(id), "text_color"); //$NON-NLS-1$
        }
        mMessage.setCompoundDrawablesWithIntrinsicBounds(
                theme.getDrawable(context, "filesystem_warning_drawable"), //$NON-NLS-1$
                null, null, null);

        mDialog = DialogHelper.createDialog(context, 0,
                editing == null ? R.string.remote_share_add : R.string.remote_share_edit, v);
        // The listeners are set after show(), so a tap doesn't close the dialog
        mDialog.setButton(DialogInterface.BUTTON_POSITIVE,
                context.getString(R.string.remote_share_save),
                (DialogInterface.OnClickListener) null);
        mDialog.setButton(DialogInterface.BUTTON_NEGATIVE,
                context.getString(android.R.string.cancel),
                (DialogInterface.OnClickListener) null);
    }

    /** Runs when the dialog closes without saving */
    public void setOnCancelled(Runnable r) {
        mOnCancelled = r;
    }

    public void show() {
        mDialog.setOnDismissListener(new DialogInterface.OnDismissListener() {
            @Override
            public void onDismiss(DialogInterface dialog) {
                if (!mSaved && mOnCancelled != null) mOnCancelled.run();
            }
        });
        DialogHelper.delegateDialogShow(mContext, mDialog);
        Button save = mDialog.getButton(DialogInterface.BUTTON_POSITIVE);
        save.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                onSave();
            }
        });
        mDialog.getButton(DialogInterface.BUTTON_NEGATIVE).setOnClickListener(
                new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                mDialog.dismiss();
            }
        });
    }

    private static String text(EditText e) {
        return e.getText().toString().trim();
    }

    /** The share as typed in, or null (with a message) if something is missing */
    private RemoteShare read() {
        String server = text(mServer);
        // Accept smb://host/share/path or \\host\share\path pasted into the server box
        server = server.replaceFirst("^(?i)smb://", "").replace('\\', '/') //$NON-NLS-1$ //$NON-NLS-2$
                .replaceAll("^/+", ""); //$NON-NLS-1$ //$NON-NLS-2$
        String share = text(mShare).replace('\\', '/').replaceAll("^/+|/+$", ""); //$NON-NLS-1$ //$NON-NLS-2$
        String path = text(mPath).replace('\\', '/').replaceAll("^/+|/+$", ""); //$NON-NLS-1$ //$NON-NLS-2$
        int slash = server.indexOf('/');
        if (slash >= 0) {
            String rest = server.substring(slash + 1).replaceAll("/+$", ""); //$NON-NLS-1$ //$NON-NLS-2$
            server = server.substring(0, slash);
            if (share.isEmpty() && !rest.isEmpty()) {
                int s2 = rest.indexOf('/');
                share = s2 < 0 ? rest : rest.substring(0, s2);
                if (path.isEmpty() && s2 >= 0) path = rest.substring(s2 + 1);
            }
        }
        // Folder typed into the share box
        int s3 = share.indexOf('/');
        if (s3 >= 0) {
            String rest = share.substring(s3 + 1);
            share = share.substring(0, s3);
            path = path.isEmpty() ? rest : rest + "/" + path; //$NON-NLS-1$
        }
        if (server.isEmpty() || share.isEmpty()) {
            showMessage(mContext.getString(R.string.remote_share_missing));
            return null;
        }

        RemoteShare r = new RemoteShare();
        r.id = mEditing != null ? mEditing.id : null;
        r.host = server;
        int colon = server.lastIndexOf(':');
        // host:port, but not a bare IPv6 address
        if (colon > 0 && server.indexOf(':') == colon) {
            try {
                r.port = Integer.parseInt(server.substring(colon + 1));
                r.host = server.substring(0, colon);
            } catch (NumberFormatException e) {
                // Keep it all as the host
            }
        }
        r.share = share;
        r.path = path;
        r.user = text(mUser);
        r.password = mPassword.getText().toString();
        r.domain = text(mDomain);
        String name = text(mName);
        r.name = RemoteShare.uniqueName(mContext,
                TextUtils.isEmpty(name) ? share : name, r.id);
        return r;
    }

    private String key(RemoteShare r) {
        return r.host + "|" + r.port + "|" + r.share + "|" + r.path //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
                + "|" + r.domain + "|" + r.user + "|" + r.password; //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
    }

    private void showMessage(String msg) {
        mMessage.setText(msg);
        mMessage.setVisibility(View.VISIBLE);
    }

    private void onSave() {
        if (mBusy) return;
        final RemoteShare r = read();
        if (r == null) return;
        if (key(r).equals(mFailedFor)) {
            save(r);
            return;
        }
        mBusy = true;
        showMessage(mContext.getString(R.string.remote_share_connecting));
        new AsyncTask<Void, Void, String>() {
            @Override
            protected String doInBackground(Void... params) {
                try {
                    SmbConnections.open(r).getTreeConnect().getSession().getConnection()
                            .close(true);
                    return null;
                } catch (IOException | RuntimeException e) {
                    String msg = e.getMessage();
                    if (TextUtils.isEmpty(msg)) msg = e.getClass().getSimpleName();
                    return msg;
                }
            }

            @Override
            protected void onPostExecute(String error) {
                mBusy = false;
                if (!mDialog.isShowing()) return;
                if (error == null) {
                    save(r);
                } else {
                    mFailedFor = key(r);
                    showMessage(mContext.getString(R.string.remote_share_failed, error));
                }
            }
        }.execute();
    }

    private void save(RemoteShare r) {
        if (mEditing != null) SmbConnections.drop(mEditing);
        RemoteShare.save(mContext, r);
        mSaved = true;
        mDialog.dismiss();
        if (mListener != null) mListener.onSaved(r);
    }
}
