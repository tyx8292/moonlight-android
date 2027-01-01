package com.limelight.binding.input.keymapper;

import java.util.ArrayList;
import java.util.List;

/** A key mapping plan ("方案") and its button entries. */
public class KeyMapProfile {
    public static final String TYPE_KEY = "key";
    public static final String TYPE_WHEEL = "wheel";
    public static final String TYPE_FUNC = "func";

    // Function kinds (Entry.type == TYPE_FUNC)
    public static final String FUNC_HIDE = "hide";          // 一键隐藏所有按键
    public static final String FUNC_ZOOM = "zoom";          // 界面快捷放大
    public static final String FUNC_RIGHTCLICK = "rightclick"; // 鼠标右键模式
    public static final String FUNC_WHEEL_MENU = "wheelmenu"; // 轮盘功能夹
    public static final String FUNC_LIST_MENU = "listmenu";   // 列表功能夹
    public static final String FUNC_MACRO = "macro";          // 宏按键
    public static final String FUNC_KEYBOARD = "keyboard";    // 键盘输入
    public static final String FUNC_LOOK = "look";            // 3D 视角控制

    public String id;
    public String name;
    public final List<Entry> entries = new ArrayList<>();

    public KeyMapProfile(String id, String name) {
        this.id = id;
        this.name = name;
    }

    /** One slot of a function clip (轮盘功能夹 / 列表功能夹) or one step of a macro. */
    public static class Slot {
        public String label = "";
        public int[] codes = new int[0];

        public Slot() {
        }

        public Slot(String label, int[] codes) {
            this.label = label;
            this.codes = codes == null ? new int[0] : codes;
        }

        public Slot copy() {
            return new Slot(label, codes == null ? new int[0] : codes.clone());
        }
    }

    public static class Entry {
        /** Display label shown on the on-screen button. */
        public String label = "";
        /** One or more KeyMapCatalog codes (keyboard VK or mouse pseudo codes). */
        public int[] codes = new int[0];
        /** Center position as a fraction (0..1) of the parent width/height. */
        public float x = 0.5f;
        public float y = 0.5f;
        /** Button diameter in dp. */
        public float sizeDp = 48f;
        /** Button opacity (0.15..1). */
        public float alpha = 0.65f;

        /** TYPE_KEY (default), TYPE_WHEEL or TYPE_FUNC. */
        public String type = TYPE_KEY;
        /** For TYPE_FUNC: one of the FUNC_* constants. */
        public String func = "";
        /** For TYPE_WHEEL: direction codes, index 0=up 1=down 2=left 3=right. */
        public int[] wheelCodes = new int[]{'W', 'S', 'A', 'D'};
        /** For TYPE_WHEEL: 自由摇杆（左半屏触发） instead of a fixed wheel. */
        public boolean floating = false;
        /** For FUNC_WHEEL_MENU: scale of the expanded radial wheel (1 = default). */
        public float expandedScale = 1f;
        /** Function clip slots / macro steps / look pad sensitivity etc. */
        public final List<Slot> slots = new ArrayList<>();

        public Entry() {
        }

        public Entry(String label, int[] codes, float x, float y, float sizeDp, float alpha) {
            this.label = label;
            this.codes = codes;
            this.x = x;
            this.y = y;
            this.sizeDp = sizeDp;
            this.alpha = alpha;
        }

        public static Entry wheel(String label, int[] wheelCodes, float x, float y, float sizeDp, float alpha) {
            Entry e = new Entry(label, new int[0], x, y, sizeDp, alpha);
            e.type = TYPE_WHEEL;
            e.wheelCodes = wheelCodes.clone();
            return e;
        }

        public static Entry func(String func, String label, float x, float y, float sizeDp, float alpha) {
            Entry e = new Entry(label, new int[0], x, y, sizeDp, alpha);
            e.type = TYPE_FUNC;
            e.func = func;
            return e;
        }

        public boolean isCombo() {
            return TYPE_KEY.equals(type) && codes.length > 1;
        }

        public boolean isWheel() {
            return TYPE_WHEEL.equals(type);
        }

        public boolean isFunc() {
            return TYPE_FUNC.equals(type);
        }

        public boolean isFunc(String f) {
            return TYPE_FUNC.equals(type) && f.equals(func);
        }

        public Entry copy() {
            Entry e = new Entry();
            e.label = label;
            e.codes = codes == null ? new int[0] : codes.clone();
            e.x = x;
            e.y = y;
            e.sizeDp = sizeDp;
            e.alpha = alpha;
            e.type = type;
            e.func = func;
            e.wheelCodes = wheelCodes == null ? new int[]{'W', 'S', 'A', 'D'} : wheelCodes.clone();
            e.floating = floating;
            e.expandedScale = expandedScale;
            for (Slot s : slots) {
                e.slots.add(s.copy());
            }
            return e;
        }
    }
}
