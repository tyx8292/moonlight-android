package com.limelight.binding.input.keymapper;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.drawable.GradientDrawable;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.style.ForegroundColorSpan;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Full-screen "virtual keyboard" setup panel, modelled after the reference app:
 *  - 主键盘: full PC keyboard layout, tap a key to add it to the on-screen layout
 *  - 鼠标按键与轮盘: WASD / arrow wheels and mouse button cards
 *  - 功能键: hide-all, quick zoom, right-click mode, radial clip, list clip, macro, keyboard input
 *  - wheel key editor, function clip editor (select 2..6 buttons then arrange slots)
 */
public class VirtualKeyboardPanel {
    public interface Listener {
        List<KeyMapProfile.Entry> entries();

        void onAddEntry(KeyMapProfile.Entry e);

        void onRemoveEntries(List<KeyMapProfile.Entry> entries);

        void onEntryUpdated(KeyMapProfile.Entry e);

        void onClosed();
    }

    private interface KeyTap {
        void onKey(String label, int code);
    }

    private interface IntTap {
        void onTap(int index);
    }

    private static final int BG = 0xFF17171B;
    private static final int BAR = 0xFF1B1B20;
    private static final int CARD = 0xFF2A2A31;
    private static final int KEY_BG = 0xFF33333B;
    private static final int TEXT = 0xFFE9E9EF;
    private static final int SUB = 0xFF8E8E99;
    private static final int BLUE = 0xFF3D7BFF;

    private final Context context;
    private final Listener listener;
    private final float d;
    private int W, H;

    private final FrameLayout root;
    private final List<Runnable> history = new ArrayList<>();

    // ADD page state
    private int addTab = 0;
    private boolean numPad = false;

    // generic sub-page state
    private KeyMapProfile.Entry wheelTarget;
    private int[] wheelEditCodes;
    private int pendingDir;

    private String funcKind;
    private List<KeyMapProfile.Slot> editSlots;
    private KeyMapProfile.Entry editingMenu;
    private final List<KeyMapProfile.Entry> picked = new ArrayList<>();

    private KeyMapProfile.Entry macroTarget;
    private final List<KeyMapProfile.Slot> macroSteps = new ArrayList<>();

    private final LinkedHashMap<Integer, String> comboPick = new LinkedHashMap<>();

    // pick single key page callback
    private KeyTap pickCallback;
    private int pickCurrentCode = -1;

    private final Runnable addPage = new Runnable() {
        @Override
        public void run() {
            renderAddPage();
        }
    };
    private final Runnable wheelKeysPage = new Runnable() {
        @Override
        public void run() {
            renderWheelKeysPage();
        }
    };
    private final Runnable funcSelectPage = new Runnable() {
        @Override
        public void run() {
            renderFuncSelectPage();
        }
    };
    private final Runnable funcEditPage = new Runnable() {
        @Override
        public void run() {
            renderFuncEditPage();
        }
    };
    private final Runnable comboPage = new Runnable() {
        @Override
        public void run() {
            renderComboPage();
        }
    };
    private final Runnable macroPage = new Runnable() {
        @Override
        public void run() {
            renderMacroPage();
        }
    };

    public VirtualKeyboardPanel(Context context, Listener listener, int width, int height) {
        this.context = context;
        this.listener = listener;
        this.d = context.getResources().getDisplayMetrics().density;
        this.W = width;
        this.H = height;
        root = new FrameLayout(context);
        root.setBackgroundColor(BG);
        root.setClickable(true);
        root.setVisibility(View.GONE);
    }

    public View getView() {
        return root;
    }

    public boolean isOpen() {
        return root.getVisibility() == View.VISIBLE;
    }

    /** Keep the panel's layout math in sync with the real container size (rotation). */
    public void setScreenSize(int w, int h) {
        if (w > 0 && h > 0) {
            W = w;
            H = h;
        }
    }

    public void close() {
        if (root.getVisibility() != View.VISIBLE) {
            return;
        }
        root.setVisibility(View.GONE);
        root.removeAllViews();
        history.clear();
        listener.onClosed();
    }

    // ------------------------------------------------------------------------------------
    // Public entry points
    // ------------------------------------------------------------------------------------

    public void openAdd() {
        history.clear();
        root.setVisibility(View.VISIBLE);
        navigate(addPage);
    }

    public void openWheelKeys(KeyMapProfile.Entry e) {
        wheelTarget = e;
        wheelEditCodes = e.wheelCodes != null && e.wheelCodes.length == 4
                ? e.wheelCodes.clone() : new int[]{'W', 'S', 'A', 'D'};
        history.clear();
        root.setVisibility(View.VISIBLE);
        navigate(wheelKeysPage);
    }

    public void openMenuFlow(KeyMapProfile.Entry existing, String kind) {
        editingMenu = existing;
        funcKind = kind;
        if (existing != null) {
            editSlots = new ArrayList<>();
            for (KeyMapProfile.Slot s : existing.slots) {
                editSlots.add(s.copy());
            }
            history.clear();
            root.setVisibility(View.VISIBLE);
            navigate(funcEditPage);
        } else {
            picked.clear();
            editSlots = null;
            history.clear();
            root.setVisibility(View.VISIBLE);
            navigate(funcSelectPage);
        }
    }

    public void openMacroEditor(KeyMapProfile.Entry existing) {
        macroTarget = existing;
        macroSteps.clear();
        if (existing != null) {
            for (KeyMapProfile.Slot s : existing.slots) {
                macroSteps.add(s.copy());
            }
        }
        history.clear();
        root.setVisibility(View.VISIBLE);
        navigate(macroPage);
    }

    public void openCombo() {
        comboPick.clear();
        history.clear();
        root.setVisibility(View.VISIBLE);
        navigate(comboPage);
    }

    public boolean handleBack() {
        if (!isOpen()) {
            return false;
        }
        if (history.size() > 1) {
            history.remove(history.size() - 1);
            history.get(history.size() - 1).run();
        } else {
            close();
        }
        return true;
    }

    private void navigate(Runnable page) {
        history.add(page);
        page.run();
    }

    private void show(Runnable page) {
        root.removeAllViews();
        page.run();
    }

    private void goBack() {
        if (history.size() > 1) {
            history.remove(history.size() - 1);
            history.get(history.size() - 1).run();
        }
    }

    // ------------------------------------------------------------------------------------
    // UI helpers
    // ------------------------------------------------------------------------------------

    private int dp(float v) {
        return Math.round(v * d);
    }

