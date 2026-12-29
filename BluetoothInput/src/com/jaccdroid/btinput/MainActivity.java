package com.jaccdroid.btinput;

import android.app.Activity;
import android.app.AlertDialog;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.Menu;
import android.view.MenuItem;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.view.inputmethod.InputMethodManager;
import android.widget.Button;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.Toast;
import android.widget.ToggleButton;

import java.util.ArrayList;
import java.util.List;

public class MainActivity extends Activity implements Link.Listener, PadView.Sink {
    private static final int MENU_CONNECT = 1;
    private static final int MENU_VISIBLE = 2;
    private static final String LAST = "last_device";

    private Link mLink;
    private PadView mPad;
    private SharedPreferences mPrefs;
    private final List<ToggleButton> mModifiers = new ArrayList<>();
    private boolean mStarted;

    private final BroadcastReceiver mBluetoothState = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            int state = intent.getIntExtra(BluetoothAdapter.EXTRA_STATE, -1);
            if (state == BluetoothAdapter.STATE_ON || state == BluetoothAdapter.STATE_OFF) {
                mLink.start(lastDevice());
            }
        }
    };

    @Override
    protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        mPrefs = getPreferences(MODE_PRIVATE);
        mLink = new Link(this, this);
        mPad = new PadView(this, this);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.addView(mPad, new LinearLayout.LayoutParams(-1, 0, 1));

        LinearLayout buttons = row();
        mouseButton(buttons, R.string.left, 1, 2);
        mouseButton(buttons, R.string.middle, 4, 1);
        mouseButton(buttons, R.string.right, 2, 2);
        root.addView(buttons);

        LinearLayout keys = row();
        Button keyboard = small(keys, getString(R.string.keyboard));
        keyboard.setOnClickListener(v -> toggleKeyboard());
        modifier(keys, "Ctrl", Hid.CTRL);
        modifier(keys, "Shift", Hid.SHIFT);
        modifier(keys, "Alt", Hid.ALT);
        modifier(keys, "Win", Hid.META);
        key(keys, "Esc", 0x29);
        key(keys, "Tab", 0x2b);
        key(keys, "\u25c0", 0x50);
        key(keys, "\u25bc", 0x51);
        key(keys, "\u25b2", 0x52);
        key(keys, "\u25b6", 0x4f);
        key(keys, "Enter", Hid.ENTER);
        key(keys, "Del", 0x4c);
        key(keys, "Home", 0x4a);
        key(keys, "End", 0x4d);
        key(keys, "PgUp", 0x4b);
        key(keys, "PgDn", 0x4e);
        for (int i = 0; i < 12; i++) key(keys, "F" + (i + 1), 0x3a + i);
        root.addView(scroller(keys));

        LinearLayout media = row();
        media(media, "\u23ee\ufe0e", Hid.PREVIOUS);
        media(media, "\u23ef\ufe0e", Hid.PLAY);
        media(media, "\u23ed\ufe0e", Hid.NEXT);
        media(media, "Mute", Hid.MUTE);
        media(media, "Vol \u2212", Hid.VOL_DOWN);
        media(media, "Vol +", Hid.VOL_UP);
        root.addView(scroller(media));

        setContentView(root);
        mPad.requestFocus();
        registerReceiver(mBluetoothState,
                new IntentFilter(BluetoothAdapter.ACTION_STATE_CHANGED));
    }

    @Override
    protected void onStart() {
        super.onStart();
        mStarted = true;
        mLink.start(lastDevice());
    }

    @Override
    protected void onStop() {
        super.onStop();
        mStarted = false;
        mLink.stop();
        mLink.clearMove();
    }

    @Override
    protected void onDestroy() {
        unregisterReceiver(mBluetoothState);
        super.onDestroy();
    }

    // Rows of keys

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    private LinearLayout row() {
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        return row;
    }

    private View scroller(LinearLayout row) {
        HorizontalScrollView scroll = new HorizontalScrollView(this);
        scroll.setHorizontalScrollBarEnabled(false);
        scroll.setFillViewport(true);
        scroll.addView(row);
        return scroll;
    }

    private void style(Button b, String label, LinearLayout row) {
        b.setText(label);
        b.setAllCaps(false);
        b.setFocusable(false);
        b.setMinWidth(dp(52));
        b.setMinimumWidth(dp(52));
        row.addView(b);
    }

    private Button small(LinearLayout row, String label) {
        Button b = new Button(this);
        style(b, label, row);
        return b;
    }

    private void key(LinearLayout row, String label, int usage) {
        small(row, label).setOnClickListener(v -> press(0, usage));
    }

    private void media(LinearLayout row, String label, int bit) {
        small(row, label).setOnClickListener(v -> mLink.media(bit));
    }

    private void modifier(LinearLayout row, String label, int bit) {
        ToggleButton b = new ToggleButton(this);
        b.setTextOn(label);
        b.setTextOff(label);
        style(b, label, row);
        b.setTag(bit);
        mModifiers.add(b);
    }

    private void mouseButton(LinearLayout row, int label, int bit, int weight) {
        Button b = new Button(this);
        b.setText(label);
        b.setAllCaps(false);
        b.setFocusable(false);
        b.setOnTouchListener((v, e) -> {
            if (e.getActionMasked() == MotionEvent.ACTION_DOWN) {
                v.setPressed(true);
                mLink.button(bit, true);
            } else if (e.getActionMasked() == MotionEvent.ACTION_UP
                    || e.getActionMasked() == MotionEvent.ACTION_CANCEL) {
                v.setPressed(false);
                mLink.button(bit, false);
            }
            return true;
        });
        // Accessibility services click instead of touching
        b.setOnClickListener(v -> mLink.click(bit));
        row.addView(b, new LinearLayout.LayoutParams(0, -2, weight));
    }

    /** Sends a key with the lit modifiers, which then go out again as on a phone keyboard. */
    private void press(int modifiers, int usage) {
        for (ToggleButton b : mModifiers) {
            if (b.isChecked()) modifiers |= (Integer) b.getTag();
            b.setChecked(false);
        }
        mLink.key(modifiers, usage);
    }

    private void toggleKeyboard() {
        mPad.requestFocus();
        InputMethodManager imm = getSystemService(InputMethodManager.class);
        imm.toggleSoftInput(InputMethodManager.SHOW_FORCED, 0);
    }

    // PadView.Sink

    @Override
    public void move(float dx, float dy) {
        mLink.move(dx, dy, 0, 0);
    }

    @Override
    public void scroll(float x, float y) {
        mLink.move(0, 0, y, x);
    }

    @Override
    public void click(int button) {
        mLink.click(button);
    }

    @Override
    public void drag(boolean down) {
        mLink.button(1, down);
    }

    @Override
    public void type(CharSequence text) {
        boolean missing = false;
        for (int i = 0; i < text.length(); i++) {
            int k = Hid.forChar(text.charAt(i));
            if (k == 0) missing = true;
            else press(k >> 8, k & 0xff);
        }
        if (missing) Toast.makeText(this, R.string.unmapped, Toast.LENGTH_SHORT).show();
    }

    @Override
    public void backspace(int count) {
        for (int i = 0; i < count; i++) press(0, Hid.BACKSPACE);
    }

    @Override
    public boolean key(KeyEvent e) {
        int usage = Hid.forKeyCode(e.getKeyCode());
        if (usage == 0) return false;
        if (e.getAction() == KeyEvent.ACTION_DOWN) {
            press((e.isCtrlPressed() ? Hid.CTRL : 0) | (e.isShiftPressed() ? Hid.SHIFT : 0)
                    | (e.isAltPressed() ? Hid.ALT : 0) | (e.isMetaPressed() ? Hid.META : 0), usage);
        }
        return true;
    }

    /** Keys of a keyboard attached to the phone are passed on too; Back stays Back. */
    @Override
    public boolean dispatchKeyEvent(KeyEvent e) {
        if (mLink.state() == Link.CONNECTED && !e.isSystem() && key(e)) return true;
        return super.dispatchKeyEvent(e);
    }

    // Connection

    private BluetoothDevice lastDevice() {
        String address = mPrefs.getString(LAST, null);
        BluetoothAdapter adapter = BluetoothAdapter.getDefaultAdapter();
        if (address == null || adapter == null || !adapter.isEnabled()) return null;
        for (BluetoothDevice d : adapter.getBondedDevices()) {
            if (d.getAddress().equals(address)) return d;
        }
        return null;
    }

    private static String name(BluetoothDevice device) {
        String name = device == null ? null : device.getName();
        return name != null ? name : device == null ? "" : device.getAddress();
    }

    @Override
    public void onLinkChanged(int state, BluetoothDevice device, boolean failed) {
        int[] text = {R.string.state_off, R.string.state_unsupported, R.string.state_starting,
                R.string.state_busy, R.string.state_ready, R.string.state_connecting,
                R.string.state_connected};
        getActionBar().setSubtitle(getString(text[state], name(device)));
        if (state == Link.CONNECTED) {
            mPrefs.edit().putString(LAST, device.getAddress()).apply();
        }
        if (failed && mStarted) {
            Toast.makeText(this, R.string.connect_failed, Toast.LENGTH_LONG).show();
        }
        invalidateOptionsMenu();
    }

    @Override
    public boolean onPrepareOptionsMenu(Menu menu) {
        menu.clear();
        int state = mLink.state();
        menu.add(0, MENU_CONNECT, 0,
                state == Link.CONNECTED ? R.string.disconnect : R.string.choose)
                .setEnabled(state == Link.OFF || state == Link.READY || state == Link.CONNECTED)
                .setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS);
        menu.add(0, MENU_VISIBLE, 0, R.string.visible).setEnabled(state == Link.READY);
        return true;
    }

    @Override
    public boolean onCreateOptionsMenu(Menu menu) {
        return true;
    }

    @Override
    public boolean onOptionsItemSelected(MenuItem item) {
        if (item.getItemId() == MENU_VISIBLE) {
            Toast.makeText(this, R.string.visible_hint, Toast.LENGTH_LONG).show();
            startActivity(new Intent(BluetoothAdapter.ACTION_REQUEST_DISCOVERABLE)
                    .putExtra(BluetoothAdapter.EXTRA_DISCOVERABLE_DURATION, 120));
            return true;
        }
        if (item.getItemId() != MENU_CONNECT) return super.onOptionsItemSelected(item);
        if (mLink.state() == Link.CONNECTED) {
            mPrefs.edit().remove(LAST).apply();
            mLink.disconnect();
        } else if (mLink.state() == Link.OFF) {
            startActivity(new Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE));
        } else {
            pick();
        }
        return true;
    }

    private void pick() {
        List<BluetoothDevice> devices =
                new ArrayList<>(BluetoothAdapter.getDefaultAdapter().getBondedDevices());
        String[] names = new String[devices.size()];
        for (int i = 0; i < names.length; i++) names[i] = name(devices.get(i));
        AlertDialog.Builder b = new AlertDialog.Builder(this).setTitle(R.string.pick_title);
        if (names.length == 0) b.setMessage(R.string.no_paired);
        else b.setItems(names, (d, which) -> mLink.connect(devices.get(which)));
        b.setNegativeButton(android.R.string.cancel, null).show();
    }
}
