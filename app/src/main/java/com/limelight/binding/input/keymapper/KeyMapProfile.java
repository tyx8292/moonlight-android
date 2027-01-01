package com.limelight.binding.input.keymapper;

import java.util.ArrayList;
import java.util.List;

/** A key mapping plan ("方案") and its button entries. */
public class KeyMapProfile {
    public String id;
    public String name;
    public final List<Entry> entries = new ArrayList<>();

    public KeyMapProfile(String id, String name) {
        this.id = id;
        this.name = name;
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

        public boolean isCombo() {
            return codes.length > 1;
        }
    }
}
