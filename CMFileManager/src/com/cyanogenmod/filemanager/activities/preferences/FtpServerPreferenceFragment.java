package com.cyanogenmod.filemanager.activities.preferences;

import android.content.BroadcastReceiver;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.net.ConnectivityManager;
import android.os.Bundle;
import android.preference.EditTextPreference;
import android.preference.Preference;
import android.preference.PreferenceCategory;
import android.preference.SwitchPreference;
import android.widget.Toast;

import com.cyanogenmod.filemanager.R;
import com.cyanogenmod.filemanager.ftpserver.FtpServerService;
import com.cyanogenmod.filemanager.ftpserver.FtpServerSettings;

import java.io.File;

/** Turns the FTP server on and off, and its settings. */
public class FtpServerPreferenceFragment extends TitlePreferenceFragment
        implements Preference.OnPreferenceChangeListener {

    private static final String[] TEXTS = {FtpServerSettings.KEY_USER,
            FtpServerSettings.KEY_PASSWORD, FtpServerSettings.KEY_PORT,
            FtpServerSettings.KEY_FOLDER};

    private SwitchPreference mEnable;
    private Preference mAddress;
    private PreferenceCategory mSettings;

    private final BroadcastReceiver mReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            update();
        }
    };

    @Override
    public CharSequence getTitle() {
        return getString(R.string.pref_ftp_server);
    }

    @Override
    public void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        FtpServerSettings.setDefaults(getActivity());
        getPreferenceManager().setSharedPreferencesName(FtpServerSettings.PREFS);
        getPreferenceManager().setSharedPreferencesMode(Context.MODE_PRIVATE);
        addPreferencesFromResource(R.xml.preferences_ftp_server);

        mEnable = (SwitchPreference) findPreference("enable"); //$NON-NLS-1$
        mAddress = findPreference("address"); //$NON-NLS-1$
        mSettings = (PreferenceCategory) findPreference("settings"); //$NON-NLS-1$
        mEnable.setOnPreferenceChangeListener(this);
        for (String key : TEXTS) {
            EditTextPreference p = (EditTextPreference) findPreference(key);
            p.setSummary(p.getText());
            p.setOnPreferenceChangeListener(this);
        }
        mAddress.setOnPreferenceClickListener(new Preference.OnPreferenceClickListener() {
            @Override
            public boolean onPreferenceClick(Preference preference) {
                String address = FtpServerService.getAddress(getActivity());
                if (address == null) return true;
                getActivity().getSystemService(ClipboardManager.class).setPrimaryClip(
                        ClipData.newPlainText(getTitle(), address));
                Toast.makeText(getActivity(), R.string.ftp_server_copied,
                        Toast.LENGTH_SHORT).show();
                return true;
            }
        });
    }

    @Override
    public void onStart() {
        super.onStart();
        IntentFilter f = new IntentFilter(FtpServerService.ACTION_CHANGED);
        f.addAction(ConnectivityManager.CONNECTIVITY_ACTION);
        getActivity().registerReceiver(mReceiver, f);
        update();
    }

    @Override
    public void onStop() {
        getActivity().unregisterReceiver(mReceiver);
        super.onStop();
    }

    private void update() {
        boolean on = FtpServerService.isRunning();
        mEnable.setChecked(on);
        String address = on ? FtpServerService.getAddress(getActivity()) : null;
        mAddress.setEnabled(address != null);
        mAddress.setSummary(!on ? getString(R.string.ftp_server_address_off)
                : address != null ? address : getString(R.string.ftp_server_no_network));
        mSettings.setEnabled(!on);
        mSettings.setTitle(on ? R.string.ftp_server_settings_locked
                : R.string.ftp_server_settings);
    }

    private void complain(int message) {
        Toast.makeText(getActivity(), message, Toast.LENGTH_LONG).show();
    }

    @Override
    public boolean onPreferenceChange(Preference preference, Object newValue) {
        if (preference == mEnable) {
            if (((Boolean) newValue).booleanValue()) {
                FtpServerService.start(getActivity());
            } else {
                FtpServerService.stop(getActivity());
            }
            return true;
        }
        String value = ((String) newValue).trim();
        String key = preference.getKey();
        if (value.isEmpty()) return false;
        if (key.equals(FtpServerSettings.KEY_PORT)) {
            int port = 0;
            try {
                port = Integer.parseInt(value);
            } catch (NumberFormatException e) {
                // Too long
            }
            if (port < 1024 || port > 65535) {
                complain(R.string.ftp_server_port_bad);
                return false;
            }
        } else if (key.equals(FtpServerSettings.KEY_FOLDER)) {
            File f = new File(value);
            if (!f.isDirectory() || !f.canRead()) {
                complain(R.string.ftp_server_folder_bad);
                return false;
            }
        }
        preference.setSummary((String) newValue);
        return true;
    }
}
