package com.limelight.binding.input.keymapper;

import android.app.AlertDialog;
import android.content.Context;
import android.content.DialogInterface;
import android.graphics.Color;
import android.text.InputType;
import android.util.DisplayMetrics;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

import com.limelight.R;
import com.limelight.nvstream.NvConnection;
import com.limelight.nvstream.input.KeyboardPacket;
import com.limelight.nvstream.input.MouseButtonPacket;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * On-screen key mapping overlay: renders mapping buttons on top of the stream,
 * sends keyboard / mouse / wheel / combo input to the host, and provides an
 * in-stream edit mode (drag to move, resize handle, tap to edit, add, plans).
 */
public class KeyMapOverlay {
    private static final short WHEEL_STEP = 120;
    private static final int MAX_COMBO = 4;
    private static final int MIN_SIZE_DP = 26;
    private static final int MAX_SIZE_DP = 120;
    private static final int MIN_ALPHA_PCT = 15;

    private final Context context;
    private final NvConnection conn;
    private final FrameLayout parent;
    private final KeyMapStore store;
    private final float density;
    private int screenW, screenH;
    private FrameLayout.LayoutParams toggleParams;
    private final View.OnLayoutChangeListener layoutListener;

    private final FrameLayout root;
    private final Button editToggle;
    private final LinearLayout editBar;
    private final List<KeyMapButtonView> buttonViews = new ArrayList<>();
    private final Set<KeyMapButtonView> heldViews = new LinkedHashSet<>();

    private boolean editMode = false;

    private final KeyMapButtonView.Listener buttonListener = new KeyMapButtonView.Listener() {
        @Override
        public void onButtonPressed(KeyMapButtonView v) {
            heldViews.add(v);
            pressEntry(v.getEntry());
        }

        @Override
        public void onButtonReleased(KeyMapButtonView v) {
            heldViews.remove(v);
            releaseEntry(v.getEntry());
        }

        @Override
        public void onEditTap(KeyMapButtonView v) {
            showEditDialog(v);
        }

        @Override
        public void onMoveStep(KeyMapButtonView v, float dx, float dy) {
            KeyMapProfile.Entry e = v.getEntry();
            e.x = clamp(e.x + dx / screenW, 0.02f, 0.98f);
            e.y = clamp(e.y + dy / screenH, 0.02f, 0.98f);
            applyLayout(v);
        }

        @Override
        public void onResizeTo(KeyMapButtonView v, float sizePx) {
            KeyMapProfile.Entry e = v.getEntry();
            e.sizeDp = clamp(sizePx / density, MIN_SIZE_DP, MAX_SIZE_DP);
            applyLayout(v);
        }
    };

    public KeyMapOverlay(Context context, NvConnection conn, FrameLayout parent) {
        this.context = context;
        this.conn = conn;
        this.parent = parent;
        this.store = new KeyMapStore(context);
        this.density = context.getResources().getDisplayMetrics().density;
        this.screenW = context.getResources().getDisplayMetrics().widthPixels;
        this.screenH = context.getResources().getDisplayMetrics().heightPixels;

        root = new FrameLayout(context);
        parent.addView(root, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));

