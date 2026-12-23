package com.cyanogenmod.filemanager.ui.dialogs;

import android.app.AlertDialog;
import android.content.Context;
import android.content.DialogInterface;
import android.graphics.drawable.Drawable;
import android.view.KeyEvent;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.AdapterView;
import android.widget.BaseAdapter;
import android.widget.ImageView;
import android.widget.ListView;
import android.widget.TextView;

import com.cyanogenmod.filemanager.R;
import com.cyanogenmod.filemanager.archive.ArchiveReader;
import com.cyanogenmod.filemanager.model.Directory;
import com.cyanogenmod.filemanager.model.FileSystemObject;
import com.cyanogenmod.filemanager.model.RegularFile;
import com.cyanogenmod.filemanager.ui.IconHolder;
import com.cyanogenmod.filemanager.ui.ThemeManager;
import com.cyanogenmod.filemanager.ui.ThemeManager.Theme;
import com.cyanogenmod.filemanager.util.DialogHelper;
import com.cyanogenmod.filemanager.util.FileHelper;
import com.cyanogenmod.filemanager.util.MimeTypeHelper;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Shows what's in an archive, folder by folder. Tapping a file opens it, holding a file or
 * folder extracts it.
 */
public class ArchiveDialog {

    /** What the archive's policy does for it */
    public interface Listener {
        void onOpen(String path);

        /** @param path The file or folder, or null for everything */
        void onExtract(String path);
    }

    private static final class Item {
        final String name;
        final String path;
        final boolean directory;
        final long size;
        final Drawable icon;

        Item(String name, String path, boolean directory, long size, Drawable icon) {
            this.name = name;
            this.path = path;
            this.directory = directory;
            this.size = size;
            this.icon = icon;
        }
    }

    private final Context mContext;
    private final Theme mTheme;
    private final IconHolder mIcons;
    private final Listener mListener;
    private final AlertDialog mDialog;
    private final TextView mPathView;
    private final ListView mList;
    private final Adapter mAdapter = new Adapter();

    /** What's in each folder, by the folder's path ("" for the top) */
    private final Map<String, Map<String, ArchiveReader.Entry>> mFolders =
            new HashMap<String, Map<String, ArchiveReader.Entry>>();
    private String mPath = ""; //$NON-NLS-1$
    private List<Item> mItems = new ArrayList<Item>();
    // Where each folder was scrolled to, for going back up
    private final Map<String, Integer> mPositions = new HashMap<String, Integer>();

