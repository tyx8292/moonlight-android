package com.limelight.binding.input.keymapper;

import java.util.ArrayList;
import java.util.List;

/**
 * Catalog of mappable actions: Windows VK codes for keyboard keys and
 * pseudo codes (&gt;= 1000) for mouse buttons / wheel.
 */
public class KeyMapCatalog {
    public static final int MOUSE_LEFT = 1001;
    public static final int MOUSE_RIGHT = 1002;
    public static final int MOUSE_MIDDLE = 1003;
    public static final int MOUSE_X1 = 1004;
    public static final int MOUSE_X2 = 1005;
    public static final int WHEEL_UP = 1006;
    public static final int WHEEL_DOWN = 1007;
    public static final int WHEEL_BOTH = 1008;

    public static class KeyDef {
        public final String label;
        public final int code;
        public final String group;

        KeyDef(String label, int code, String group) {
            this.label = label;
            this.code = code;
            this.group = group;
        }
    }

    private static final List<KeyDef> ALL = new ArrayList<>();

    static {
        String gMouse = "鼠标";
        String gMod = "修饰与常用";
        String gLetter = "字母";
        String gDigit = "数字";
        String gFunc = "F 功能键";
        String gNav = "方向与编辑";
        String gSym = "符号";
        String gNum = "小键盘";

        // Mouse
        add(gMouse, "左键", MOUSE_LEFT);
        add(gMouse, "右键", MOUSE_RIGHT);
        add(gMouse, "中键", MOUSE_MIDDLE);
        add(gMouse, "侧键 1", MOUSE_X1);
        add(gMouse, "侧键 2", MOUSE_X2);
        add(gMouse, "滚轮上", WHEEL_UP);
        add(gMouse, "滚轮下", WHEEL_DOWN);
        add(gMouse, "双向滚轮", WHEEL_BOTH);

        // Modifiers & common
        add(gMod, "Ctrl", 0xA2);
        add(gMod, "Shift", 0xA0);
        add(gMod, "Alt", 0xA4);
        add(gMod, "Win", 0x5B);
        add(gMod, "Tab", 0x09);
        add(gMod, "Space", 0x20);
        add(gMod, "Enter", 0x0D);
        add(gMod, "Backspace", 0x08);
        add(gMod, "Esc", 0x1B);
        add(gMod, "Caps Lock", 0x14);
        add(gMod, "Menu", 0x5D);
        add(gNav, "PrtSc", 0x2C);
        add(gNav, "Scroll", 0x91);
        add(gNav, "Pause", 0x13);
        add(gMod, "Num Lock", 0x90);

        // Letters
        for (char c = 'A'; c <= 'Z'; c++) {
            add(gLetter, String.valueOf(c), (int) c);
        }

        // Digits
        for (char c = '0'; c <= '9'; c++) {
            add(gDigit, String.valueOf(c), (int) c);
        }

        // Function keys
        for (int i = 1; i <= 12; i++) {
            add(gFunc, "F" + i, 0x70 + (i - 1));
        }

        // Navigation / editing
        add(gNav, "↑", 0x26);
        add(gNav, "↓", 0x28);
        add(gNav, "←", 0x25);
        add(gNav, "→", 0x27);
        add(gNav, "Home", 0x24);
        add(gNav, "End", 0x23);
        add(gNav, "Page Up", 0x21);
        add(gNav, "Page Down", 0x22);
        add(gNav, "Insert", 0x2D);
        add(gNav, "Delete", 0x2E);

        // Symbols
        add(gSym, "-", 0xBD);
        add(gSym, "=", 0xBB);
        add(gSym, "[", 0xDB);
        add(gSym, "]", 0xDD);
        add(gSym, "\\", 0xDC);
        add(gSym, ";", 0xBA);
        add(gSym, "'", 0xDE);
        add(gSym, ",", 0xBC);
        add(gSym, ".", 0xBE);
        add(gSym, "/", 0xBF);
        add(gSym, "`", 0xC0);

        // Numpad
        for (int i = 0; i <= 9; i++) {
            add(gNum, "Num " + i, 0x60 + i);
        }
        add(gNum, "Num *", 0x6A);
        add(gNum, "Num +", 0x6B);
        add(gNum, "Num -", 0x6D);
        add(gNum, "Num .", 0x6E);
        add(gNum, "Num /", 0x6F);
    }

    private static void add(String group, String label, int code) {
        ALL.add(new KeyDef(label, code, group));
    }

    public static List<KeyDef> all() {
        return ALL;
    }

    public static KeyDef find(int code) {
        for (KeyDef d : ALL) {
            if (d.code == code) {
                return d;
            }
        }
        return null;
    }

    public static String labelFor(int code) {
        KeyDef d = find(code);
        if (d != null) {
            return d.label;
        }
        if (code <= 0xFF) {
            return "VK-" + code;
        }
        return String.valueOf(code);
    }

    public static boolean isMouseAction(int code) {
        return code >= 1001 && code <= 1008;
    }

    /** Build the display label for a mapping from its codes. */
    public static String defaultLabel(int[] codes) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < codes.length; i++) {
            if (i > 0) {
                sb.append('+');
            }
            sb.append(labelFor(codes[i]));
        }
        return sb.toString();
    }
}
