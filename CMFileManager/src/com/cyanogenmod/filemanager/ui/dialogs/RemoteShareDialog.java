package com.cyanogenmod.filemanager.ui.dialogs;

import android.app.AlertDialog;
import android.content.Context;
import android.content.DialogInterface;
import android.os.AsyncTask;
import android.text.TextUtils;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.Spinner;
import android.widget.TextView;

import com.cyanogenmod.filemanager.R;
import com.cyanogenmod.filemanager.console.remote.RemoteBackends;
import com.cyanogenmod.filemanager.console.remote.RemoteShare;
import com.cyanogenmod.filemanager.console.remote.UntrustedCertificateException;
import com.cyanogenmod.filemanager.ui.ThemeManager;
import com.cyanogenmod.filemanager.ui.ThemeManager.Theme;
import com.cyanogenmod.filemanager.util.DialogHelper;

import java.io.IOException;
import java.util.Arrays;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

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
    private final Spinner mType;
    private final TextView mMessage;
    private final View mView;

    /** In the order of the list */
    private static final String[] TYPES = {RemoteShare.TYPE_SMB, RemoteShare.TYPE_FTP,
            RemoteShare.TYPE_FTPS, RemoteShare.TYPE_SFTP, RemoteShare.TYPE_HTTP, RemoteShare.TYPE_HTTPS};
    private static final int[] TYPE_NAMES = {R.string.remote_share_type_smb,
            R.string.remote_share_type_ftp, R.string.remote_share_type_ftps,
            R.string.remote_share_type_sftp,
            R.string.remote_share_type_http, R.string.remote_share_type_https};

    // The certificate that Save again accepts
    private String mOfferedCertificate;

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
        mView = v;
        mType = (Spinner) v.findViewById(R.id.remote_share_type);
        mServer = (EditText) v.findViewById(R.id.remote_share_server);
        mShare = (EditText) v.findViewById(R.id.remote_share_share);
        mUser = (EditText) v.findViewById(R.id.remote_share_user);
        mPassword = (EditText) v.findViewById(R.id.remote_share_password);
        mDomain = (EditText) v.findViewById(R.id.remote_share_domain);
        mPath = (EditText) v.findViewById(R.id.remote_share_path);
        mName = (EditText) v.findViewById(R.id.remote_share_name);
        mMessage = (TextView) v.findViewById(R.id.remote_share_message);

        // A dropdown on the theme's own background, like the ones in the search settings
        String[] names = new String[TYPES.length];
        for (int i = 0; i < names.length; i++) names[i] = context.getString(TYPE_NAMES[i]);
        ArrayAdapter<String> types = new ArrayAdapter<String>(context,
                android.R.layout.simple_spinner_item, names) {
            @Override
            public View getView(int position, View convertView, ViewGroup parent) {
                View item = super.getView(position, convertView, parent);
                ThemeManager.getCurrentTheme(mContext).setTextColor(mContext,
                        (TextView) item.findViewById(android.R.id.text1), "text_color"); //$NON-NLS-1$
                return item;
            }
        };
        types.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        mType.setAdapter(types);
        mType.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(AdapterView<?> parent, View item, int position, long id) {
                showFieldsFor(TYPES[position]);
            }

            @Override
            public void onNothingSelected(AdapterView<?> parent) {
            }
        });

        if (editing != null) {
            selectType(editing.type);
            mServer.setText(editing.port == RemoteShare.defaultPort(editing.type)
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
        int[] labels = {R.id.remote_share_type_label, R.id.remote_share_server_label, R.id.remote_share_share_label,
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

    private void selectType(String type) {
        for (int i = 0; i < TYPES.length; i++) {
            if (TYPES[i].equals(type)) mType.setSelection(i);
        }
    }

    private void showFieldsFor(String type) {
        boolean smb = type.equals(RemoteShare.TYPE_SMB);
        boolean ftp = type.equals(RemoteShare.TYPE_FTP) || type.equals(RemoteShare.TYPE_FTPS);
        boolean sftp = type.equals(RemoteShare.TYPE_SFTP);
        int vis = smb ? View.VISIBLE : View.GONE;
        mShare.setVisibility(vis);
        mView.findViewById(R.id.remote_share_share_label).setVisibility(vis);
        mDomain.setVisibility(vis);
        mView.findViewById(R.id.remote_share_domain_label).setVisibility(vis);
        ((TextView) mView.findViewById(R.id.remote_share_path_label)).setText(
                smb ? R.string.remote_share_path : R.string.remote_share_folder);
        mPath.setHint(smb ? R.string.remote_share_optional : ftp || sftp
                ? R.string.remote_share_folder_hint_ftp : R.string.remote_share_folder_hint_dav);
        mUser.setHint(sftp ? R.string.remote_share_user_hint_sftp : smb || ftp ? R.string.remote_share_user_hint
                : R.string.remote_share_user_hint_dav);
        mName.setHint(smb ? R.string.remote_share_name_hint
                : R.string.remote_share_name_hint_server);
    }

    /** The share as typed in, or null (with a message) if something is missing */
    private RemoteShare read() {
        String server = text(mServer).replace('\\', '/');
        // Accept an address pasted into the server box: smb://host/share/path,
        // \\host\share\path, ftp://host/path, https://host/path...
        Matcher m = Pattern.compile("^([a-zA-Z]+)://").matcher(server); //$NON-NLS-1$
        if (m.find()) {
            String scheme = m.group(1).toLowerCase(Locale.ROOT)
                    .replaceFirst("^(web)?dav", "http"); //$NON-NLS-1$ //$NON-NLS-2$
            if (Arrays.asList(TYPES).contains(scheme)) {
                selectType(scheme);
                showFieldsFor(scheme);
            }
            server = server.substring(m.end());
        }
        server = server.replaceAll("^/+", ""); //$NON-NLS-1$ //$NON-NLS-2$
        String type = TYPES[Math.max(0, mType.getSelectedItemPosition())];
        boolean smb = type.equals(RemoteShare.TYPE_SMB);
        String share = smb ? text(mShare).replace('\\', '/')
                .replaceAll("^/+|/+$", "") : ""; //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
        // A slash at the start means the top of the server, for FTP and SFTP
        String path = text(mPath).replace('\\', '/').replaceAll("/+$", ""); //$NON-NLS-1$ //$NON-NLS-2$
        if (smb) path = path.replaceAll("^/+", ""); //$NON-NLS-1$ //$NON-NLS-2$
        int slash = server.indexOf('/');
        if (slash >= 0) {
            String rest = server.substring(slash + 1).replaceAll("/+$", ""); //$NON-NLS-1$ //$NON-NLS-2$
            server = server.substring(0, slash);
            if (!smb) {
                if (path.isEmpty()) path = rest;
            } else if (share.isEmpty() && !rest.isEmpty()) {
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
        if (server.isEmpty() || (smb && share.isEmpty())) {
            showMessage(mContext.getString(smb ? R.string.remote_share_missing
                    : R.string.remote_share_missing_server));
            return null;
        }

        // SSH has no guest login
        if (type.equals(RemoteShare.TYPE_SFTP) && text(mUser).isEmpty()) {
            showMessage(mContext.getString(R.string.remote_share_missing_user));
            return null;
        }

        RemoteShare r = new RemoteShare();
        r.id = mEditing != null ? mEditing.id : null;
        r.type = type;
        r.port = RemoteShare.defaultPort(type);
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
        r.domain = smb ? text(mDomain) : ""; //$NON-NLS-1$
        if (mEditing != null && mEditing.type.equals(type) && mEditing.host.equals(r.host) && mEditing.port == r.port) {
            r.certificate = mEditing.certificate;
        }
        String name = text(mName);
        r.name = RemoteShare.uniqueName(mContext,
                !TextUtils.isEmpty(name) ? name : smb ? share : r.host, r.id);
        return r;
    }

    private String key(RemoteShare r) {
        return r.type + "|" + r.host + "|" + r.port + "|" + r.share + "|" + r.path //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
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
            if (mOfferedCertificate != null) r.certificate = mOfferedCertificate;
            save(r);
            return;
        }
        mBusy = true;
        showMessage(mContext.getString(R.string.remote_share_connecting));
        new AsyncTask<Void, Void, Exception>() {
            @Override
            protected Exception doInBackground(Void... params) {
                try {
                    RemoteBackends.test(r);
                    return null;
                } catch (IOException | RuntimeException e) {
                    return e;
                }
            }

            @Override
            protected void onPostExecute(Exception error) {
                mBusy = false;
                if (!mDialog.isShowing()) return;
                if (error == null) {
                    save(r);
                } else {
                    mFailedFor = key(r);
                    mOfferedCertificate = null;
                    if (error instanceof UntrustedCertificateException) {
                        mOfferedCertificate =
                                ((UntrustedCertificateException) error).getFingerprint();
                        if (r.isSftp()) {
                            // One that was trusted before is a change to be wary of
                            showMessage(mContext.getString(TextUtils.isEmpty(r.certificate)
                                    ? R.string.remote_share_host_key
                                    : R.string.remote_share_host_key_changed,
                                    mOfferedCertificate));
                            return;
                        }
                        showMessage(mContext.getString(R.string.remote_share_untrusted,
                                mOfferedCertificate.replaceAll("(..)(?!$)", "$1:"))); //$NON-NLS-1$ //$NON-NLS-2$
                        return;
                    }
                    String msg = error.getMessage();
                    if (TextUtils.isEmpty(msg)) msg = error.getClass().getSimpleName();
                    showMessage(mContext.getString(R.string.remote_share_failed, msg));
                }
            }
        }.execute();
    }

    private void save(RemoteShare r) {
        if (mEditing != null) RemoteBackends.drop(mEditing);
        RemoteShare.save(mContext, r);
        mSaved = true;
        mDialog.dismiss();
        if (mListener != null) mListener.onSaved(r);
    }
}