    public ArchiveDialog(Context ctx, String name, Collection<ArchiveReader.Entry> entries,
            Listener listener) {
        mContext = ctx;
        mListener = listener;
        mTheme = ThemeManager.getCurrentTheme(ctx);
        mIcons = new IconHolder(ctx, false);
        folder(""); //$NON-NLS-1$
        for (ArchiveReader.Entry e : entries) add(e.path, e);

        View v = LayoutInflater.from(ctx).inflate(R.layout.archive_dialog, null);
        mTheme.setBackgroundDrawable(ctx, v, "background_drawable"); //$NON-NLS-1$
        mPathView = (TextView) v.findViewById(R.id.archive_path);
        mTheme.setTextColor(ctx, mPathView, "text_color"); //$NON-NLS-1$
        mList = (ListView) v.findViewById(R.id.archive_list);
        mList.setAdapter(mAdapter);
        mList.setOnItemClickListener(new AdapterView.OnItemClickListener() {
            @Override
            public void onItemClick(AdapterView<?> parent, View view, int position, long id) {
                Item i = mItems.get(position);
                if (i.path == null) {
                    up();
                } else if (i.directory) {
                    mPositions.put(mPath, mList.getFirstVisiblePosition());
                    show(i.path, 0);
                } else {
                    mListener.onOpen(i.path);
                }
            }
        });
        mList.setOnItemLongClickListener(new AdapterView.OnItemLongClickListener() {
            @Override
            public boolean onItemLongClick(AdapterView<?> parent, View view, int position,
                    long id) {
                final Item i = mItems.get(position);
                if (i.path == null) return true;
                AlertDialog ask = DialogHelper.createYesNoDialog(mContext,
                        R.string.actions_menu_extract,
                        mContext.getString(R.string.archive_extract_one, i.name),
                        new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface d, int which) {
                        if (which == DialogInterface.BUTTON_POSITIVE) {
                            mListener.onExtract(i.path);
                        }
                    }
                });
                DialogHelper.delegateDialogShow(mContext, ask);
                return true;
            }
        });

        mDialog = DialogHelper.createTwoButtonsDialog(ctx, R.string.archive_extract_all,
                R.string.archive_close, 0, name, v, new DialogInterface.OnClickListener() {
            @Override
            public void onClick(DialogInterface d, int which) {
                if (which == DialogInterface.BUTTON_POSITIVE) mListener.onExtract(null);
            }
        });
        mDialog.setOnKeyListener(new DialogInterface.OnKeyListener() {
            @Override
            public boolean onKey(DialogInterface d, int keyCode, KeyEvent event) {
                if (keyCode != KeyEvent.KEYCODE_BACK || mPath.isEmpty()) return false;
                if (event.getAction() == KeyEvent.ACTION_UP) up();
                return true;
            }
        });
        mDialog.setOnDismissListener(new DialogInterface.OnDismissListener() {
            @Override
            public void onDismiss(DialogInterface d) {
                mIcons.cleanup();
            }
        });
        show("", 0); //$NON-NLS-1$
    }

    public void show() {
        DialogHelper.delegateDialogShow(mContext, mDialog);
        // The same height in every folder
        mDialog.getWindow().setLayout(ViewGroup.LayoutParams.MATCH_PARENT,
                mContext.getResources().getDisplayMetrics().heightPixels * 4 / 5);
    }

    private Map<String, ArchiveReader.Entry> folder(String path) {
        Map<String, ArchiveReader.Entry> f = mFolders.get(path);
        if (f == null) {
            f = new HashMap<String, ArchiveReader.Entry>();
            mFolders.put(path, f);
        }
        return f;
    }

    /** Puts an entry in its folder, and that in its own: archives may leave folders out */
    private void add(String path, ArchiveReader.Entry e) {
        boolean directory = e == null || e.directory;
        while (true) {
            if (directory) folder(path);
            int i = path.lastIndexOf('/');
            String parent = i < 0 ? "" : path.substring(0, i); //$NON-NLS-1$
            boolean known = mFolders.containsKey(parent);
            Map<String, ArchiveReader.Entry> f = folder(parent);
            String name = path.substring(i + 1);
            if (e != null || !f.containsKey(name)) f.put(name, e);
            if (known) return;
            path = parent;
            directory = true;
            e = null;
        }
    }

    private void up() {
        int i = mPath.lastIndexOf('/');
        String parent = i < 0 ? "" : mPath.substring(0, i); //$NON-NLS-1$
        Integer pos = mPositions.get(parent);
        show(parent, pos == null ? 0 : pos.intValue());
    }

    private void show(String path, int position) {
        mPath = path;
        mPathView.setText("/" + path); //$NON-NLS-1$
        List<Item> items = new ArrayList<Item>();
        String prefix = path.isEmpty() ? "" : path + "/"; //$NON-NLS-1$ //$NON-NLS-2$
        for (Map.Entry<String, ArchiveReader.Entry> m : folder(path).entrySet()) {
            ArchiveReader.Entry e = m.getValue();
            String p = prefix + m.getKey();
            boolean dir = mFolders.containsKey(p);
            long size = e == null ? -1 : e.size;
            Date none = new Date(0);
            FileSystemObject fso = dir
                    ? new Directory(m.getKey(), "/", null, null, null, none, none, none) //$NON-NLS-1$
                    : new RegularFile(m.getKey(), "/", null, null, null, Math.max(0, size), //$NON-NLS-1$
                            none, none, none);
            items.add(new Item(m.getKey(), p, dir, size,
                    mIcons.getDrawable(MimeTypeHelper.getIcon(mContext, fso))));
        }
        Collections.sort(items, new Comparator<Item>() {
            @Override
            public int compare(Item a, Item b) {
                if (a.directory != b.directory) return a.directory ? -1 : 1;
                return a.name.compareToIgnoreCase(b.name);
            }
        });
        if (!path.isEmpty()) {
            items.add(0, new Item(FileHelper.PARENT_DIRECTORY, null, true, -1,
                    mIcons.getDrawable("ic_fso_folder_drawable"))); //$NON-NLS-1$
        }
        mItems = items;
        mAdapter.notifyDataSetChanged();
        mList.setSelection(position);
    }

    private final class Adapter extends BaseAdapter {
        @Override
        public int getCount() {
            return mItems.size();
        }

        @Override
        public Object getItem(int position) {
            return mItems.get(position);
        }

        @Override
        public long getItemId(int position) {
            return position;
        }

        @Override
        public View getView(int position, View v, ViewGroup parent) {
            if (v == null) {
                v = LayoutInflater.from(mContext).inflate(R.layout.archive_item, parent, false);
                mTheme.setTextColor(mContext,
                        (TextView) v.findViewById(R.id.archive_item_name), "text_color"); //$NON-NLS-1$
                mTheme.setTextColor(mContext,
                        (TextView) v.findViewById(R.id.archive_item_size), "text_color"); //$NON-NLS-1$
            }
            Item i = mItems.get(position);
            ((ImageView) v.findViewById(R.id.archive_item_icon)).setImageDrawable(i.icon);
            ((TextView) v.findViewById(R.id.archive_item_name)).setText(i.name);
            ((TextView) v.findViewById(R.id.archive_item_size)).setText(
                    i.directory || i.size < 0 ? "" : FileHelper.getHumanReadableSize(i.size)); //$NON-NLS-1$
            return v;
        }
    }
}