    private static GradientDrawable round(int color, float radiusPx) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(radiusPx);
        return g;
    }

    private static GradientDrawable roundStroke(int color, float radiusPx, int strokeColor, float strokePx) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(radiusPx);
        g.setStroke(Math.max(1, Math.round(strokePx)), strokeColor);
        return g;
    }

    private TextView text(CharSequence s, float sp, int color, boolean bold) {
        TextView tv = new TextView(context);
        tv.setText(s);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        tv.setTextColor(color);
        if (bold) {
            tv.setTypeface(tv.getTypeface(), android.graphics.Typeface.BOLD);
        }
        tv.setIncludeFontPadding(false);
        return tv;
    }

    private TextView blueButton(String s, float sp, View.OnClickListener onClick) {
        TextView tv = text(s, sp, 0xFFFFFFFF, true);
        tv.setGravity(Gravity.CENTER);
        tv.setBackground(round(BLUE, dp(6)));
        tv.setPadding(dp(12), dp(6), dp(12), dp(6));
        tv.setOnClickListener(onClick);
        return tv;
    }

    private View spacer(int w, int h) {
        View v = new View(context);
        v.setLayoutParams(new LinearLayout.LayoutParams(w, h));
        return v;
    }

    private SpannableString span(String a, String highlight, String b) {
        SpannableString ss = new SpannableString(a + highlight + b);
        ss.setSpan(new ForegroundColorSpan(BLUE), a.length(), a.length() + highlight.length(),
                Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        return ss;
    }

    /** Header bar: back arrow, centered title, optional right view. */
    private View buildHeader(CharSequence title, View right) {
        FrameLayout bar = new FrameLayout(context);
        bar.setBackgroundColor(BAR);
        FrameLayout.LayoutParams blp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, dp(46));
        bar.setLayoutParams(blp);

        TextView back = text("‹", 26, TEXT, false);
        back.setGravity(Gravity.CENTER);
        back.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                handleBack();
            }
        });
        FrameLayout.LayoutParams bl = new FrameLayout.LayoutParams(dp(48), dp(46));
        bl.gravity = Gravity.LEFT | Gravity.CENTER_VERTICAL;
        bar.addView(back, bl);

        TextView tv = text(title, 14, TEXT, false);
        tv.setGravity(Gravity.CENTER);
        tv.setSingleLine(true);
        tv.setEllipsize(android.text.TextUtils.TruncateAt.END);
        FrameLayout.LayoutParams tl = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT);
        tl.leftMargin = dp(52);
        tl.rightMargin = dp(52);
        if (right != null) {
            right.measure(View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
                    View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
            tl.rightMargin = right.getMeasuredWidth() + dp(20);
            FrameLayout.LayoutParams rl = new FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT);
            rl.gravity = Gravity.RIGHT | Gravity.CENTER_VERTICAL;
            rl.rightMargin = dp(10);
            bar.addView(right, rl);
        }
        bar.addView(tv, tl);
        return bar;
    }

    private FrameLayout.LayoutParams headerLp() {
        return new FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, dp(46));
    }

    private FrameLayout.LayoutParams contentLp() {
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT);
        lp.topMargin = dp(46);
        return lp;
    }

    // ------------------------------------------------------------------------------------
    // Key definitions for the main keyboard tab
    // ------------------------------------------------------------------------------------

    private static class KDef {
        final String label;
        final int code;
        final float weight;

        KDef(String label, int code, float weight) {
            this.label = label;
            this.code = code;
            this.weight = weight;
        }
    }

    private static KDef k(String label, int code) {
        return new KDef(label, code, 1f);
    }

    private static KDef k(String label, int code, float weight) {
        return new KDef(label, code, weight);
    }

    private static KDef gap(float weight) {
        return new KDef(null, -1, weight);
    }

    private List<KDef[]> mainKeyboardRows() {
        List<KDef[]> rows = new ArrayList<>();
        rows.add(new KDef[]{
                k("Esc", 0x1B, 1.3f), gap(0.55f),
                k("F1", 0x70), k("F2", 0x71), k("F3", 0x72), k("F4", 0x73), gap(0.55f),
                k("F5", 0x74), k("F6", 0x75), k("F7", 0x76), k("F8", 0x77), gap(0.55f),
                k("F9", 0x78), k("F10", 0x79), k("F11", 0x7A), k("F12", 0x7B)
        });
        rows.add(new KDef[]{
                k("`", 0xC0), k("1", '1'), k("2", '2'), k("3", '3'), k("4", '4'), k("5", '5'),
                k("6", '6'), k("7", '7'), k("8", '8'), k("9", '9'), k("0", '0'),
                k("-", 0xBD), k("=", 0xBB), k("⌫", 0x08, 2f)
        });
        rows.add(new KDef[]{
                k("Tab", 0x09, 1.5f), k("Q", 'Q'), k("W", 'W'), k("E", 'E'), k("R", 'R'), k("T", 'T'),
                k("Y", 'Y'), k("U", 'U'), k("I", 'I'), k("O", 'O'), k("P", 'P'),
                k("[", 0xDB), k("]", 0xDD), k("\\", 0xDC, 1.5f)
        });
        rows.add(new KDef[]{
                k("Caps", 0x14, 1.75f), k("A", 'A'), k("S", 'S'), k("D", 'D'), k("F", 'F'), k("G", 'G'),
                k("H", 'H'), k("J", 'J'), k("K", 'K'), k("L", 'L'), k(";", 0xBA), k("'", 0xDE),
                k("Enter", 0x0D, 2.25f)
        });
        rows.add(new KDef[]{
                k("Shift", 0xA0, 2.5f), k("Z", 'Z'), k("X", 'X'), k("C", 'C'), k("V", 'V'), k("B", 'B'),
                k("N", 'N'), k("M", 'M'), k(",", 0xBC), k(".", 0xBE), k("/", 0xBF), k("Shift", 0xA0, 2.5f)
        });
        rows.add(new KDef[]{
                k("Ctrl", 0xA2, 1.25f), k("Win", 0x5B, 1.25f), k("Alt", 0xA4, 1.25f),
                k("Space", 0x20, 6f), k("Alt", 0xA4, 1.25f), k("Win", 0x5B, 1.25f),
                k("Menu", 0x5D, 1.25f), k("Ctrl", 0xA2, 1.25f)
        });
        return rows;
    }

    private List<KDef[]> navRows() {
        List<KDef[]> rows = new ArrayList<>();
        rows.add(new KDef[]{k("PrtSc", 0x2C), k("Scroll", 0x91), k("Pause", 0x13)});
        rows.add(new KDef[]{k("Ins", 0x2D), k("Home", 0x24), k("PgUp", 0x21)});
        rows.add(new KDef[]{k("Del", 0x2E), k("End", 0x23), k("PgDn", 0x22)});
        rows.add(new KDef[]{null, k("↑", 0x26), null});
        rows.add(new KDef[]{k("←", 0x25), k("↓", 0x28), k("→", 0x27)});
        return rows;
    }

    private List<KDef[]> numRows() {
        List<KDef[]> rows = new ArrayList<>();
        rows.add(new KDef[]{k("Num", 0x90), k("/", 0x6F), k("*", 0x6A), k("-", 0x6D)});
        rows.add(new KDef[]{k("7", 0x67), k("8", 0x68), k("9", 0x69), k("+", 0x6B)});
        rows.add(new KDef[]{k("4", 0x64), k("5", 0x65), k("6", 0x66), null});
        rows.add(new KDef[]{k("1", 0x61), k("2", 0x62), k("3", 0x63), null});
        rows.add(new KDef[]{k("0", 0x60), k(".", 0x6E), null, null});
        return rows;
    }

    // ------------------------------------------------------------------------------------
    // Keyboard view builder (used by 主键盘 tab and picker pages)
    // ------------------------------------------------------------------------------------

    private View buildMainKeyboardView(KeyTap cb, int keyHeightPx) {
        LinearLayout rowWrap = new LinearLayout(context);
        rowWrap.setOrientation(LinearLayout.HORIZONTAL);
        rowWrap.setPadding(dp(10), dp(6), dp(10), dp(8));

        LinearLayout main = new LinearLayout(context);
        main.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams mlp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f);
        mlp.rightMargin = dp(8);
        rowWrap.addView(main, mlp);

        int gap = dp(4);
        for (KDef[] row : mainKeyboardRows()) {
            main.addView(buildKeyRow(row, cb, keyHeightPx, true), rowLp(gap));
        }

        FrameLayout right = new FrameLayout(context);
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 0.33f);
        rowWrap.addView(right, rlp);

        LinearLayout rightCol = new LinearLayout(context);
        rightCol.setOrientation(LinearLayout.VERTICAL);
        FrameLayout.LayoutParams rclp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT);
        right.addView(rightCol, rclp);

        // row 0: 控制键 / 数字键 segmented toggle
        LinearLayout seg = new LinearLayout(context);
        seg.setOrientation(LinearLayout.HORIZONTAL);
        seg.setBackground(round(0xFF2A2A31, dp(6)));
        LinearLayout.LayoutParams segLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, keyHeightPx);
        segLp.bottomMargin = gap;
        rightCol.addView(seg, segLp);
        String[] segLabels = {"控制键", "数字键"};
        for (int i = 0; i < 2; i++) {
            final boolean active = (numPad == (i == 1));
            TextView t = text(segLabels[i], 12, active ? 0xFFFFFFFF : SUB, active);
            t.setGravity(Gravity.CENTER);
            if (active) {
                t.setBackground(round(BLUE, dp(6)));
            }
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f);
            lp.setMargins(dp(2), dp(2), dp(2), dp(2));
            final int idx = i;
            t.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    if (numPad != (idx == 1)) {
                        numPad = (idx == 1);
                        show(addPage);
                    }
                }
            });
            seg.addView(t, lp);
        }

        List<KDef[]> rows = numPad ? numRows() : navRows();
        for (int r = 0; r < rows.size(); r++) {
            KDef[] row = rows.get(r);
            LinearLayout lr = new LinearLayout(context);
            lr.setOrientation(LinearLayout.HORIZONTAL);
            for (KDef def : row) {
                if (def == null) {
                    lr.addView(spacer(0, 0), new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f));
                    continue;
                }
                lr.addView(makeKeyView(def.label, def.code, 12, cb, keyHeightPx),
                        new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, def.weight));
            }
            rightCol.addView(lr, rowLp(gap));
        }
        return rowWrap;
    }

    private LinearLayout.LayoutParams rowLp(int gap) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f);
        lp.bottomMargin = gap;
        return lp;
    }

    private View buildKeyRow(KDef[] row, KeyTap cb, int keyHeightPx, boolean flexible) {
        LinearLayout lr = new LinearLayout(context);
        lr.setOrientation(LinearLayout.HORIZONTAL);
        for (KDef def : row) {
            if (def == null || def.code < 0) {
                lr.addView(new View(context),
                        new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, def == null ? 1f : def.weight));
                continue;
            }
            lr.addView(makeKeyView(def.label, def.code, 12, cb, keyHeightPx),
                    new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, def.weight));
        }
        return lr;
    }

    private TextView makeKeyView(String label, int code, float sp, final KeyTap cb, int keyHeightPx) {
        TextView t = text(label, label.length() > 2 ? sp - 1 : sp, TEXT, false);
        t.setGravity(Gravity.CENTER);
        t.setSingleLine(true);
        t.setBackground(round(KEY_BG, dp(5)));
        t.setPadding(dp(1), 0, dp(1), 0);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, keyHeightPx);
        lp.setMargins(dp(2), dp(2), dp(2), dp(2));
        t.setLayoutParams(lp);
        t.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                cb.onKey(label, code);
            }
        });
        return t;
    }

    private int estimateKeyHeight(int rows) {
        int avail = H - dp(46) - dp(40) - dp(14);
        int gap = dp(4);
        int h = (avail - gap * rows) / rows;
        return Math.max(dp(24), Math.min(dp(46), h));
    }

    // ------------------------------------------------------------------------------------
    // ADD page (with 3 tabs)
    // ------------------------------------------------------------------------------------

    private void renderAddPage() {
        root.removeAllViews();
        root.addView(buildHeader(span("点击下方按键 ", "添加对应按键", " 到主屏"), null), headerLp());

        // tabs
        LinearLayout tabs = new LinearLayout(context);
        tabs.setOrientation(LinearLayout.HORIZONTAL);
        FrameLayout.LayoutParams tlp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, dp(40));
        tlp.topMargin = dp(46);
        tabs.setBackgroundColor(BAR);
        String[] names = {"主键盘", "鼠标按键与轮盘", "功能键"};
        for (int i = 0; i < 3; i++) {
            final int idx = i;
            boolean active = addTab == i;
            LinearLayout tab = new LinearLayout(context);
            tab.setOrientation(LinearLayout.VERTICAL);
            tab.setGravity(Gravity.CENTER);
            TextView t = text(names[i], 13, active ? BLUE : SUB, active);
            t.setGravity(Gravity.CENTER);
            LinearLayout.LayoutParams labelLp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            labelLp.gravity = Gravity.CENTER;
            tab.addView(t, labelLp);
            View line = new View(context);
            line.setBackgroundColor(BLUE);
            LinearLayout.LayoutParams llp = new LinearLayout.LayoutParams(dp(30), dp(3));
            llp.gravity = Gravity.CENTER;
            llp.topMargin = dp(5);
            line.setLayoutParams(llp);
            line.setVisibility(active ? View.VISIBLE : View.INVISIBLE);
            tab.addView(line);
            tab.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    if (addTab != idx) {
                        addTab = idx;
                        show(addPage);
                    }
                }
            });
            tabs.addView(tab, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f));
        }
        root.addView(tabs, tlp);

        View content;
        if (addTab == 0) {
            content = buildMainKeyboardTab();
        } else if (addTab == 1) {
            content = buildMouseTab();
        } else {
            content = buildFuncTab();
        }
        FrameLayout.LayoutParams clp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT);
        clp.topMargin = dp(86);
        root.addView(content, clp);
    }

    private View buildMainKeyboardTab() {
        final int keyH = estimateKeyHeight(6);
        return buildMainKeyboardView(new KeyTap() {
            @Override
            public void onKey(String label, int code) {
                addSimpleEntry(label, new int[]{code});
            }
        }, keyH);
    }

    private int nextPlaceIndex() {
        List<KeyMapProfile.Entry> list = listener.entries();
        int n = list == null ? 0 : list.size();
        return n;
    }

    private void addSimpleEntry(String label, int[] codes) {
        int n = nextPlaceIndex();
        float x = 0.34f + (n % 5) * 0.06f;
        float y = 0.42f + ((n / 5) % 4) * 0.10f;
        KeyMapProfile.Entry e = new KeyMapProfile.Entry(label, codes, x, y,
                codes.length > 1 ? 56f : 46f, 0.72f);
        listener.onAddEntry(e);
        toast("已添加：" + label);
    }

    private void toast(String s) {
        android.widget.Toast.makeText(context, s, android.widget.Toast.LENGTH_SHORT).show();
    }

    // ------------------------------------------------------------------------------------
    // 鼠标按键与轮盘 tab
    // ------------------------------------------------------------------------------------

    private View buildMouseTab() {
        LinearLayout wrap = new LinearLayout(context);
        wrap.setOrientation(LinearLayout.HORIZONTAL);
        wrap.setPadding(dp(10), dp(8), dp(10), dp(10));

        // wheel cards
        LinearLayout left = new LinearLayout(context);
        left.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams llp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f);
        llp.rightMargin = dp(8);
        wrap.addView(left, llp);

        left.addView(buildWheelCard(new String[]{"W", "A", "S", "D"}, "WASD轮盘",
                new int[]{'W', 'S', 'A', 'D'}), cardLp(dp(8), 1f));

        left.addView(buildWheelCard(new String[]{"↑", "←", "↓", "→"}, "方向轮盘",
                new int[]{0x26, 0x28, 0x25, 0x27}), cardLp(0, 1f));

        // mouse grid 4x2
        LinearLayout gridWrap = new LinearLayout(context);
        gridWrap.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams glp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1.55f);
        glp.leftMargin = dp(8);
        wrap.addView(gridWrap, glp);

        String[] labels = {"左键", "右键", "中键", "上侧键", "上滚轮", "下滚轮", "双向滚轮", "下侧键"};
        int[] codes = {KeyMapCatalog.MOUSE_LEFT, KeyMapCatalog.MOUSE_RIGHT, KeyMapCatalog.MOUSE_MIDDLE,
                KeyMapCatalog.MOUSE_X1, KeyMapCatalog.WHEEL_UP, KeyMapCatalog.WHEEL_DOWN,
                KeyMapCatalog.WHEEL_BOTH, KeyMapCatalog.MOUSE_X2};
        String[] kinds = {"left", "right", "middle", "x1", "wheelup", "wheeldown", "wheelboth", "x2"};
        for (int r = 0; r < 2; r++) {
            LinearLayout row = new LinearLayout(context);
            row.setOrientation(LinearLayout.HORIZONTAL);
            LinearLayout.LayoutParams rowLp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f);
            rowLp.bottomMargin = r == 0 ? dp(8) : 0;
            for (int c = 0; c < 4; c++) {
                final int idx = r * 4 + c;
                LinearLayout card = new LinearLayout(context);
                card.setOrientation(LinearLayout.VERTICAL);
                card.setGravity(Gravity.CENTER);
                card.setBackground(round(CARD, dp(10)));
                card.setPadding(dp(4), dp(4), dp(4), dp(6));
                LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(0,
                        LinearLayout.LayoutParams.MATCH_PARENT, 1f);
                clp.setMargins(c == 0 ? 0 : dp(6), 0, c == 3 ? 0 : dp(6), 0);
                MouseGlyphView glyph = new MouseGlyphView(context, kinds[idx]);
                card.addView(glyph, new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));
                TextView t = text(labels[idx], 11, TEXT, false);
                t.setGravity(Gravity.CENTER);
                LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT, dp(18));
                card.addView(t, tlp);
                card.setOnClickListener(new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        addSimpleEntry(labels[idx], new int[]{codes[idx]});
                    }
                });
                row.addView(card, clp);
            }
            gridWrap.addView(row, rowLp);
        }
        return wrap;
    }

    private LinearLayout.LayoutParams cardLp(int marginStart, float weight) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, weight);
        lp.leftMargin = 0;
        lp.rightMargin = dp(4);
        return lp;
    }

    private View buildWheelCard(String[] labels, final String name, final int[] codes) {
        LinearLayout card = new LinearLayout(context);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setGravity(Gravity.CENTER);
        card.setBackground(round(CARD, dp(10)));
        card.setPadding(dp(6), dp(6), dp(6), dp(4));
        WheelPreviewView preview = new WheelPreviewView(context, labels);
        card.addView(preview, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));
        TextView t = text(name, 11, TEXT, false);
        t.setGravity(Gravity.CENTER);
        card.addView(t, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(18)));
        card.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                List<KeyMapProfile.Entry> list = listener.entries();
                int n = list == null ? 0 : list.size();
                KeyMapProfile.Entry e = KeyMapProfile.Entry.wheel(name, codes,
                        0.16f + (n % 3) * 0.04f, 0.60f + (n % 2) * 0.06f, 150f, 0.55f);
                listener.onAddEntry(e);
                toast("已添加：" + name);
            }
        });
        return card;
    }

    // ------------------------------------------------------------------------------------
    // 功能键 tab
    // ------------------------------------------------------------------------------------

    private View buildFuncTab() {
        LinearLayout col = new LinearLayout(context);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(dp(8), dp(8), dp(8), dp(8));

        // row 1: 4 cards
        LinearLayout row1 = new LinearLayout(context);
        row1.setOrientation(LinearLayout.HORIZONTAL);
        String[] t1 = {"一键隐藏所有按键", "界面快捷放大", "鼠标右键模式", "操作轮盘"};
        String[] d1 = {
                "点击可隐藏所有虚拟按键，再次点击可恢复按键显示",
                "按下后可双指缩放界面，释放手指后恢复原始画面大小",
                "按下后左键替换为右键，适用于右键行走等场景",
                "整合多个按键，按住展开轮盘，滑动选择技能按键"
        };
        int[] g1 = {GlyphView.G_HIDE, GlyphView.G_ZOOM, GlyphView.G_MOUSE, GlyphView.G_WHEEL};
        for (int i = 0; i < 4; i++) {
            final int idx = i;
            View card = buildFuncCard(t1[i], d1[i], g1[i], true);
            card.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    onFuncCard(idx);
                }
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    0, LinearLayout.LayoutParams.MATCH_PARENT, 1f);
            lp.setMargins(dp(4), 0, dp(4), dp(6));
            row1.addView(card, lp);
        }
        col.addView(row1, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));

        // row 2: 3 cards
        LinearLayout row2 = new LinearLayout(context);
        row2.setOrientation(LinearLayout.HORIZONTAL);
        String[] t2 = {"收纳盒", "宏按键", "键盘输入"};
        String[] d2 = {
                "将多个按键收纳进盒子，点击展开后选择按键，适合功能、锁定类按键",
                "可自定义多个按键连续操作，实现一键连招",
                "用于展开键盘输入，配合宏按键可实现触发按键后展开键盘"
        };
        int[] g2 = {GlyphView.G_LIST, GlyphView.G_MACRO, GlyphView.G_KEYBOARD};
        for (int i = 0; i < 3; i++) {
            final int idx = i;
            View card = buildFuncCard(t2[i], d2[i], g2[i], false);
            card.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    onFuncCard(4 + idx);
                }
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    0, LinearLayout.LayoutParams.MATCH_PARENT, 1f);
            lp.setMargins(dp(4), dp(2), dp(4), 0);
            row2.addView(card, lp);
        }
        col.addView(row2, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1.15f));
        return col;
    }

    private View buildFuncCard(String title, String desc, int glyph, boolean compact) {
        LinearLayout card = new LinearLayout(context);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setGravity(Gravity.CENTER_HORIZONTAL);
        card.setBackground(round(CARD, dp(10)));
        card.setPadding(dp(8), dp(compact ? 8 : 12), dp(8), dp(8));

        GlyphView gv = new GlyphView(context, glyph, dp(compact ? 26 : 34));
        LinearLayout.LayoutParams glp = new LinearLayout.LayoutParams(dp(compact ? 26 : 34), dp(compact ? 26 : 34));
        glp.bottomMargin = dp(compact ? 4 : 8);
        card.addView(gv, glp);

        TextView t = text(title, compact ? 13 : 15, TEXT, true);
        t.setGravity(Gravity.CENTER);
        card.addView(t);

        TextView d = text(desc, compact ? 9.5f : 10.5f, SUB, false);
        d.setGravity(Gravity.CENTER);
        d.setLineSpacing(dp(1), 1f);
        LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        dlp.topMargin = dp(4);
        card.addView(d, dlp);
        return card;
    }

    private void onFuncCard(int index) {
        List<KeyMapProfile.Entry> list = listener.entries();
        int n = list == null ? 0 : list.size();
        float x = 0.50f + (n % 4) * 0.05f;
        float y = 0.30f + (n % 3) * 0.06f;
        switch (index) {
            case 0:
                listener.onAddEntry(KeyMapProfile.Entry.func(KeyMapProfile.FUNC_HIDE, "隐藏", x, y, 46f, 0.72f));
                toast("已添加：一键隐藏所有按键");
                break;
            case 1:
                listener.onAddEntry(KeyMapProfile.Entry.func(KeyMapProfile.FUNC_ZOOM, "放大", x, y, 46f, 0.72f));
                toast("已添加：界面快捷放大");
                break;
            case 2:
                listener.onAddEntry(KeyMapProfile.Entry.func(KeyMapProfile.FUNC_RIGHTCLICK, "右键", x, y, 46f, 0.72f));
                toast("已添加：鼠标右键模式");
                break;
            case 3:
                openMenuFlow(null, KeyMapProfile.FUNC_WHEEL_MENU);
                break;
            case 4:
                openMenuFlow(null, KeyMapProfile.FUNC_LIST_MENU);
                break;
            case 5:
                openMacroEditor(null);
                break;
            case 6:
                listener.onAddEntry(KeyMapProfile.Entry.func(KeyMapProfile.FUNC_KEYBOARD, "键盘", x, y, 46f, 0.72f));
                toast("已添加：键盘输入");
                break;
            default:
                break;
        }
    }

    // ------------------------------------------------------------------------------------
    // Wheel key editor page
    // ------------------------------------------------------------------------------------

    private void renderWheelKeysPage() {
        root.removeAllViews();
        TextView save = blueButton("保存", 13, new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (wheelTarget != null) {
                    wheelTarget.wheelCodes = wheelEditCodes.clone();
                    listener.onEntryUpdated(wheelTarget);
                }
                close();
            }
        });
        root.addView(buildHeader("点击下方按键以编辑轮盘按键", save), headerLp());

        LinearLayout row = new LinearLayout(context);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER);
        String[] dirNames = {"向上", "向下", "向左", "向右"};
        for (int i = 0; i < 4; i++) {
            LinearLayout group = new LinearLayout(context);
            group.setOrientation(LinearLayout.HORIZONTAL);
            group.setGravity(Gravity.CENTER_VERTICAL);
            TextView name = text(dirNames[i], 14, SUB, false);
            LinearLayout.LayoutParams nlp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            nlp.rightMargin = dp(12);
            nlp.leftMargin = dp(18);
            group.addView(name, nlp);

            TextView kv = text(KeyMapCatalog.labelFor(wheelEditCodes[i]), 16, TEXT, true);
            kv.setGravity(Gravity.CENTER);
            kv.setBackground(round(0xFF3D3D46, dp(8)));
            LinearLayout.LayoutParams klp = new LinearLayout.LayoutParams(dp(78), dp(50));
            group.addView(kv, klp);

            final int dir = i;
            group.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    openPickKey(wheelEditCodes[dir], new KeyTap() {
                        @Override
                        public void onKey(String label, int code) {
                            wheelEditCodes[dir] = code;
                        }
                    });
                }
            });
            row.addView(group);
        }
        FrameLayout.LayoutParams clp = new FrameLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        clp.gravity = Gravity.CENTER;
        clp.topMargin = dp(46);
        root.addView(row, clp);
    }

    // ------------------------------------------------------------------------------------
    // Pick single key page
    // ------------------------------------------------------------------------------------

    private void openPickKey(int currentCode, KeyTap cb) {
        pickCallback = cb;
        pickCurrentCode = currentCode;
        history.add(new Runnable() {
            @Override
            public void run() {
                renderPickKeyPage();
            }
        });
        renderPickKeyPage();
    }

    private void renderPickKeyPage() {
        root.removeAllViews();
        root.addView(buildHeader("选择按键", null), headerLp());
        final int keyH = estimateKeyHeight(6);
        View kb = buildMainKeyboardView(new KeyTap() {
            @Override
            public void onKey(String label, int code) {
                if (pickCallback != null) {
                    pickCallback.onKey(label, code);
                }
                goBack();
            }
        }, keyH);
        root.addView(kb, contentLp());
    }

    // ------------------------------------------------------------------------------------
    // Function clip: select existing buttons
    // ------------------------------------------------------------------------------------

    private void renderFuncSelectPage() {
        root.removeAllViews();
        TextView next = blueButton("下一步", 13, new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (picked.size() < 2 || picked.size() > 9) {
                    toast("请选择 2~9 个按钮");
                    return;
                }
                editSlots = new ArrayList<>();
                for (KeyMapProfile.Entry e : picked) {
                    KeyMapProfile.Slot s = new KeyMapProfile.Slot();
                    s.label = e.label;
                    s.codes = e.codes == null ? new int[0] : e.codes.clone();
                    editSlots.add(s);
                }
                navigate(funcEditPage);
            }
        });
        next.setAlpha(picked.size() >= 2 && picked.size() <= 9 ? 1f : 0.35f);
        root.addView(buildHeader(span("选中按钮以添加到" + (KeyMapProfile.FUNC_WHEEL_MENU.equals(funcKind) ? "操作轮盘" : "收纳盒") + "（", "至少添加2个，最多9个", "）"), next), headerLp());

        ScrollView scroll = new ScrollView(context);
        scroll.setBackgroundColor(BG);
        LinearLayout content = new LinearLayout(context);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setGravity(Gravity.CENTER_HORIZONTAL);
        content.setPadding(dp(12), dp(16), dp(12), dp(16));
        List<KeyMapProfile.Entry> entries = listener.entries();
        List<KeyMapProfile.Entry> candidates = new ArrayList<>();
        if (entries != null) {
            for (KeyMapProfile.Entry e : entries) {
                if (KeyMapProfile.TYPE_KEY.equals(e.type)) {
                    candidates.add(e);
                }
            }
        }
        int cols = 4;
        int circleSize = dp(62);
        for (int r = 0; r < (candidates.size() + cols - 1) / cols; r++) {
            LinearLayout row = new LinearLayout(context);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER);
            for (int c = 0; c < cols; c++) {
                int idx = r * cols + c;
                if (idx >= candidates.size()) {
                    row.addView(spacer(circleSize, circleSize), new LinearLayout.LayoutParams(circleSize, circleSize));
                    continue;
                }
                final KeyMapProfile.Entry e = candidates.get(idx);
                PickCircleView circle = new PickCircleView(context, e.label, picked.contains(e));
                circle.setOnClickListener(new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        if (picked.contains(e)) {
                            picked.remove(e);
                        } else {
                            if (picked.size() >= 9) {
                                toast("最多选择 9 个按钮");
                                return;
                            }
                            picked.add(e);
                        }
                        show(funcSelectPage);
                    }
                });
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(circleSize, circleSize);
                lp.setMargins(dp(6), dp(6), dp(6), dp(6));
                row.addView(circle, lp);
            }
            content.addView(row, new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        }
        scroll.addView(content, new ScrollView.LayoutParams(
                ScrollView.LayoutParams.MATCH_PARENT, ScrollView.LayoutParams.WRAP_CONTENT));
        root.addView(scroll, contentLp());
    }

    // ------------------------------------------------------------------------------------
    // Function clip editor page
    // ------------------------------------------------------------------------------------

    private void renderFuncEditPage() {
        root.removeAllViews();
        final boolean isWheel = KeyMapProfile.FUNC_WHEEL_MENU.equals(funcKind);

        LinearLayout actions = new LinearLayout(context);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        actions.setGravity(Gravity.CENTER_VERTICAL);

        TextView addBtn = blueButton("＋ 添加栏位", 12, new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (editSlots.size() >= 9) {
                    toast("最多 9 个栏位");
                    return;
                }
                editSlots.add(new KeyMapProfile.Slot("", new int[0]));
                show(funcEditPage);
            }
        });
        addBtn.setBackground(round(0xFF3A3A44, dp(6)));
        addBtn.setTextColor(0xFFC8C8D2);
        LinearLayout.LayoutParams alp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        alp.rightMargin = dp(8);
        actions.addView(addBtn, alp);

        TextView subBtn = blueButton("－ 减少栏位", 12, new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (editSlots.size() <= 2) {
                    toast("至少 2 个栏位");
                    return;
                }
                editSlots.remove(editSlots.size() - 1);
                show(funcEditPage);
            }
        });
        subBtn.setBackground(round(0xFF3A3A44, dp(6)));
        subBtn.setTextColor(0xFFC8C8D2);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        slp.rightMargin = dp(8);
        actions.addView(subBtn, slp);

        TextView saveBtn = blueButton("保存", 12, new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                saveFuncMenu(isWheel);
            }
        });
        actions.addView(saveBtn);

        root.addView(buildHeader(isWheel ? "编辑操作轮盘" : "编辑收纳盒", actions), headerLp());

        FrameLayout content = new FrameLayout(context);
        int size = dp(300);
        if (!isWheel) {
            size = dp(250);
        }
        ClipWheelPreview preview = new ClipWheelPreview(context, editSlots, isWheel);
        preview.setOnSlotTap(new IntTap() {
            @Override
            public void onTap(final int index) {
                if (index < 0 || index >= editSlots.size()) {
                    return;
                }
                openPickKey(editSlots.get(index).codes.length > 0 ? editSlots.get(index).codes[0] : -1,
                        new KeyTap() {
                            @Override
                            public void onKey(String label, int code) {
                                KeyMapProfile.Slot s = editSlots.get(index);
                                s.label = label;
                                s.codes = new int[]{code};
                            }
                        });
            }
        });
        FrameLayout.LayoutParams plp = new FrameLayout.LayoutParams(size, size);
        plp.gravity = Gravity.CENTER;
        content.addView(preview, plp);
        root.addView(content, contentLp());
    }

    private void saveFuncMenu(boolean isWheel) {
        if (editSlots == null || editSlots.size() < 2) {
            toast("至少需要 2 个栏位");
            return;
        }
        for (KeyMapProfile.Slot s : editSlots) {
            if (s.codes == null || s.codes.length == 0) {
                toast("请点击栏位为它设置按键");
                return;
            }
        }
        if (editingMenu != null) {
            editingMenu.slots.clear();
            for (KeyMapProfile.Slot s : editSlots) {
                editingMenu.slots.add(s.copy());
            }
            listener.onEntryUpdated(editingMenu);
        } else {
            // 操作轮盘：被选中的单独按键移入轮盘后，不再保留在主屏方案中
            if (isWheel && !picked.isEmpty()) {
                listener.onRemoveEntries(new ArrayList<>(picked));
            }
            List<KeyMapProfile.Entry> list = listener.entries();
            int n = list == null ? 0 : list.size();
            String label = isWheel ? "操作轮盘" : "收纳盒";
            KeyMapProfile.Entry e = KeyMapProfile.Entry.func(
                    isWheel ? KeyMapProfile.FUNC_WHEEL_MENU : KeyMapProfile.FUNC_LIST_MENU,
                    label, 0.55f + (n % 3) * 0.05f, 0.50f, isWheel ? 56f : 64f, 0.72f);
            for (KeyMapProfile.Slot s : editSlots) {
                e.slots.add(s.copy());
            }
            listener.onAddEntry(e);
            toast("已添加：" + label);
        }
        close();
    }

    // ------------------------------------------------------------------------------------
    // Combo page
    // ------------------------------------------------------------------------------------

    private void renderComboPage() {
        root.removeAllViews();
        TextView ok = blueButton("确定", 13, new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (comboPick.isEmpty()) {
                    toast("至少选择一个按键");
                    return;
                }
                int[] codes = new int[comboPick.size()];
                StringBuilder sb = new StringBuilder();
                int i = 0;
                for (Map.Entry<Integer, String> en : comboPick.entrySet()) {
                    codes[i++] = en.getKey();
                    if (sb.length() > 0) {
                        sb.append('+');
                    }
                    sb.append(en.getValue());
                }
                List<KeyMapProfile.Entry> list = listener.entries();
                int n = list == null ? 0 : list.size();
                KeyMapProfile.Entry e = new KeyMapProfile.Entry(sb.toString(), codes,
                        0.36f + (n % 5) * 0.05f, 0.46f + (n % 4) * 0.08f,
                        Math.max(56f, 44f + 8f * codes.length), 0.72f);
                listener.onAddEntry(e);
                toast("已添加：" + e.label);
                close();
            }
        });
        root.addView(buildHeader(span("点击按键选择组合键（最多 4 个）  ", "已选 " + comboPick.size() + "/4", ""), ok), headerLp());
        final int keyH = estimateKeyHeight(6);
        View kb = buildMainKeyboardView(new KeyTap() {
            @Override
            public void onKey(String label, int code) {
                if (comboPick.containsKey(code)) {
                    comboPick.remove(code);
                } else {
                    if (comboPick.size() >= 4) {
                        toast("组合键最多 4 个按键");
                        return;
                    }
                    comboPick.put(code, label);
                }
                show(comboPage);
            }
        }, keyH);
        root.addView(kb, contentLp());
    }

    // ------------------------------------------------------------------------------------
    // Macro page
    // ------------------------------------------------------------------------------------

    private void renderMacroPage() {
        root.removeAllViews();
        TextView save = blueButton("保存", 13, new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (macroSteps.isEmpty()) {
                    toast("请至少添加一个按键步骤");
                    return;
                }
                if (macroTarget != null) {
                    macroTarget.slots.clear();
                    for (KeyMapProfile.Slot s : macroSteps) {
                        macroTarget.slots.add(s.copy());
                    }
                    listener.onEntryUpdated(macroTarget);
                } else {
                    List<KeyMapProfile.Entry> list = listener.entries();
                    int n = list == null ? 0 : list.size();
                    KeyMapProfile.Entry e = KeyMapProfile.Entry.func(KeyMapProfile.FUNC_MACRO, "宏",
                            0.50f + (n % 4) * 0.05f, 0.36f + (n % 3) * 0.06f, 52f, 0.72f);
                    for (KeyMapProfile.Slot s : macroSteps) {
                        e.slots.add(s.copy());
                    }
                    listener.onAddEntry(e);
                    toast("已添加：宏按键");
                }
                close();
            }
        });
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < macroSteps.size(); i++) {
            if (i > 0) {
                sb.append(" → ");
            }
            sb.append(macroSteps.get(i).label);
        }
        String trail = macroSteps.isEmpty() ? "" : "  已录 " + macroSteps.size() + " 步：" + sb;
        String safe = trail.length() > 28 ? trail.substring(0, 27) + "…" : trail;
        root.addView(buildHeader(span("点击按键按顺序添加宏步骤", safe, ""), save), headerLp());
        final int keyH = estimateKeyHeight(6);
        View kb = buildMainKeyboardView(new KeyTap() {
            @Override
            public void onKey(String label, int code) {
                macroSteps.add(new KeyMapProfile.Slot(label, new int[]{code}));
                show(macroPage);
            }
        }, keyH);
        root.addView(kb, contentLp());
    }

    private static int clampInt(int v, int min, int max) {
        return Math.max(min, Math.min(max, v));
    }

    // ====================================================================================
    // Small custom-drawn views
    // ====================================================================================

    /** Preview circle used by the mouse/wheel tab cards. */
    private class WheelPreviewView extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final String[] labels;

        WheelPreviewView(Context c, String[] labels) {
            super(c);
            this.labels = labels;
        }

        @Override
        protected void onDraw(Canvas canvas) {
            float w = getWidth(), h = getHeight();
            if (w <= 0 || h <= 0) {
                return;
            }
            float cx = w / 2f, cy = h / 2f;
            float r = Math.min(w, h) / 2f - 2 * d;
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(0xFF1D2330);
            canvas.drawCircle(cx, cy, r, paint);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(2f * d);
            paint.setColor(BLUE);
            canvas.drawCircle(cx, cy, r, paint);

            float lr = r * 0.62f;
            float[] px = {cx, cx - lr, cx, cx + lr};
            float[] py = {cy - lr, cy, cy + lr, cy};
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(0xFFEAF1FF);
            paint.setTextAlign(Paint.Align.CENTER);
            paint.setTextSize(r * 0.26f);
            for (int i = 0; i < 4; i++) {
                Paint.FontMetrics fm = paint.getFontMetrics();
                canvas.drawText(labels[i], px[i], py[i] - (fm.ascent + fm.descent) / 2f, paint);
            }
            float kr = r * 0.32f;
            paint.setColor(0xFF2C3648);
            canvas.drawCircle(cx, cy, kr, paint);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(1.5f * d);
            paint.setColor(0xFF8FA9E0);
            canvas.drawCircle(cx, cy, kr, paint);
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(0xFF5C6E92);
            canvas.drawCircle(cx, cy, kr * 0.45f, paint);
        }
    }

    /** Mouse glyph with highlighted part for the mouse cards. */
    private class MouseGlyphView extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final String kind;

        MouseGlyphView(Context c, String kind) {
            super(c);
            this.kind = kind;
        }

        @Override
        protected void onDraw(Canvas canvas) {
            float w = getWidth(), h = getHeight();
            if (w <= 0 || h <= 0) {
                return;
            }
            float mw = Math.min(w * 0.62f, h * 0.56f);
            float mh = mw * 1.5f;
            if (mh > h * 0.82f) {
                mh = h * 0.82f;
                mw = mh / 1.5f;
            }
            float left = (w - mw) / 2f, top = (h - mh) / 2f;
            RectF body = new RectF(left, top, left + mw, top + mh);
            float cr = mw * 0.46f;

            paint.setStyle(Paint.Style.FILL);
            paint.setColor(0xFFD5D5DD);
            canvas.drawRoundRect(body, cr, cr, paint);

            // highlight areas
            if (kind.equals("left")) {
                canvas.save();
                canvas.clipRect(left, top, left + mw / 2f, top + mh * 0.46f);
                canvas.drawRoundRect(body, cr, cr, bluePaint());
                canvas.restore();
            } else if (kind.equals("right")) {
                canvas.save();
                canvas.clipRect(left + mw / 2f, top, left + mw, top + mh * 0.46f);
                canvas.drawRoundRect(body, cr, cr, bluePaint());
                canvas.restore();
            }

            // seams
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(1.2f * d);
            paint.setColor(0xFF7C7C88);
            canvas.drawLine(left + mw / 2f, top, left + mw / 2f, top + mh * 0.46f, paint);
            canvas.drawLine(left, top + mh * 0.46f, left + mw, top + mh * 0.46f, paint);

            // wheel slot
            RectF wheel = new RectF(left + mw / 2f - mw * 0.12f, top + mh * 0.12f,
                    left + mw / 2f + mw * 0.12f, top + mh * 0.38f);
            boolean wheelHot = kind.equals("middle") || kind.equals("wheelup")
                    || kind.equals("wheeldown") || kind.equals("wheelboth");
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(wheelHot ? BLUE : 0xFF8A8A95);
            canvas.drawRoundRect(wheel, wheel.width() / 2f, wheel.width() / 2f, paint);

            // arrows in the wheel for scroll kinds
            if (kind.equals("wheelup") || kind.equals("wheeldown") || kind.equals("wheelboth")) {
                paint.setColor(0xFFFFFFFF);
                paint.setStrokeWidth(1.3f * d);
                paint.setStyle(Paint.Style.STROKE);
                float wx = wheel.centerX();
                if (kind.equals("wheelup") || kind.equals("wheelboth")) {
                    float ay = wheel.top + wheel.height() * 0.35f;
                    canvas.drawLine(wx - mw * 0.06f, ay + mw * 0.05f, wx, ay, paint);
                    canvas.drawLine(wx + mw * 0.06f, ay + mw * 0.05f, wx, ay, paint);
                }
                if (kind.equals("wheeldown") || kind.equals("wheelboth")) {
                    float ay = wheel.bottom - wheel.height() * 0.35f;
                    canvas.drawLine(wx - mw * 0.06f, ay - mw * 0.05f, wx, ay, paint);
                    canvas.drawLine(wx + mw * 0.06f, ay - mw * 0.05f, wx, ay, paint);
                }
            } else if (kind.equals("middle")) {
                paint.setColor(0xFFFFFFFF);
                paint.setStyle(Paint.Style.FILL);
                canvas.drawCircle(wheel.centerX(), wheel.centerY(), wheel.width() * 0.2f, paint);
            }

            // side buttons
            if (kind.equals("x1") || kind.equals("x2")) {
                paint.setStyle(Paint.Style.FILL);
                paint.setColor(BLUE);
                float sw = mw * 0.22f, sh = mh * 0.13f;
                float sy = kind.equals("x1") ? top + mh * 0.50f : top + mh * 0.68f;
                canvas.drawRoundRect(new RectF(left - sw * 0.7f, sy, left + sw * 0.3f, sy + sh), sw * 0.3f, sw * 0.3f, paint);
            }
        }

        private Paint bluePaint() {
            Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
            p.setStyle(Paint.Style.FILL);
            p.setColor(BLUE);
            return p;
        }
    }

    /** Simple vector-ish glyph on a circular badge for the function cards. */
    private class GlyphView extends View {
        static final int G_HIDE = 0;
        static final int G_ZOOM = 1;
        static final int G_MOUSE = 2;
        static final int G_WHEEL = 3;
        static final int G_LIST = 4;
        static final int G_MACRO = 5;
        static final int G_KEYBOARD = 6;

        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final int glyph;

        GlyphView(Context c, int glyph, int sizePx) {
            super(c);
            this.glyph = glyph;
        }

        @Override
        protected void onDraw(Canvas canvas) {
            float w = getWidth(), h = getHeight();
            if (w <= 0 || h <= 0) {
                return;
            }
            float cx = w / 2f, cy = h / 2f, r = Math.min(w, h) / 2f;
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(0xFF3C3C46);
            canvas.drawCircle(cx, cy, r, paint);

            paint.setColor(0xFFFFFFFF);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(Math.max(1.4f * d, r * 0.09f));
            paint.setStrokeCap(Paint.Cap.ROUND);
            switch (glyph) {
                case G_HIDE: {
                    RectF eye = new RectF(cx - r * 0.55f, cy - r * 0.30f, cx + r * 0.55f, cy + r * 0.30f);
                    canvas.drawOval(eye, paint);
                    paint.setStyle(Paint.Style.FILL);
                    canvas.drawCircle(cx, cy, r * 0.13f, paint);
                    break;
                }
                case G_ZOOM: {
                    canvas.drawCircle(cx - r * 0.08f, cy - r * 0.08f, r * 0.32f, paint);
                    canvas.drawLine(cx + r * 0.16f, cy + r * 0.16f, cx + r * 0.48f, cy + r * 0.48f, paint);
                    canvas.drawLine(cx - r * 0.22f, cy - r * 0.08f, cx + r * 0.06f, cy - r * 0.08f, paint);
                    canvas.drawLine(cx - r * 0.08f, cy - r * 0.22f, cx - r * 0.08f, cy + r * 0.06f, paint);
                    break;
                }
                case G_MOUSE: {
                    RectF body = new RectF(cx - r * 0.26f, cy - r * 0.46f, cx + r * 0.26f, cy + r * 0.46f);
                    canvas.drawRoundRect(body, r * 0.26f, r * 0.26f, paint);
                    canvas.drawLine(cx, cy - r * 0.46f, cx, cy - r * 0.05f, paint);
                    canvas.drawLine(cx - r * 0.26f, cy - r * 0.05f, cx + r * 0.26f, cy - r * 0.05f, paint);
                    break;
                }
                case G_WHEEL: {
                    canvas.drawCircle(cx, cy, r * 0.46f, paint);
                    for (int i = 0; i < 4; i++) {
                        double a = Math.toRadians(45 + i * 90);
                        canvas.drawLine(cx + (float) Math.cos(a) * r * 0.18f, cy + (float) Math.sin(a) * r * 0.18f,
                                cx + (float) Math.cos(a) * r * 0.46f, cy + (float) Math.sin(a) * r * 0.46f, paint);
                    }
                    paint.setStyle(Paint.Style.FILL);
                    canvas.drawCircle(cx, cy, r * 0.12f, paint);
                    break;
                }
                case G_LIST: {
                    RectF body = new RectF(cx - r * 0.34f, cy - r * 0.42f, cx + r * 0.34f, cy + r * 0.42f);
                    canvas.drawRoundRect(body, r * 0.12f, r * 0.12f, paint);
                    paint.setStyle(Paint.Style.FILL);
                    for (int row = 0; row < 3; row++) {
                        for (int col = 0; col < 2; col++) {
                            canvas.drawCircle(cx - r * 0.14f + col * r * 0.28f, cy - r * 0.22f + row * r * 0.22f, r * 0.06f, paint);
                        }
                    }
                    break;
                }
                case G_MACRO: {
                    canvas.drawCircle(cx - r * 0.30f, cy, r * 0.16f, paint);
                    canvas.drawCircle(cx + r * 0.30f, cy, r * 0.16f, paint);
                    paint.setStyle(Paint.Style.FILL);
                    canvas.drawCircle(cx - r * 0.30f, cy, r * 0.05f, paint);
                    canvas.drawCircle(cx + r * 0.30f, cy, r * 0.05f, paint);
                    canvas.drawLine(cx - r * 0.12f, cy, cx + r * 0.10f, cy, paint);
                    canvas.drawLine(cx + r * 0.04f, cy - r * 0.10f, cx + r * 0.14f, cy, paint);
                    canvas.drawLine(cx + r * 0.04f, cy + r * 0.10f, cx + r * 0.14f, cy, paint);
                    break;
                }
                case G_KEYBOARD: {
                    RectF body = new RectF(cx - r * 0.46f, cy - r * 0.28f, cx + r * 0.46f, cy + r * 0.28f);
                    canvas.drawRoundRect(body, r * 0.10f, r * 0.10f, paint);
                    paint.setStyle(Paint.Style.FILL);
                    for (int row = 0; row < 2; row++) {
                        for (int col = 0; col < 4; col++) {
                            canvas.drawCircle(cx - r * 0.27f + col * r * 0.18f, cy - r * 0.10f + row * r * 0.18f, r * 0.045f, paint);
                        }
                    }
                    break;
                }
                default:
                    break;
            }
        }
    }

    /** Circle used in the "select buttons" step. */
    private class PickCircleView extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final String label;
        private final boolean selected;

        PickCircleView(Context c, String label, boolean selected) {
            super(c);
            this.label = label == null ? "" : label;
            this.selected = selected;
            setClickable(true);
        }

        @Override
        protected void onDraw(Canvas canvas) {
            float w = getWidth(), h = getHeight();
            if (w <= 0 || h <= 0) {
                return;
            }
            float cx = w / 2f, cy = h / 2f;
            float r = Math.min(w, h) / 2f - 2f * d;
            if (selected) {
                paint.setStyle(Paint.Style.FILL);
                paint.setColor(0x333D7BFF);
                canvas.drawCircle(cx, cy, r + 3f * d, paint);
            }
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(0xFF232329);
            canvas.drawCircle(cx, cy, r, paint);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth((selected ? 2.2f : 1.2f) * d);
            paint.setColor(selected ? BLUE : 0xFF8A8A95);
            canvas.drawCircle(cx, cy, r, paint);

            paint.setStyle(Paint.Style.FILL);
            paint.setColor(selected ? 0xFF9CC2FF : 0xFFE3E3EA);
            paint.setTextAlign(Paint.Align.CENTER);
            paint.setTextSize(r * 0.62f);
            float m = paint.measureText(label);
            if (m > r * 1.5f && m > 0) {
                paint.setTextSize(paint.getTextSize() * r * 1.5f / m);
            }
            Paint.FontMetrics fm = paint.getFontMetrics();
            canvas.drawText(label, cx, cy - (fm.ascent + fm.descent) / 2f, paint);
        }
    }

    /** Radial wheel preview in the clip editor (slots can be tapped to remap). */
    private class ClipWheelPreview extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final List<KeyMapProfile.Slot> slots;
        private final boolean wheel;
        private IntTap tap;

        ClipWheelPreview(Context c, List<KeyMapProfile.Slot> slots, boolean wheel) {
            super(c);
            this.slots = slots;
            this.wheel = wheel;
            setClickable(true);
        }

        void setOnSlotTap(IntTap t) {
            this.tap = t;
        }

        @Override
        protected void onDraw(Canvas canvas) {
            float w = getWidth(), h = getHeight();
            if (w <= 0 || h <= 0) {
                return;
            }
            float cx = w / 2f, cy = h / 2f;
            float r = Math.min(w, h) / 2f - 2f * d;
            if (!wheel) {
                drawBoxPreview(canvas, w, h);
                return;
            }
            int n = Math.max(1, slots.size());

            paint.setStyle(Paint.Style.FILL);
            paint.setColor(0xFF232329);
            canvas.drawCircle(cx, cy, r, paint);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(1.5f * d);
            paint.setColor(0xFF44444E);
            canvas.drawCircle(cx, cy, r, paint);

            if (n == 1) {
                drawSlotText(canvas, slots.get(0), cx, cy - r * 0.55f, r * 0.2f);
                paint.setStyle(Paint.Style.STROKE);
                paint.setColor(0xFF44444E);
                canvas.drawLine(cx, cy, cx, cy - r, paint);
            } else {
                for (int i = 0; i < n; i++) {
                    double a = Math.toRadians(-90 + i * 360.0 / n);
                    paint.setStyle(Paint.Style.STROKE);
                    paint.setStrokeWidth(1.2f * d);
                    paint.setColor(0xFF55555F);
                    canvas.drawLine(cx, cy, cx + r * (float) Math.cos(a), cy + r * (float) Math.sin(a), paint);

                    double mid = Math.toRadians(-90 + (i + 0.5) * 360.0 / n);
                    float tx = cx + r * 0.66f * (float) Math.cos(mid);
                    float ty = cy + r * 0.66f * (float) Math.sin(mid);
                    drawSlotText(canvas, slots.get(i), tx, ty, r * 0.27f);
                }
            }
            float kr = r * 0.14f;
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(0xFF2D2D35);
            canvas.drawCircle(cx, cy, kr, paint);
            paint.setColor(0xFFDADAE2);
            paint.setTextAlign(Paint.Align.CENTER);
            paint.setTextSize(kr * 1.1f);
            Paint.FontMetrics fm = paint.getFontMetrics();
            canvas.drawText("×", cx, cy - (fm.ascent + fm.descent) / 2f, paint);
        }

        private float boxPad() {
            return dp(58);
        }

        private RectF boxCellRect(int index, float w, float h) {
            int n = Math.max(1, slots.size());
            int cols = 2;
            int rows = (n + cols - 1) / cols;
            float gap = dp(4);
            float left = boxPad() + gap;
            float top = gap;
            float areaW = w - boxPad() - gap;
            float areaH = h - gap;
            float cellW = (areaW - gap * (cols + 1)) / cols;
            float cellH = (areaH - gap * (rows + 1)) / rows;
            int c = index % cols;
            int r = index / cols;
            float x = left + c * (cellW + gap);
            float y = top + gap + r * (cellH + gap);
            return new RectF(x, y, x + cellW, y + cellH);
        }

        private void drawBoxPreview(Canvas canvas, float w, float h) {
            int n = Math.max(1, slots.size());
            float gap = dp(4);
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(0xCC5A5A5A);
            canvas.drawRoundRect(new RectF(boxPad(), gap, w - gap, h - gap), dp(10), dp(10), paint);

            // Blue close button on the left, matching the reference storage box
            float cx = boxPad() / 2f, cy = h / 2f, cr = dp(22);
            paint.setColor(BLUE);
            canvas.drawCircle(cx, cy, cr, paint);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(2f * d);
            paint.setColor(0xFFFFFFFF);
            paint.setStrokeCap(Paint.Cap.ROUND);
            float k = cr * 0.36f;
            canvas.drawLine(cx - k, cy - k, cx + k, cy + k, paint);
            canvas.drawLine(cx + k, cy - k, cx - k, cy + k, paint);

            paint.setStyle(Paint.Style.FILL);
            for (int i = 0; i < n; i++) {
                RectF cell = boxCellRect(i, w, h);
                paint.setColor(0xDD7A7A7A);
                canvas.drawRoundRect(cell, dp(8), dp(8), paint);
                KeyMapProfile.Slot s = slots.get(i);
                String label = s.label == null || s.label.isEmpty() ? String.valueOf(i + 1) : s.label;
                paint.setColor(s.codes == null || s.codes.length == 0 ? 0xFFCCCCCC : 0xFFFFFFFF);
                paint.setTextAlign(Paint.Align.CENTER);
                float size = Math.min(cell.height() * 0.42f, dp(14));
                paint.setTextSize(size);
                float m = paint.measureText(label);
                if (m > cell.width() * 0.82f && m > 0) {
                    paint.setTextSize(size * (cell.width() * 0.82f) / m);
                }
                Paint.FontMetrics fm = paint.getFontMetrics();
                canvas.drawText(label, cell.centerX(), cell.centerY() - (fm.ascent + fm.descent) / 2f, paint);
            }
        }

        private void drawSlotText(Canvas canvas, KeyMapProfile.Slot s, float x, float y, float textSize) {
            String label = s.label;
            if (label == null || label.isEmpty()) {
                label = "?";
            }
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(s.codes == null || s.codes.length == 0 ? 0xFF7C7C88 : 0xFFFFFFFF);
            paint.setTextAlign(Paint.Align.CENTER);
            paint.setTextSize(textSize);
            float m = paint.measureText(label);
            if (m > textSize * 2.2f && m > 0) {
                paint.setTextSize(textSize * (textSize * 2.2f) / m);
            }
            Paint.FontMetrics fm = paint.getFontMetrics();
            canvas.drawText(label, x, y - (fm.ascent + fm.descent) / 2f, paint);
        }

        @Override
        public boolean onTouchEvent(android.view.MotionEvent event) {
            if (event.getActionMasked() == android.view.MotionEvent.ACTION_UP) {
                float cx = getWidth() / 2f, cy = getHeight() / 2f;
                float r = Math.min(getWidth(), getHeight()) / 2f;
                int n = Math.max(1, slots.size());
                if (!wheel) {
                    if (event.getX() < boxPad() || tap == null) {
                        return true;
                    }
                    for (int i = 0; i < n; i++) {
                        if (boxCellRect(i, getWidth(), getHeight()).contains(event.getX(), event.getY())) {
                            tap.onTap(i);
                            break;
                        }
                    }
                    return true;
                }
                float dx = event.getX() - cx, dy = event.getY() - cy;
                if ((float) Math.hypot(dx, dy) < r * 0.88f) {
                    int idx = 0;
                    if (n > 1) {
                        double deg = Math.toDegrees(Math.atan2(dy, dx)) + 90.0;
                        while (deg < 0) {
                            deg += 360.0;
                        }
                        idx = Math.min(n - 1, (int) (((deg % 360.0) / 360.0) * n));
                    }
                    if (tap != null) {
                        tap.onTap(idx);
                    }
                }
                return true;
            }
            return true;
        }
    }
}
