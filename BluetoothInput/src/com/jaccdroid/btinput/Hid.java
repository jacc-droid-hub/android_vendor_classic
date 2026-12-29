package com.jaccdroid.btinput;

import android.util.SparseIntArray;
import android.view.KeyEvent;

/** Report descriptor and key tables (USB HID usage tables, US layout). */
final class Hid {
    static final int KEYBOARD = 1;
    static final int MOUSE = 2;
    static final int MEDIA = 3;

    static final int CTRL = 1;
    static final int SHIFT = 2;
    static final int ALT = 4;
    static final int META = 8;

    static final int ENTER = 0x28;
    static final int BACKSPACE = 0x2a;

    // Bits of the media report, in descriptor order
    static final int VOL_UP = 1;
    static final int VOL_DOWN = 2;
    static final int MUTE = 4;
    static final int PLAY = 8;
    static final int NEXT = 16;
    static final int PREVIOUS = 32;

    static final byte[] DESCRIPTOR = bytes(
            // Keyboard: modifiers, reserved byte, six keys, LED output
            0x05, 0x01, 0x09, 0x06, 0xa1, 0x01, 0x85, KEYBOARD,
            0x05, 0x07, 0x19, 0xe0, 0x29, 0xe7, 0x15, 0x00, 0x25, 0x01, 0x75, 0x01, 0x95, 0x08,
            0x81, 0x02, 0x95, 0x01, 0x75, 0x08, 0x81, 0x01,
            0x05, 0x08, 0x19, 0x01, 0x29, 0x05, 0x95, 0x05, 0x75, 0x01, 0x91, 0x02,
            0x95, 0x01, 0x75, 0x03, 0x91, 0x01,
            0x05, 0x07, 0x19, 0x00, 0x29, 0x65, 0x15, 0x00, 0x25, 0x65, 0x95, 0x06, 0x75, 0x08,
            0x81, 0x00, 0xc0,
            // Mouse: three buttons, X, Y, wheel, sideways wheel
            0x05, 0x01, 0x09, 0x02, 0xa1, 0x01, 0x85, MOUSE, 0x09, 0x01, 0xa1, 0x00,
            0x05, 0x09, 0x19, 0x01, 0x29, 0x03, 0x15, 0x00, 0x25, 0x01, 0x95, 0x03, 0x75, 0x01,
            0x81, 0x02, 0x95, 0x01, 0x75, 0x05, 0x81, 0x01,
            0x05, 0x01, 0x09, 0x30, 0x09, 0x31, 0x09, 0x38, 0x15, 0x81, 0x25, 0x7f, 0x75, 0x08,
            0x95, 0x03, 0x81, 0x06,
            0x05, 0x0c, 0x0a, 0x38, 0x02, 0x95, 0x01, 0x81, 0x06, 0xc0, 0xc0,
            // Media keys
            0x05, 0x0c, 0x09, 0x01, 0xa1, 0x01, 0x85, MEDIA, 0x15, 0x00, 0x25, 0x01,
            0x09, 0xe9, 0x09, 0xea, 0x09, 0xe2, 0x09, 0xcd, 0x09, 0xb5, 0x09, 0xb6,
            0x75, 0x01, 0x95, 0x06, 0x81, 0x02, 0x95, 0x02, 0x81, 0x01, 0xc0);

    private static final String PLAIN = "1234567890\n\u001b\b\t -=[]\\\u0000;'`,./";
    private static final String SHIFTED = "!@#$%^&*()\u0000\u0000\u0000\u0000\u0000_+{}|\u0000:\"~<>?";
    private static final SparseIntArray KEYS = new SparseIntArray();

    static {
        int[] map = {
            KeyEvent.KEYCODE_ENTER, ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER, 0x58,
            KeyEvent.KEYCODE_ESCAPE, 0x29, KeyEvent.KEYCODE_DEL, BACKSPACE,
            KeyEvent.KEYCODE_TAB, 0x2b, KeyEvent.KEYCODE_SPACE, 0x2c,
            KeyEvent.KEYCODE_MINUS, 0x2d, KeyEvent.KEYCODE_EQUALS, 0x2e,
            KeyEvent.KEYCODE_LEFT_BRACKET, 0x2f, KeyEvent.KEYCODE_RIGHT_BRACKET, 0x30,
            KeyEvent.KEYCODE_BACKSLASH, 0x31, KeyEvent.KEYCODE_SEMICOLON, 0x33,
            KeyEvent.KEYCODE_APOSTROPHE, 0x34, KeyEvent.KEYCODE_GRAVE, 0x35,
            KeyEvent.KEYCODE_COMMA, 0x36, KeyEvent.KEYCODE_PERIOD, 0x37,
            KeyEvent.KEYCODE_SLASH, 0x38, KeyEvent.KEYCODE_CAPS_LOCK, 0x39,
            KeyEvent.KEYCODE_INSERT, 0x49, KeyEvent.KEYCODE_MOVE_HOME, 0x4a,
            KeyEvent.KEYCODE_PAGE_UP, 0x4b, KeyEvent.KEYCODE_FORWARD_DEL, 0x4c,
            KeyEvent.KEYCODE_MOVE_END, 0x4d, KeyEvent.KEYCODE_PAGE_DOWN, 0x4e,
            KeyEvent.KEYCODE_DPAD_RIGHT, 0x4f, KeyEvent.KEYCODE_DPAD_LEFT, 0x50,
            KeyEvent.KEYCODE_DPAD_DOWN, 0x51, KeyEvent.KEYCODE_DPAD_UP, 0x52,
        };
        for (int i = 0; i < map.length; i += 2) KEYS.put(map[i], map[i + 1]);
        for (int i = 0; i < 26; i++) KEYS.put(KeyEvent.KEYCODE_A + i, 0x04 + i);
        for (int i = 0; i < 9; i++) KEYS.put(KeyEvent.KEYCODE_1 + i, 0x1e + i);
        KEYS.put(KeyEvent.KEYCODE_0, 0x27);
        for (int i = 0; i < 12; i++) KEYS.put(KeyEvent.KEYCODE_F1 + i, 0x3a + i);
    }

    /** Usage in the low byte, modifiers in the next one; 0 when the US layout has no such key. */
    static int forChar(char c) {
        if (c >= 'a' && c <= 'z') return 0x04 + c - 'a';
        if (c >= 'A' && c <= 'Z') return 0x04 + c - 'A' | SHIFT << 8;
        if (c == 0) return 0;
        if (c == '\u2019' || c == '\u2018') c = '\'';
        if (c == '\u201c' || c == '\u201d') c = '"';
        if (c == '\u00a0') c = ' ';
        int i = PLAIN.indexOf(c);
        if (i >= 0) return 0x1e + i;
        i = SHIFTED.indexOf(c);
        return i >= 0 ? 0x1e + i | SHIFT << 8 : 0;
    }

    static int forKeyCode(int keyCode) {
        return KEYS.get(keyCode);
    }

    private static byte[] bytes(int... v) {
        byte[] b = new byte[v.length];
        for (int i = 0; i < v.length; i++) b[i] = (byte) v[i];
        return b;
    }
}
