package com.cyanogenmod.filemanager.ui.dialogs;

import android.app.AlertDialog;
import android.content.Context;
import android.content.DialogInterface;
import android.view.LayoutInflater;
import android.view.View;
import android.view.WindowManager;
import android.widget.EditText;
import android.widget.TextView;

import com.cyanogenmod.filemanager.R;
import com.cyanogenmod.filemanager.ui.ThemeManager;
import com.cyanogenmod.filemanager.ui.ThemeManager.Theme;
import com.cyanogenmod.filemanager.util.DialogHelper;

/** Asks for an archive's password, or for a new one (typed twice). */
public final class ArchivePasswordDialog {

    /** Gets the password */
    public interface Listener {
        void onPassword(char[] password);
    }

    private ArchivePasswordDialog() {
    }

    /** Asks for the password of an archive; onCancel may be null */
    public static void ask(Context ctx, String name, boolean wrong, Listener listener,
            Runnable onCancel) {
        show(ctx, ctx.getString(wrong ? R.string.archive_password_wrong
                : R.string.archive_password_needed, name), false, listener, onCancel);
    }

    /** Asks for a password to protect a new archive with */
    public static void create(Context ctx, Listener listener) {
        show(ctx, ctx.getString(R.string.archive_password_new), true, listener, null);
    }

    private static void show(final Context ctx, String message, final boolean twice,
            final Listener listener, final Runnable onCancel) {
        View v = LayoutInflater.from(ctx).inflate(R.layout.archive_password_dialog, null);
        final TextView msg = (TextView) v.findViewById(R.id.archive_password_message);
        final EditText first = (EditText) v.findViewById(R.id.archive_password);
        final EditText again = (EditText) v.findViewById(R.id.archive_password_again);
        msg.setText(message);
        if (!twice) again.setVisibility(View.GONE);
        Theme theme = ThemeManager.getCurrentTheme(ctx);
        theme.setBackgroundDrawable(ctx, v, "background_drawable"); //$NON-NLS-1$
        theme.setTextColor(ctx, msg, "text_color"); //$NON-NLS-1$

        final AlertDialog dialog = DialogHelper.createDialog(ctx, 0,
                R.string.remote_share_password, v);
        dialog.setButton(DialogInterface.BUTTON_POSITIVE, ctx.getString(android.R.string.ok),
                (DialogInterface.OnClickListener) null);
        dialog.setButton(DialogInterface.BUTTON_NEGATIVE,
                ctx.getString(android.R.string.cancel), (DialogInterface.OnClickListener) null);
        final boolean[] done = new boolean[1];
        dialog.setOnDismissListener(new DialogInterface.OnDismissListener() {
            @Override
            public void onDismiss(DialogInterface d) {
                if (!done[0] && onCancel != null) onCancel.run();
            }
        });
        dialog.getWindow().setSoftInputMode(
                WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE);
        DialogHelper.delegateDialogShow(ctx, dialog);
        // Set after show(), so OK doesn't close it when the passwords differ
        dialog.getButton(DialogInterface.BUTTON_POSITIVE).setOnClickListener(
                new View.OnClickListener() {
            @Override
            public void onClick(View b) {
                String p = first.getText().toString();
                if (p.isEmpty()) return;
                if (twice && !p.equals(again.getText().toString())) {
                    msg.setText(R.string.archive_password_differ);
                    return;
                }
                done[0] = true;
                dialog.dismiss();
                listener.onPassword(p.toCharArray());
            }
        });
    }
}