        // Floating toggle button (small gear, like the virtual controller's configure button)
        editToggle = new Button(context);
        editToggle.setBackgroundResource(R.drawable.ic_settings);
        editToggle.setAlpha(0.25f);
        editToggle.setFocusable(false);
        int toggleSize = (int) (screenH * 0.06f);
        toggleParams = new FrameLayout.LayoutParams(toggleSize, toggleSize);
        toggleParams.leftMargin = Math.round(15 * density);
        toggleParams.topMargin = Math.round(15 * density) + toggleSize + Math.round(8 * density);
        editToggle.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                enterEditMode();
            }
        });
        root.addView(editToggle, toggleParams);

        // Edit toolbar
        editBar = new LinearLayout(context);
        editBar.setOrientation(LinearLayout.HORIZONTAL);
        editBar.setGravity(Gravity.CENTER_VERTICAL);
        editBar.setBackgroundColor(0xAA000000);
        int pad = Math.round(6 * density);
        editBar.setPadding(pad, pad, pad, pad);
        editBar.setVisibility(View.GONE);

        Button addBtn = makeBarButton("＋ 添加按键");
        addBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                addEntry();
            }
        });
        Button planBtn = makeBarButton("方案");
        planBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                showPlanDialog();
            }
        });
        Button doneBtn = makeBarButton("完成");
        doneBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                exitEditMode();
            }
        });
        editBar.addView(addBtn);
        editBar.addView(planBtn);
        editBar.addView(doneBtn);

        FrameLayout.LayoutParams blp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT);
        blp.gravity = Gravity.TOP | Gravity.CENTER_HORIZONTAL;
        blp.topMargin = Math.round(10 * density);
        root.addView(editBar, blp);

        root.setClickable(false);
        reload();

        // onCreate() requests landscape but the rotation finishes asynchronously,
        // so DisplayMetrics above may still describe the old orientation. Track the
        // real container size and re-fit the buttons whenever it changes.
        layoutListener = new View.OnLayoutChangeListener() {
            @Override
            public void onLayoutChange(View v, int left, int top, int right, int bottom,
                                       int oldLeft, int oldTop, int oldRight, int oldBottom) {
                applySize(right - left, bottom - top);
            }
        };
        parent.addOnLayoutChangeListener(layoutListener);
        parent.post(new Runnable() {
            @Override
            public void run() {
                refreshLayout();
            }
        });
    }

    /** Re-fit buttons after the container size changed (e.g. rotation or PiP). */
    public void refreshLayout() {
        int w = parent.getWidth();
        int h = parent.getHeight();
        if (w <= 0 || h <= 0) {
            DisplayMetrics dm = context.getResources().getDisplayMetrics();
            w = dm.widthPixels;
            h = dm.heightPixels;
        }
        applySize(w, h);
    }

    private void applySize(int w, int h) {
        if (w <= 0 || h <= 0 || (w == screenW && h == screenH)) {
            return;
        }
        screenW = w;
        screenH = h;

        if (toggleParams != null) {
            int toggleSize = (int) (screenH * 0.06f);
            toggleParams.width = toggleSize;
            toggleParams.height = toggleSize;
            toggleParams.leftMargin = Math.round(15 * density);
            toggleParams.topMargin = Math.round(15 * density) + toggleSize + Math.round(8 * density);
            editToggle.setLayoutParams(toggleParams);
        }

        for (KeyMapButtonView bv : buttonViews) {
            applyLayout(bv);
        }
    }

    private Button makeBarButton(String text) {
        Button b = new Button(context);
        b.setText(text);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        b.setAllCaps(false);
        b.setPadding(Math.round(12 * density), 0, Math.round(12 * density), 0);
        b.setMinWidth(0);
        b.setMinimumWidth(0);
        b.setFocusable(false);
        return b;
    }

    public void hide() {
        releaseAllHeld();
        root.setVisibility(View.GONE);
    }

    public void show() {
        root.setVisibility(View.VISIBLE);
    }

    public void destroy() {
        releaseAllHeld();
        parent.removeOnLayoutChangeListener(layoutListener);
        parent.removeView(root);
    }

    public boolean isEditing() {
        return editMode;
    }

    private static float clamp(float v, float min, float max) {
        return Math.max(min, Math.min(max, v));
    }

    // ------------------------------------------------------------------------------------
    // Layout
    // ------------------------------------------------------------------------------------

    private void reload() {
        releaseAllHeld();
        for (KeyMapButtonView bv : buttonViews) {
            root.removeView(bv);
        }
        buttonViews.clear();

        KeyMapProfile p = store.getActiveProfile();
        if (p == null) {
            return;
        }
        for (KeyMapProfile.Entry e : p.entries) {
            KeyMapButtonView bv = new KeyMapButtonView(context, e);
            bv.setListener(buttonListener);
            bv.setEditMode(editMode);
            buttonViews.add(bv);
            root.addView(bv, new FrameLayout.LayoutParams(bv.sizePx(), bv.sizePx()));
            applyLayout(bv);
        }
    }

    private void applyLayout(KeyMapButtonView bv) {
        KeyMapProfile.Entry e = bv.getEntry();
        int size = bv.sizePx();
        FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) bv.getLayoutParams();
        lp.width = size;
        lp.height = size;
        lp.leftMargin = clampInt(Math.round(e.x * screenW - size / 2f), 0, Math.max(0, screenW - size));
        lp.topMargin = clampInt(Math.round(e.y * screenH - size / 2f), 0, Math.max(0, screenH - size));
        bv.setLayoutParams(lp);
        bv.invalidate();
    }

    private static int clampInt(int v, int min, int max) {
        return Math.max(min, Math.min(max, v));
    }

    // ------------------------------------------------------------------------------------
    // Edit mode
    // ------------------------------------------------------------------------------------

    private void enterEditMode() {
        editMode = true;
        root.setClickable(true);
        editToggle.setVisibility(View.GONE);
        editBar.setVisibility(View.VISIBLE);
        for (KeyMapButtonView bv : buttonViews) {
            bv.setEditMode(true);
        }
    }

    private void exitEditMode() {
        releaseAllHeld();
        editMode = false;
        root.setClickable(false);
        editToggle.setVisibility(View.VISIBLE);
        editBar.setVisibility(View.GONE);
        for (KeyMapButtonView bv : buttonViews) {
            bv.setEditMode(false);
        }
        store.save();
    }

    // ------------------------------------------------------------------------------------
    // Input sending
    // ------------------------------------------------------------------------------------

    private void sendKey(int code, boolean down) {
        if (KeyMapCatalog.isMouseAction(code)) {
            return;
        }
        short keyMap = (short) (0x8000 | (code & 0xFF));
        conn.sendKeyboardInput(keyMap,
                down ? KeyboardPacket.KEY_DOWN : KeyboardPacket.KEY_UP,
                (byte) 0, (byte) 0);
    }

    private void sendMouseMouseAction(int code, boolean pressed) {
        switch (code) {
            case KeyMapCatalog.MOUSE_LEFT:
                mouseButton(MouseButtonPacket.BUTTON_LEFT, pressed);
                break;
            case KeyMapCatalog.MOUSE_RIGHT:
                mouseButton(MouseButtonPacket.BUTTON_RIGHT, pressed);
                break;
            case KeyMapCatalog.MOUSE_MIDDLE:
                mouseButton(MouseButtonPacket.BUTTON_MIDDLE, pressed);
                break;
            case KeyMapCatalog.MOUSE_X1:
                mouseButton(MouseButtonPacket.BUTTON_X1, pressed);
                break;
            case KeyMapCatalog.MOUSE_X2:
                mouseButton(MouseButtonPacket.BUTTON_X2, pressed);
                break;
            case KeyMapCatalog.WHEEL_UP:
                if (pressed) {
                    conn.sendMouseHighResScroll(WHEEL_STEP);
                }
                break;
            case KeyMapCatalog.WHEEL_DOWN:
                if (pressed) {
                    conn.sendMouseHighResScroll((short) -WHEEL_STEP);
                }
                break;
            default:
                break;
        }
    }

    private void mouseButton(byte button, boolean down) {
        if (down) {
            conn.sendMouseButtonDown(button);
        } else {
            conn.sendMouseButtonUp(button);
        }
    }

    private void pressEntry(KeyMapProfile.Entry e) {
        if (e == null || e.codes == null) {
            return;
        }
        // Keyboard keys go down first, in order
        for (int c : e.codes) {
            if (!KeyMapCatalog.isMouseAction(c)) {
                sendKey(c, true);
            }
        }
        // Then mouse buttons / wheel
        for (int c : e.codes) {
            if (KeyMapCatalog.isMouseAction(c)) {
                sendMouseMouseAction(c, true);
            }
        }
    }

    private void releaseEntry(KeyMapProfile.Entry e) {
        if (e == null || e.codes == null) {
            return;
        }
        // Release mouse buttons first
        for (int i = e.codes.length - 1; i >= 0; i--) {
            int c = e.codes[i];
            if (KeyMapCatalog.isMouseAction(c)) {
                sendMouseMouseAction(c, false);
            }
        }
        // Then keyboard keys in reverse order
        for (int i = e.codes.length - 1; i >= 0; i--) {
            int c = e.codes[i];
            if (!KeyMapCatalog.isMouseAction(c)) {
                sendKey(c, false);
            }
        }
    }

    private void releaseAllHeld() {
        for (KeyMapButtonView bv : new ArrayList<>(heldViews)) {
            releaseEntry(bv.getEntry());
            bv.forceReleaseVisual();
        }
        heldViews.clear();
    }

    // ------------------------------------------------------------------------------------
    // Dialogs
    // ------------------------------------------------------------------------------------

    private interface PickerCallback {
        void onPicked(int[] codes);
    }

    private void showKeyPicker(int[] preselected, final PickerCallback callback) {
        final List<KeyMapCatalog.KeyDef> all = KeyMapCatalog.all();
        final String[] items = new String[all.size()];
        final boolean[] checked = new boolean[all.size()];
        for (int i = 0; i < all.size(); i++) {
            KeyMapCatalog.KeyDef d = all.get(i);
            items[i] = d.label;
            if (preselected != null) {
                for (int c : preselected) {
                    if (c == d.code) {
                        checked[i] = true;
                    }
                }
            }
        }
        AlertDialog.Builder b = new AlertDialog.Builder(context);
        b.setTitle("选择按键（可多选组成组合键，最多 4 个）");
        b.setMultiChoiceItems(items, checked, new DialogInterface.OnMultiChoiceClickListener() {
            @Override
            public void onClick(DialogInterface dialog, int which, boolean isChecked) {
                checked[which] = isChecked;
            }
        });
        b.setPositiveButton("确定", new DialogInterface.OnClickListener() {
            @Override
            public void onClick(DialogInterface dialog, int which) {
                List<Integer> codes = new ArrayList<>();
                for (int i = 0; i < all.size(); i++) {
                    if (checked[i]) {
                        codes.add(all.get(i).code);
                    }
                }
                if (codes.isEmpty()) {
                    Toast.makeText(context, "至少选择一个按键", Toast.LENGTH_SHORT).show();
                    return;
                }
                if (codes.size() > MAX_COMBO) {
                    Toast.makeText(context, "组合键最多 " + MAX_COMBO + " 个按键", Toast.LENGTH_SHORT).show();
                    return;
                }
                int[] result = new int[codes.size()];
                for (int i = 0; i < result.length; i++) {
                    result[i] = codes.get(i);
                }
                callback.onPicked(result);
            }
        });
        b.setNegativeButton("取消", null);
        b.show();
    }

    private void addEntry() {
        showKeyPicker(null, new PickerCallback() {
            @Override
            public void onPicked(int[] codes) {
                KeyMapProfile p = store.getActiveProfile();
                if (p == null) {
                    return;
                }
                KeyMapProfile.Entry e = new KeyMapProfile.Entry();
                e.codes = codes;
                e.label = KeyMapCatalog.defaultLabel(codes);
                e.x = 0.42f + (p.entries.size() % 5) * 0.04f;
                e.y = 0.42f + (p.entries.size() % 4) * 0.05f;
                e.sizeDp = codes.length > 1 ? 54f : 46f;
                e.alpha = 0.6f;
                p.entries.add(e);
                store.save();
                reload();
                Toast.makeText(context, "已添加：" + e.label, Toast.LENGTH_SHORT).show();
            }
        });
    }

    private void showEditDialog(final KeyMapButtonView bv) {
        final KeyMapProfile.Entry e = bv.getEntry();
        final KeyMapProfile p = store.getActiveProfile();

        LinearLayout ll = new LinearLayout(context);
        ll.setOrientation(LinearLayout.VERTICAL);
        int pad = Math.round(16 * density);
        ll.setPadding(pad, pad, pad, pad);

        EditText nameEt = new EditText(context);
        nameEt.setHint("按键名称（显示在按钮上）");
        nameEt.setSingleLine(true);
        nameEt.setInputType(InputType.TYPE_CLASS_TEXT);
        nameEt.setText(e.label == null ? "" : e.label);
        ll.addView(nameEt);

        final TextView sizeTv = new TextView(context);
        sizeTv.setText("大小：" + Math.round(e.sizeDp) + " dp");
        ll.addView(sizeTv);
        final SeekBar sizeSb = new SeekBar(context);
        sizeSb.setMax(MAX_SIZE_DP - MIN_SIZE_DP);
        sizeSb.setProgress(Math.round(e.sizeDp) - MIN_SIZE_DP);
        sizeSb.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                sizeTv.setText("大小：" + (progress + MIN_SIZE_DP) + " dp");
            }

            @Override
            public void onStartTrackingTouch(SeekBar seekBar) {
            }

            @Override
            public void onStopTrackingTouch(SeekBar seekBar) {
            }
        });
        ll.addView(sizeSb);

        final TextView alphaTv = new TextView(context);
        alphaTv.setText("不透明度：" + Math.round(e.alpha * 100) + "%");
        ll.addView(alphaTv);
        final SeekBar alphaSb = new SeekBar(context);
        alphaSb.setMax(100 - MIN_ALPHA_PCT);
        alphaSb.setProgress(Math.round(e.alpha * 100) - MIN_ALPHA_PCT);
        alphaSb.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                alphaTv.setText("不透明度：" + (progress + MIN_ALPHA_PCT) + "%");
            }

            @Override
            public void onStartTrackingTouch(SeekBar seekBar) {
            }

            @Override
            public void onStopTrackingTouch(SeekBar seekBar) {
            }
        });
        ll.addView(alphaSb);

        AlertDialog.Builder b = new AlertDialog.Builder(context);
        b.setTitle("编辑按键");
        b.setView(ll);
        b.setPositiveButton("确定", new DialogInterface.OnClickListener() {
            @Override
            public void onClick(DialogInterface dialog, int which) {
                String newName = nameEt.getText().toString().trim();
                if (newName.isEmpty()) {
                    newName = KeyMapCatalog.defaultLabel(e.codes);
                }
                e.label = newName;
                e.sizeDp = MIN_SIZE_DP + sizeSb.getProgress();
                e.alpha = (MIN_ALPHA_PCT + alphaSb.getProgress()) / 100f;
                applyLayout(bv);
                bv.invalidate();
                store.save();
            }
        });
        b.setNeutralButton("更改按键", new DialogInterface.OnClickListener() {
            @Override
            public void onClick(DialogInterface dialog, int which) {
                final String oldDefault = KeyMapCatalog.defaultLabel(e.codes);
                showKeyPicker(e.codes, new PickerCallback() {
                    @Override
                    public void onPicked(int[] codes) {
                        e.codes = codes;
                        if (e.label == null || e.label.isEmpty() || e.label.equals(oldDefault)) {
                            e.label = KeyMapCatalog.defaultLabel(codes);
                        }
                        bv.invalidate();
                        store.save();
                        showEditDialog(bv);
                    }
                });
            }
        });
        b.setNegativeButton("删除", new DialogInterface.OnClickListener() {
            @Override
            public void onClick(DialogInterface dialog, int which) {
                if (p != null) {
                    p.entries.remove(e);
                    store.save();
                    reload();
                }
            }
        });
        b.show();
    }

    private void showPlanDialog() {
        final List<KeyMapProfile> profiles = store.getProfiles();
        final String[] names = new String[profiles.size()];
        int current = 0;
        KeyMapProfile active = store.getActiveProfile();
        for (int i = 0; i < profiles.size(); i++) {
            names[i] = profiles.get(i).name;
            if (active != null && profiles.get(i).id.equals(active.id)) {
                current = i;
            }
        }
        AlertDialog.Builder b = new AlertDialog.Builder(context);
        b.setTitle("按键方案");
        b.setSingleChoiceItems(names, current, new DialogInterface.OnClickListener() {
            @Override
            public void onClick(DialogInterface dialog, int which) {
                store.setActiveProfile(profiles.get(which).id);
                store.save();
                reload();
                dialog.dismiss();
            }
        });
        b.setNeutralButton("新建", new DialogInterface.OnClickListener() {
            @Override
            public void onClick(DialogInterface dialog, int which) {
                promptForProfileName("新建方案", "方案名称", "", new NameCallback() {
                    @Override
                    public void onName(String name) {
                        store.createProfile(name);
                        store.save();
                        reload();
                    }
                });
            }
        });
        b.setNegativeButton("删除当前", new DialogInterface.OnClickListener() {
            @Override
            public void onClick(DialogInterface dialog, int which) {
                KeyMapProfile a = store.getActiveProfile();
                if (a != null) {
                    store.deleteProfile(a.id);
                    store.save();
                    reload();
                }
            }
        });
        b.setPositiveButton("关闭", null);
        b.show();
    }

    private interface NameCallback {
        void onName(String name);
    }

    private void promptForProfileName(String title, String hint, String initial, final NameCallback cb) {
        final EditText et = new EditText(context);
        et.setSingleLine(true);
        et.setHint(hint);
        et.setText(initial);
        AlertDialog.Builder b = new AlertDialog.Builder(context);
        b.setTitle(title);
        b.setView(et);
        b.setPositiveButton("确定", new DialogInterface.OnClickListener() {
            @Override
            public void onClick(DialogInterface dialog, int which) {
                String n = et.getText().toString().trim();
                if (n.isEmpty()) {
                    n = "我的方案";
                }
                cb.onName(n);
            }
        });
        b.setNegativeButton("取消", null);
        b.show();
    }
}
