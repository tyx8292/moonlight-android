package com.limelight.binding.input.keymapper;

import android.app.AlertDialog;
import android.content.Context;
import android.content.DialogInterface;
import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.drawable.GradientDrawable;
import android.text.InputType;
import android.util.DisplayMetrics;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

import com.limelight.R;
import com.limelight.binding.video.PerfOverlayStats;
import com.limelight.nvstream.NvConnection;
import com.limelight.nvstream.input.KeyboardPacket;
import com.limelight.nvstream.input.MouseButtonPacket;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Virtual keyboard / key mapping overlay.
 *
 * Edit mode shows the top toolbar (方案名称 / 单个按键 / 组合键 / 3D视角控制 / 清空 / 取消 / 保存);
 * "单个按键" opens the full-screen {@link VirtualKeyboardPanel} with the PC keyboard,
 * mouse/wheel cards and function cards. On-screen widgets support single keys, combos,
 * mouse buttons, direction wheels (固定位置 or 自由摇杆-左半屏触发), function clips
 * (轮盘功能夹 / 列表功能夹), macros, hide-all, quick zoom, right-click mode, keyboard input
 * and a 3D look pad. Selecting a widget opens its settings panel (size / opacity / wheel
 * position / edit keys / delete).
 */
public class KeyMapOverlay {
    private static final short WHEEL_STEP = 120;
    private static final int MAX_COMBO = 4;
    private static final int MIN_SIZE_DP = 26;
    private static final int MAX_SIZE_DP = 130;

    private static final int BAR_BG = 0xFF1B1B20;
    private static final int TEXT = 0xFFE9E9EF;
    private static final int SUB = 0xFF8E8E99;
    private static final int BLUE = 0xFF3D7BFF;

    private final Context context;
    private final NvConnection conn;
    private final FrameLayout parent;
    private final View streamView;
    private final KeyMapStore store;
    private final float density;
    private int screenW, screenH;
    private FrameLayout.LayoutParams toggleParams;
    private final View.OnLayoutChangeListener layoutListener;

    private final FrameLayout root;
    private final Button editToggle;
    private final View perfToggle;
    private FrameLayout.LayoutParams perfToggleParams;
    private final PerfStatsBar perfStatsBar;
    private final View keyboardToggle;
    private FrameLayout.LayoutParams keyboardParams;
    private final LinearLayout editBar;

    /** Manually opens/closes the Android soft keyboard from the button under the gear. */
    public interface KeyboardCallback {
        void onToggle();
        boolean isShowing();
    }
    private KeyboardCallback keyboardCallback = null;

    public void setKeyboardCallback(KeyboardCallback cb) {
        this.keyboardCallback = cb;
    }
    private final LinearLayout configPanel;
    private final VirtualKeyboardPanel panel;

    private final List<Widget> widgets = new ArrayList<>();
    private final Map<View, Widget> widgetByView = new HashMap<>();
    private final Map<Widget, int[]> heldCodes = new LinkedHashMap<>();
    private final Map<Widget, Integer> wheelDirCode = new HashMap<>();

    private boolean editMode = false;
    private boolean hiddenFlag = false;
    private boolean allHidden = false;
    private boolean rightClickMode = false;
    private boolean zoomActive = false;
    private KeyMapProfile.Entry selected = null;
    private List<KeyMapProfile.Entry> backupEntries = null;

    private Widget floatingWidget = null;
    private int floatingPointerId = -1;
    private int floatingMx, floatingMy;

    private View listScrim = null;
    private View listPopup = null;
    private KeyMapRadialMenuView radialMenu = null;
    private boolean radialPreview = false;

    private static class Widget {
        KeyMapProfile.Entry entry;
        View view;

        Widget(KeyMapProfile.Entry entry, View view) {
            this.entry = entry;
            this.view = view;
        }
    }

    public KeyMapOverlay(Context context, NvConnection conn, FrameLayout parent, View streamView) {
        this.context = context;
        this.conn = conn;
        this.parent = parent;
        this.streamView = streamView;
        this.store = new KeyMapStore(context);
        this.density = context.getResources().getDisplayMetrics().density;
        this.screenW = context.getResources().getDisplayMetrics().widthPixels;
        this.screenH = context.getResources().getDisplayMetrics().heightPixels;

        root = new FrameLayout(context);
        parent.addView(root, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));

        // Floating toggle button (gear)
        editToggle = new Button(context);
        editToggle.setBackgroundResource(R.drawable.ic_settings);
        editToggle.setAlpha(0.25f);
        editToggle.setFocusable(false);
        int toggleSize = (int) (screenH * 0.08f);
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

        // AxiXi-style performance stats HUD at the top of the stream
        perfStatsBar = new PerfStatsBar(context);
        FrameLayout.LayoutParams perfBarParams = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.TOP | Gravity.CENTER_HORIZONTAL);
        perfBarParams.topMargin = Math.round(4 * density);
        perfBarParams.leftMargin = Math.round(8 * density);
        perfBarParams.rightMargin = Math.round(8 * density);
        root.addView(perfStatsBar, perfBarParams);

        // Performance stats toggle right above the gear
        perfToggle = new PerfToggleButtonView(context);
        perfToggleParams = new FrameLayout.LayoutParams(toggleSize, toggleSize);
        perfToggleParams.leftMargin = toggleParams.leftMargin;
        perfToggleParams.topMargin = Math.round(15 * density);
        perfToggle.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                perfStatsBar.toggle();
                perfToggle.invalidate();
            }
        });
        root.addView(perfToggle, perfToggleParams);

        // Android soft-keyboard button right below the gear
        keyboardToggle = new KeyboardButtonView(context);
        keyboardParams = new FrameLayout.LayoutParams(toggleSize, toggleSize);
        keyboardParams.leftMargin = toggleParams.leftMargin;
        keyboardParams.topMargin = toggleParams.topMargin + toggleSize + Math.round(8 * density);
        keyboardToggle.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (keyboardCallback != null) {
                    keyboardCallback.onToggle();
                }
                keyboardToggle.invalidate();
                keyboardToggle.postDelayed(new Runnable() {
                    @Override
                    public void run() {
                        keyboardToggle.invalidate();
                    }
                }, 250);
            }
        });
        root.addView(keyboardToggle, keyboardParams);

        // Main edit toolbar
        editBar = new LinearLayout(context);
        editBar.setOrientation(LinearLayout.HORIZONTAL);
        editBar.setGravity(Gravity.CENTER_VERTICAL);
        editBar.setBackgroundColor(BAR_BG);
        int bpad = dp(6);
        editBar.setPadding(bpad, bpad, bpad, bpad);
        editBar.setVisibility(View.GONE);
        buildEditBar();
        FrameLayout.LayoutParams blp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, dp(42));
        blp.gravity = Gravity.TOP;
        root.addView(editBar, blp);

        // Selected-widget settings panel
        configPanel = new LinearLayout(context);
        configPanel.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable cfgBg = new GradientDrawable();
        cfgBg.setColor(0xE61E1E25);
        cfgBg.setCornerRadius(dp(10));
        configPanel.setBackground(cfgBg);
        configPanel.setPadding(dp(10), dp(8), dp(10), dp(8));
        configPanel.setVisibility(View.GONE);
        FrameLayout.LayoutParams clp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT);
        clp.topMargin = dp(46);
        clp.leftMargin = dp(8);
        clp.rightMargin = dp(8);
        root.addView(configPanel, clp);

        // Full-screen virtual keyboard setup panel (added last so it is always on top)
        panel = new VirtualKeyboardPanel(context, panelListener, screenW, screenH);
        root.addView(panel.getView(), new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));

        root.setOnTouchListener(new View.OnTouchListener() {
            @Override
            public boolean onTouch(View v, MotionEvent event) {
                return handleRootTouch(event);
            }
        });

        reload();

        // Rotation completes asynchronously; re-fit to the real container size whenever it changes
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

    private final VirtualKeyboardPanel.Listener panelListener = new VirtualKeyboardPanel.Listener() {
        @Override
        public List<KeyMapProfile.Entry> entries() {
            KeyMapProfile p = store.getActiveProfile();
            return p == null ? new ArrayList<KeyMapProfile.Entry>() : p.entries;
        }

        @Override
        public void onAddEntry(KeyMapProfile.Entry e) {
            KeyMapProfile p = store.getActiveProfile();
            if (p == null) {
                return;
            }
            p.entries.add(e);
            store.save();
            reload();
        }

        @Override
        public void onRemoveEntries(List<KeyMapProfile.Entry> toRemove) {
            KeyMapProfile p = store.getActiveProfile();
            if (p == null || toRemove == null || toRemove.isEmpty()) {
                return;
            }
            p.entries.removeAll(toRemove);
            store.save();
            reload();
        }

        @Override
        public void onEntryUpdated(KeyMapProfile.Entry e) {
            store.save();
            reload();
        }

        @Override
        public void onClosed() {
            reload();
        }
    };

    private int dp(float v) {
        return Math.round(v * density);
    }

    private static float clamp(float v, float min, float max) {
        return Math.max(min, Math.min(max, v));
    }

    private static int clampInt(int v, int min, int max) {
        return Math.max(min, Math.min(max, v));
    }

    private static GradientDrawable roundBg(int color, float radiusPx) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(radiusPx);
        return g;
    }

    // ------------------------------------------------------------------------------------
    // Lifecycle / layout
    // ------------------------------------------------------------------------------------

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
        panel.setScreenSize(w, h);

        if (toggleParams != null) {
            int toggleSize = (int) (screenH * 0.08f);
            toggleParams.width = toggleSize;
            toggleParams.height = toggleSize;
            toggleParams.leftMargin = Math.round(15 * density);
            toggleParams.topMargin = Math.round(15 * density) + toggleSize + Math.round(8 * density);
            editToggle.setLayoutParams(toggleParams);
            if (perfToggleParams != null) {
                perfToggleParams.width = toggleSize;
                perfToggleParams.height = toggleSize;
                perfToggleParams.leftMargin = toggleParams.leftMargin;
                perfToggleParams.topMargin = Math.round(15 * density);
                perfToggle.setLayoutParams(perfToggleParams);
            }
            FrameLayout.LayoutParams perfBarParams =
                    (FrameLayout.LayoutParams) perfStatsBar.getLayoutParams();
            perfBarParams.gravity = Gravity.TOP | (screenW >= screenH
                    ? Gravity.CENTER_HORIZONTAL : Gravity.RIGHT);
            perfBarParams.topMargin = Math.round(4 * density);
            perfBarParams.leftMargin = Math.round(8 * density);
            perfBarParams.rightMargin = Math.round(8 * density);
            perfStatsBar.setLayoutParams(perfBarParams);
            if (keyboardParams != null) {
                keyboardParams.width = toggleSize;
                keyboardParams.height = toggleSize;
                keyboardParams.leftMargin = toggleParams.leftMargin;
                keyboardParams.topMargin = toggleParams.topMargin + toggleSize + Math.round(8 * density);
                keyboardToggle.setLayoutParams(keyboardParams);
            }
        }
        endFloating();
        for (Widget wd : widgets) {
            applyLayout(wd);
        }
        updateVisibility();
    }

    public void hide() {
        releaseAllHeld();
        endFloating();
        dismissListPopup();
        hiddenFlag = true;
        root.setVisibility(View.GONE);
    }

    public void show() {
        hiddenFlag = false;
        root.setVisibility(View.VISIBLE);
        updateVisibility();
    }

    public void destroy() {
        releaseAllHeld();
        endFloating();
        dismissListPopup();
        if (panel.isOpen()) {
            panel.close();
        }
        parent.removeOnLayoutChangeListener(layoutListener);
        parent.removeView(root);
    }

    public boolean isEditing() {
        return editMode;
    }

    /** Push the latest structured stream stats into the compact HUD. */
    public void updatePerfStats(PerfOverlayStats stats) {
        if (perfStatsBar != null) {
            perfStatsBar.update(stats);
        }
    }

    /** Hide/restore the HUD on PiP or stream stop without changing the user's toggle. */
    public void setPerfStatsLifecycleVisible(boolean visible) {
        if (perfStatsBar != null) {
            perfStatsBar.setLifecycleVisible(visible);
        }
    }

    // ------------------------------------------------------------------------------------
    // Widget creation / layout
    // ------------------------------------------------------------------------------------

    private void reload() {
        releaseAllHeld();
        endFloating();
        dismissListPopup();
        for (Widget wd : widgets) {
            root.removeView(wd.view);
        }
        widgets.clear();
        widgetByView.clear();

        KeyMapProfile p = store.getActiveProfile();
        if (p != null) {
            for (KeyMapProfile.Entry e : p.entries) {
                addWidget(e);
            }
        }
        if (selected != null && (p == null || !p.entries.contains(selected))) {
            selected = null;
        }

        // Keep the edit bar / config panel / setup panel on top of the widgets
        editBar.bringToFront();
        configPanel.bringToFront();
        panel.getView().bringToFront();

        if (editMode && selected != null) {
            Widget sw = findWidget(selected);
            if (sw != null) {
                setSelectedVisual(sw, true);
                showConfigFor(sw);
            } else {
                selected = null;
                configPanel.setVisibility(View.GONE);
            }
        } else if (!editMode) {
            configPanel.setVisibility(View.GONE);
        }
        updateVisibility();
    }

    private void addWidget(KeyMapProfile.Entry e) {
        View v;
        if (e.isWheel()) {
            KeyMapWheelView wv = new KeyMapWheelView(context, e);
            wv.setListener(new KeyMapWheelView.Listener() {
                @Override
                public void onDirChanged(KeyMapWheelView view, int dir) {
                    Widget w = widgetByView.get(view);
                    if (w != null) {
                        handleWheelDir(w, dir);
                    }
                }

                @Override
                public void onEditTap(KeyMapWheelView view) {
                    Widget w = widgetByView.get(view);
                    if (w != null) {
                        selectWidget(w);
                    }
                }

                @Override
                public void onMoveStep(KeyMapWheelView view, float dx, float dy) {
                    Widget w = widgetByView.get(view);
                    if (w != null) {
                        moveEntry(w, dx, dy);
                    }
                }
            });
            wv.setEditMode(editMode);
            v = wv;
        } else if (e.isFunc() && (KeyMapProfile.FUNC_WHEEL_MENU.equals(e.func)
                || KeyMapProfile.FUNC_LIST_MENU.equals(e.func))) {
            KeyMapMenuView mv = new KeyMapMenuView(context, e);
            mv.setListener(new KeyMapMenuView.Listener() {
                @Override
                public void onSlotTriggered(KeyMapMenuView view, int index) {
                    Widget w = widgetByView.get(view);
                    if (w != null) {
                        handleMenuSlot(w, index);
                    }
                }

                @Override
                public void onListTap(KeyMapMenuView view) {
                    Widget w = widgetByView.get(view);
                    if (w != null) {
                        showStorageBox(w);
                    }
                }

                @Override
                public void onEditTap(KeyMapMenuView view) {
                    Widget w = widgetByView.get(view);
                    if (w != null) {
                        selectWidget(w);
                    }
                }

                @Override
                public void onMoveStep(KeyMapMenuView view, float dx, float dy) {
                    Widget w = widgetByView.get(view);
                    if (w != null) {
                        moveEntry(w, dx, dy);
                    }
                }

                @Override
                public void onExpandRequest(KeyMapMenuView view) {
                    Widget w = widgetByView.get(view);
                    if (w != null) {
                        showRadialMenu(w);
                    }
                }

                @Override
                public void onExpandMove(KeyMapMenuView view, float rawX, float rawY) {
                    if (radialMenu != null) {
                        radialMenu.feedMove(toRootX(rawX), toRootY(rawY));
                    }
                }

                @Override
                public void onExpandUp(KeyMapMenuView view, float rawX, float rawY) {
                    if (radialMenu != null) {
                        radialMenu.feedUp(toRootX(rawX), toRootY(rawY));
                    } else {
                        dismissRadialMenu();
                    }
                }
            });
            mv.setEditMode(editMode);
            v = mv;
        } else if (e.isFunc() && KeyMapProfile.FUNC_LOOK.equals(e.func)) {
            KeyMapLookView lv = new KeyMapLookView(context, e);
            lv.setListener(new KeyMapLookView.Listener() {
                @Override
                public void onLook(KeyMapLookView view, float dx, float dy) {
                    conn.sendMouseMove((short) clamp(Math.round(dx), -400, 400),
                            (short) clamp(Math.round(dy), -400, 400));
                }

                @Override
                public void onEditTap(KeyMapLookView view) {
                    Widget w = widgetByView.get(view);
                    if (w != null) {
                        selectWidget(w);
                    }
                }

                @Override
                public void onMoveStep(KeyMapLookView view, float dx, float dy) {
                    Widget w = widgetByView.get(view);
                    if (w != null) {
                        moveEntry(w, dx, dy);
                    }
                }
            });
            lv.setEditMode(editMode);
            v = lv;
        } else {
            KeyMapButtonView bv = new KeyMapButtonView(context, e);
            bv.setListener(new KeyMapButtonView.Listener() {
                @Override
                public void onButtonPressed(KeyMapButtonView view) {
                    Widget w = widgetByView.get(view);
                    if (w != null) {
                        handleSimplePressed(w);
                    }
                }

                @Override
                public void onButtonReleased(KeyMapButtonView view) {
                    Widget w = widgetByView.get(view);
                    if (w != null) {
                        handleSimpleReleased(w);
                    }
                }

                @Override
                public void onEditTap(KeyMapButtonView view) {
                    Widget w = widgetByView.get(view);
                    if (w != null) {
                        selectWidget(w);
                    }
                }

                @Override
                public void onMoveStep(KeyMapButtonView view, float dx, float dy) {
                    Widget w = widgetByView.get(view);
                    if (w != null) {
                        moveEntry(w, dx, dy);
                    }
                }

                @Override
                public void onResizeTo(KeyMapButtonView view, float sizePx) {
                    Widget w = widgetByView.get(view);
                    if (w != null) {
                        w.entry.sizeDp = clamp(sizePx / density, MIN_SIZE_DP, MAX_SIZE_DP);
                        applyLayout(w);
                    }
                }
            });
            bv.setEditMode(editMode);
            v = bv;
        }

        Widget w = new Widget(e, v);
        widgets.add(w);
        widgetByView.put(v, w);

        int size = sizePx(w);
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(size, size);
        int insertAt = root.indexOfChild(editBar);
        if (insertAt < 0) {
            root.addView(v, lp);
        } else {
            root.addView(v, insertAt, lp);
        }
        applyLayout(w);
    }

    private int sizePx(Widget w) {
        if (w.view instanceof KeyMapWheelView) {
            return ((KeyMapWheelView) w.view).sizePx();
        }
        if (w.view instanceof KeyMapMenuView) {
            return ((KeyMapMenuView) w.view).sizePx();
        }
        if (w.view instanceof KeyMapLookView) {
            return ((KeyMapLookView) w.view).sizePx();
        }
        if (w.view instanceof KeyMapButtonView) {
            return ((KeyMapButtonView) w.view).sizePx();
        }
        return dp(48);
    }

    private void applyLayout(Widget w) {
        KeyMapProfile.Entry e = w.entry;
        int size = sizePx(w);
        FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) w.view.getLayoutParams();
        int left = clampInt(Math.round(e.x * screenW - size / 2f), 0, Math.max(0, screenW - size));
        int top = clampInt(Math.round(e.y * screenH - size / 2f), 0, Math.max(0, screenH - size));
        if (lp == null || lp.width != size || lp.height != size
                || lp.leftMargin != left || lp.topMargin != top) {
            // Always install a fresh LayoutParams object: reusing one already owned by the
            // view can skip the layout pass on some devices, leaving the widget stale.
            FrameLayout.LayoutParams nlp = new FrameLayout.LayoutParams(size, size);
            nlp.leftMargin = left;
            nlp.topMargin = top;
            w.view.setLayoutParams(nlp);
        }
        w.view.invalidate();
    }

    private Widget findWidget(KeyMapProfile.Entry e) {
        for (Widget w : widgets) {
            if (w.entry == e) {
                return w;
            }
        }
        return null;
    }

    private void moveEntry(Widget w, float dx, float dy) {
        KeyMapProfile.Entry e = w.entry;
        e.x = clamp(e.x + dx / screenW, 0.02f, 0.98f);
        e.y = clamp(e.y + dy / screenH, 0.02f, 0.98f);
        applyLayout(w);
    }

    private void updateVisibility() {
        if (hiddenFlag) {
            root.setVisibility(View.GONE);
            return;
        }
        KeyMapProfile.Entry hideEntry = null;
        for (Widget w : widgets) {
            if (w.entry.isFunc(KeyMapProfile.FUNC_HIDE)) {
                hideEntry = w.entry;
                break;
            }
        }
        for (Widget w : widgets) {
            int vis = View.VISIBLE;
            if (!editMode) {
                if (w.entry.isWheel() && w.entry.floating && w != floatingWidget) {
                    vis = View.INVISIBLE;
                }
                if (allHidden && w.entry != hideEntry && w != floatingWidget) {
                    vis = View.INVISIBLE;
                }
            }
            w.view.setVisibility(vis);
        }
        // In runtime the root must stay non-clickable so touches that are not caught by a
        // floating joystick fall through to the stream below (the OnTouchListener still runs).
        if (!editMode) {
            root.setClickable(false);
        }
    }

    // ------------------------------------------------------------------------------------
    // Edit mode
    // ------------------------------------------------------------------------------------

    private void buildEditBar() {
        editBar.addView(barBtn("方案名称 ✎", false, new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                showProfileDialog();
            }
        }));
        editBar.addView(barBtn("＋ 单个按键", false, new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                panel.openAdd();
            }
        }));
        editBar.addView(barBtn("＋ 组合键", false, new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                panel.openCombo();
            }
        }));
        editBar.addView(barBtn("◎ 3D视角控制", false, new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                addLookEntry();
            }
        }));
        editBar.addView(barBtn("清空", false, new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                confirmClear();
            }
        }));
        editBar.addView(barBtn("取消", false, new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                exitEditMode(false);
            }
        }));
        editBar.addView(barBtn("保存", true, new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                exitEditMode(true);
            }
        }));
        View spacer = new View(context);
        editBar.addView(spacer, new LinearLayout.LayoutParams(0, 1, 1f));
    }

    private TextView barBtn(String label, boolean primary, View.OnClickListener l) {
        TextView t = new TextView(context);
        t.setText(label);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        t.setTextColor(0xFFFFFFFF);
        t.setGravity(Gravity.CENTER);
        t.setIncludeFontPadding(false);
        t.setSingleLine(true);
        t.setMinHeight(dp(28));
        t.setPadding(dp(10), dp(6), dp(10), dp(6));
        t.setBackground(roundBg(primary ? BLUE : 0xFF2A2A32, dp(6)));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, dp(28));
        lp.rightMargin = dp(5);
        t.setLayoutParams(lp);
        t.setOnClickListener(l);
        return t;
    }

    private void enterEditMode() {
        if (editMode) {
            return;
        }
        releaseAllHeld();
        endFloating();
        dismissListPopup();
        allHidden = false;

        backupEntries = new ArrayList<>();
        KeyMapProfile p = store.getActiveProfile();
        if (p != null) {
            for (KeyMapProfile.Entry e : p.entries) {
                backupEntries.add(e.copy());
            }
        }

        editMode = true;
        selected = null;
        root.setClickable(true);
        root.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                deselect();
            }
        });
        editToggle.setVisibility(View.GONE);
        perfToggle.setVisibility(View.GONE);
        perfStatsBar.setVisibility(View.GONE);
        keyboardToggle.setVisibility(View.GONE);
        editBar.setVisibility(View.VISIBLE);
        configPanel.setVisibility(View.GONE);
        for (Widget w : widgets) {
            setEditMode(w, true);
        }
        updateVisibility();
    }

    private void exitEditMode(boolean save) {
        if (!editMode) {
            return;
        }
        if (panel.isOpen()) {
            panel.close();
        }
        releaseAllHeld();
        dismissListPopup();
        if (!save && backupEntries != null) {
            KeyMapProfile p = store.getActiveProfile();
            if (p != null) {
                p.entries.clear();
                for (KeyMapProfile.Entry e : backupEntries) {
                    p.entries.add(e);
                }
            }
            // Some edit actions persist immediately; write the restored state back too.
            store.save();
        }
        if (save) {
            store.save();
        }
        backupEntries = null;
        editMode = false;
        selected = null;
        root.setOnClickListener(null);
        root.setClickable(false);
        editBar.setVisibility(View.GONE);
        configPanel.setVisibility(View.GONE);
        editToggle.setVisibility(View.VISIBLE);
        perfToggle.setVisibility(View.VISIBLE);
        perfToggle.invalidate();
        perfStatsBar.setVisibility(perfStatsBar.isUserEnabled()
                && perfStatsBar.getText().length() > 0 ? View.VISIBLE : View.GONE);
        keyboardToggle.setVisibility(View.VISIBLE);
        keyboardToggle.invalidate();
        for (Widget w : widgets) {
            setEditMode(w, false);
            setSelectedVisual(w, false);
        }
        updateVisibility();
        reload();
    }

    private void setEditMode(Widget w, boolean on) {
        if (w.view instanceof KeyMapButtonView) {
            ((KeyMapButtonView) w.view).setEditMode(on);
        } else if (w.view instanceof KeyMapWheelView) {
            ((KeyMapWheelView) w.view).setEditMode(on);
        } else if (w.view instanceof KeyMapMenuView) {
            ((KeyMapMenuView) w.view).setEditMode(on);
        } else if (w.view instanceof KeyMapLookView) {
            ((KeyMapLookView) w.view).setEditMode(on);
        }
    }

    private void setSelectedVisual(Widget w, boolean sel) {
        if (w.view instanceof KeyMapButtonView) {
            ((KeyMapButtonView) w.view).setSelectedState(sel);
        } else if (w.view instanceof KeyMapWheelView) {
            ((KeyMapWheelView) w.view).setSelectedState(sel);
        } else if (w.view instanceof KeyMapMenuView) {
            ((KeyMapMenuView) w.view).setSelectedState(sel);
        } else if (w.view instanceof KeyMapLookView) {
            ((KeyMapLookView) w.view).setSelectedState(sel);
        }
    }

    private void selectWidget(Widget w) {
        if (!editMode) {
            return;
        }
        selected = w.entry;
        for (Widget x : widgets) {
            setSelectedVisual(x, x == w);
        }
        showConfigFor(w);
        configPanel.bringToFront();
        panel.getView().bringToFront();
    }

    private void deselect() {
        selected = null;
        for (Widget x : widgets) {
            setSelectedVisual(x, false);
        }
        configPanel.setVisibility(View.GONE);
    }

    private void addLookEntry() {
        KeyMapProfile p = store.getActiveProfile();
        if (p == null) {
            return;
        }
        int n = p.entries.size();
        KeyMapProfile.Entry e = KeyMapProfile.Entry.func(KeyMapProfile.FUNC_LOOK, "视角",
                0.70f + (n % 3) * 0.05f, 0.55f + (n % 2) * 0.08f, 72f, 0.55f);
        p.entries.add(e);
        reload();
        Widget w = findWidget(e);
        if (w != null) {
            selectWidget(w);
        }
    }

    private void confirmClear() {
        new AlertDialog.Builder(context)
                .setTitle("清空所有按键")
                .setMessage("确定要清空当前方案中的所有虚拟按键吗？")
                .setPositiveButton("清空", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        KeyMapProfile p = store.getActiveProfile();
                        if (p != null) {
                            p.entries.clear();
                            selected = null;
                            reload();
                        }
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    // ------------------------------------------------------------------------------------
    // Selected widget settings panel
    // ------------------------------------------------------------------------------------

    private void showConfigFor(final Widget w) {
        final KeyMapProfile.Entry e = w.entry;
        configPanel.setVisibility(View.VISIBLE);
        configPanel.removeAllViews();

        // Row 1: name + type-specific edit + delete
        LinearLayout row1 = new LinearLayout(context);
        row1.setOrientation(LinearLayout.HORIZONTAL);
        row1.setGravity(Gravity.CENTER_VERTICAL);

        TextView name = new TextView(context);
        String nm = e.label == null || e.label.isEmpty() ? defaultLabel(e) : e.label;
        name.setText(nm + " ✎");
        name.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        name.setTextColor(TEXT);
        name.setGravity(Gravity.CENTER_VERTICAL);
        name.setIncludeFontPadding(false);
        name.setSingleLine(true);
        name.setPadding(dp(4), 0, dp(8), 0);
        name.setLayoutParams(new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(30)));
        name.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                promptRename(e, w);
            }
        });
        row1.addView(name);

        View spacer = new View(context);
        row1.addView(spacer, new LinearLayout.LayoutParams(0, 1, 1f));

        if (e.isWheel()) {
            row1.addView(cfgBtn("编辑轮盘按键", new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    panel.openWheelKeys(e);
                }
            }));
        } else if (e.isFunc(KeyMapProfile.FUNC_WHEEL_MENU) || e.isFunc(KeyMapProfile.FUNC_LIST_MENU)) {
            row1.addView(cfgBtn("编辑按键", new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    panel.openMenuFlow(e, e.func);
                }
            }));
            row1.addView(cfgBtn("预览展开", new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    if (e.isFunc(KeyMapProfile.FUNC_WHEEL_MENU)) {
                        if (radialMenu != null && radialPreview) {
                            dismissRadialMenu();
                        } else {
                            showRadialMenu(w, true);
                        }
                    } else {
                        showStorageBox(w);
                    }
                }
            }));
        } else if (e.isFunc(KeyMapProfile.FUNC_MACRO)) {
            row1.addView(cfgBtn("编辑宏按键", new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    panel.openMacroEditor(e);
                }
            }));
        }

        TextView del = cfgBtn("删除", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                KeyMapProfile p = store.getActiveProfile();
                if (p != null) {
                    p.entries.remove(e);
                    selected = null;
                    store.save();
                    reload();
                }
            }
        });
        del.setTextColor(0xFFFF6B6B);
        row1.addView(del);
        configPanel.addView(row1);

        // Row 2: size + opacity sliders
        final float[] sizeSteps = sizeSteps(e);
        final int[] sizeIdx = {nearestStep(sizeSteps, e.sizeDp)};
        LinearLayout row2 = new LinearLayout(context);
        row2.setOrientation(LinearLayout.HORIZONTAL);
        row2.setGravity(Gravity.CENTER_VERTICAL);

        row2.addView(cfgLabel("按键大小"));
        final TextView sizeVal = cfgLabel(String.valueOf(sizeIdx[0] + 1));
        final SeekBar sizeSb = new SeekBar(context);
        sizeSb.setMax(sizeSteps.length - 1);
        sizeSb.setProgress(sizeIdx[0]);
        tintSeekBar(sizeSb);
        sizeSb.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                sizeIdx[0] = progress;
                sizeVal.setText(String.valueOf(progress + 1));
                if (fromUser) {
                    e.sizeDp = sizeSteps[progress];
                    applyLayout(w);
                    setSelectedVisual(w, true);
                    refreshRadialPreview(w);
                }
            }

            @Override
            public void onStartTrackingTouch(SeekBar seekBar) {
            }

            @Override
            public void onStopTrackingTouch(SeekBar seekBar) {
                store.save();
            }
        });
        // Explicit -/+ steppers: some devices swallow SeekBar drags inside the toolbar,
        // so tapping is the reliable way to resize.
        TextView sizeMinus = cfgBtn("－", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (sizeIdx[0] > 0) {
                    sizeSb.setProgress(sizeIdx[0] - 1);
                    e.sizeDp = sizeSteps[sizeIdx[0]];
                    applyLayout(w);
                    setSelectedVisual(w, true);
                    refreshRadialPreview(w);
                    store.save();
                }
            }
        });
        TextView sizePlus = cfgBtn("＋", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (sizeIdx[0] < sizeSteps.length - 1) {
                    sizeSb.setProgress(sizeIdx[0] + 1);
                    e.sizeDp = sizeSteps[sizeIdx[0]];
                    applyLayout(w);
                    setSelectedVisual(w, true);
                    refreshRadialPreview(w);
                    store.save();
                }
            }
        });
        row2.addView(sizeMinus);
        row2.addView(sizeSb, new LinearLayout.LayoutParams(0, dp(30), 1f));
        row2.addView(sizePlus);
        row2.addView(sizeVal);

        row2.addView(cfgLabel("不透明度"));
        final TextView alphaVal = cfgLabel(String.valueOf(Math.round(e.alpha * 100)));
        SeekBar alphaSb = new SeekBar(context);
        alphaSb.setMax(90);
        alphaSb.setProgress(clampInt(Math.round(e.alpha * 100) - 10, 0, 90));
        tintSeekBar(alphaSb);
        alphaSb.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                alphaVal.setText(String.valueOf(progress + 10));
                if (fromUser) {
                    e.alpha = (progress + 10) / 100f;
                    w.view.invalidate();
                }
            }

            @Override
            public void onStartTrackingTouch(SeekBar seekBar) {
            }

            @Override
            public void onStopTrackingTouch(SeekBar seekBar) {
                store.save();
            }
        });
        row2.addView(alphaSb, new LinearLayout.LayoutParams(0, dp(30), 1f));
        row2.addView(alphaVal);
        configPanel.addView(row2);

        // Row 3 (wheel only): position mode
        if (e.isWheel()) {
            LinearLayout row3 = new LinearLayout(context);
            row3.setOrientation(LinearLayout.HORIZONTAL);
            row3.setGravity(Gravity.CENTER_VERTICAL);
            row3.addView(cfgLabel("轮盘位置"));
            row3.addView(modeBtn("固定位置", !e.floating, new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    e.floating = false;
                    store.save();
                    showConfigFor(w);
                    updateVisibility();
                }
            }));
            row3.addView(modeBtn("自由摇杆（左半屏触发）", e.floating, new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    e.floating = true;
                    store.save();
                    showConfigFor(w);
                    updateVisibility();
                }
            }));
            configPanel.addView(row3);
        }

        // Row 4 (操作轮盘 only): expanded radial wheel diameter
        if (e.isFunc(KeyMapProfile.FUNC_WHEEL_MENU)) {
            final float[] expandSteps = new float[]{0.40f, 0.60f, 0.80f, 1.0f, 1.4f};
            final int[] expandIdx = {nearestStep(expandSteps, e.expandedScale)};
            LinearLayout row4 = new LinearLayout(context);
            row4.setOrientation(LinearLayout.HORIZONTAL);
            row4.setGravity(Gravity.CENTER_VERTICAL);
            row4.addView(cfgLabel("展开大小"));
            final TextView expandVal = cfgLabel(String.valueOf(expandIdx[0] + 1));
            final SeekBar expandSb = new SeekBar(context);
            expandSb.setMax(expandSteps.length - 1);
            expandSb.setProgress(expandIdx[0]);
            tintSeekBar(expandSb);
            expandSb.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
                @Override
                public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                    expandIdx[0] = progress;
                    expandVal.setText(String.valueOf(progress + 1));
                    if (fromUser) {
                        e.expandedScale = expandSteps[progress];
                        refreshRadialPreview(w);
                    }
                }

                @Override
                public void onStartTrackingTouch(SeekBar seekBar) {
                }

                @Override
                public void onStopTrackingTouch(SeekBar seekBar) {
                    store.save();
                }
            });
            TextView expandMinus = cfgBtn("－", new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    if (expandIdx[0] > 0) {
                        expandSb.setProgress(expandIdx[0] - 1);
                        e.expandedScale = expandSteps[expandIdx[0]];
                        refreshRadialPreview(w);
                        store.save();
                    }
                }
            });
            TextView expandPlus = cfgBtn("＋", new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    if (expandIdx[0] < expandSteps.length - 1) {
                        expandSb.setProgress(expandIdx[0] + 1);
                        e.expandedScale = expandSteps[expandIdx[0]];
                        refreshRadialPreview(w);
                        store.save();
                    }
                }
            });
            row4.addView(expandMinus);
            row4.addView(expandSb, new LinearLayout.LayoutParams(0, dp(30), 1f));
            row4.addView(expandPlus);
            row4.addView(expandVal);
            configPanel.addView(row4);
        }
    }

    private String defaultLabel(KeyMapProfile.Entry e) {
        if (e.isWheel()) {
            return "轮盘";
        }
        if (e.isFunc()) {
            if (e.isFunc(KeyMapProfile.FUNC_HIDE)) return "隐藏";
            if (e.isFunc(KeyMapProfile.FUNC_ZOOM)) return "放大";
            if (e.isFunc(KeyMapProfile.FUNC_RIGHTCLICK)) return "右键";
            if (e.isFunc(KeyMapProfile.FUNC_WHEEL_MENU)) return "操作轮盘";
            if (e.isFunc(KeyMapProfile.FUNC_LIST_MENU)) return "收纳盒";
            if (e.isFunc(KeyMapProfile.FUNC_MACRO)) return "宏";
            if (e.isFunc(KeyMapProfile.FUNC_KEYBOARD)) return "键盘";
            if (e.isFunc(KeyMapProfile.FUNC_LOOK)) return "视角";
        }
        return KeyMapCatalog.defaultLabel(e.codes);
    }

    private float[] sizeSteps(KeyMapProfile.Entry e) {
        if (e.isWheel()) {
            return new float[]{80, 105, 130, 155, 185};
        }
        if (e.isFunc(KeyMapProfile.FUNC_WHEEL_MENU)) {
            return new float[]{44, 52, 60, 70, 82};
        }
        if (e.isFunc()) {
            return new float[]{42, 50, 58, 68, 80};
        }
        return new float[]{32, 40, 48, 58, 70};
    }

    private int nearestStep(float[] steps, float value) {
        int best = 0;
        float bestD = Float.MAX_VALUE;
        for (int i = 0; i < steps.length; i++) {
            float d = Math.abs(steps[i] - value);
            if (d < bestD) {
                bestD = d;
                best = i;
            }
        }
        return best;
    }

    private TextView cfgLabel(String s) {
        TextView t = new TextView(context);
        t.setText(s);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        t.setTextColor(0xFFC8C8D2);
        t.setGravity(Gravity.CENTER_VERTICAL);
        t.setIncludeFontPadding(false);
        t.setSingleLine(true);
        t.setPadding(dp(4), 0, dp(4), 0);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, dp(30));
        t.setLayoutParams(lp);
        return t;
    }

    private TextView cfgBtn(String label, View.OnClickListener l) {
        TextView t = new TextView(context);
        t.setText(label);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        t.setTextColor(0xFFFFFFFF);
        t.setGravity(Gravity.CENTER);
        t.setIncludeFontPadding(false);
        t.setSingleLine(true);
        t.setPadding(dp(9), 0, dp(9), 0);
        t.setBackground(roundBg(0xFF3A3A44, dp(6)));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, dp(30));
        lp.leftMargin = dp(6);
        t.setLayoutParams(lp);
        t.setOnClickListener(l);
        return t;
    }

    private TextView modeBtn(String label, boolean active, View.OnClickListener l) {
        TextView t = new TextView(context);
        t.setText((active ? "● " : "○ ") + label);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        t.setTextColor(active ? 0xFFFFFFFF : 0xFFB8B8C4);
        t.setGravity(Gravity.CENTER);
        t.setIncludeFontPadding(false);
        t.setSingleLine(true);
        t.setPadding(dp(10), 0, dp(10), 0);
        t.setBackground(roundBg(active ? BLUE : 0xFF3A3A44, dp(6)));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, dp(30));
        lp.leftMargin = dp(6);
        t.setLayoutParams(lp);
        t.setOnClickListener(l);
        return t;
    }

    private void tintSeekBar(SeekBar sb) {
        ColorStateList blue = ColorStateList.valueOf(BLUE);
        sb.setProgressTintList(blue);
        sb.setThumbTintList(blue);
        sb.setProgressBackgroundTintList(ColorStateList.valueOf(0xFF44444E));
    }

    private void promptRename(final KeyMapProfile.Entry e, final Widget w) {
        final EditText et = new EditText(context);
        et.setSingleLine(true);
        et.setText(e.label == null ? "" : e.label);
        new AlertDialog.Builder(context)
                .setTitle("按键名称")
                .setView(et)
                .setPositiveButton("确定", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        String s = et.getText().toString().trim();
                        e.label = s.isEmpty() ? defaultLabel(e) : s;
                        store.save();
                        w.view.invalidate();
                        showConfigFor(w);
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    // ------------------------------------------------------------------------------------
    // Profile dialog
    // ------------------------------------------------------------------------------------

    private void showProfileDialog() {
        final KeyMapProfile active = store.getActiveProfile();
        final EditText et = new EditText(context);
        et.setSingleLine(true);
        et.setHint("方案名称");
        et.setText(active == null ? "" : active.name);
        new AlertDialog.Builder(context)
                .setTitle("方案名称")
                .setView(et)
                .setPositiveButton("重命名", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        if (active != null) {
                            String n = et.getText().toString().trim();
                            store.renameProfile(active.id, n.isEmpty() ? active.name : n);
                            store.save();
                        }
                    }
                })
                .setNeutralButton("切换/新建", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        showPlanDialog();
                    }
                })
                .setNegativeButton("取消", null)
                .show();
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
                selected = null;
                reload();
                dialog.dismiss();
            }
        });
        b.setNeutralButton("新建", new DialogInterface.OnClickListener() {
            @Override
            public void onClick(DialogInterface dialog, int which) {
                final EditText et = new EditText(context);
                et.setSingleLine(true);
                et.setHint("方案名称");
                new AlertDialog.Builder(context)
                        .setTitle("新建方案")
                        .setView(et)
                        .setPositiveButton("确定", new DialogInterface.OnClickListener() {
                            @Override
                            public void onClick(DialogInterface dialog, int which) {
                                String n = et.getText().toString().trim();
                                store.createProfile(n.isEmpty() ? "我的方案" : n);
                                store.save();
                                selected = null;
                                reload();
                            }
                        })
                        .setNegativeButton("取消", null)
                        .show();
            }
        });
        b.setNegativeButton("删除当前", new DialogInterface.OnClickListener() {
            @Override
            public void onClick(DialogInterface dialog, int which) {
                KeyMapProfile a = store.getActiveProfile();
                if (a != null) {
                    store.deleteProfile(a.id);
                    store.save();
                    selected = null;
                    reload();
                }
            }
        });
        b.setPositiveButton("关闭", null);
        b.show();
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

    private void mouseButton(byte button, boolean down) {
        if (down) {
            conn.sendMouseButtonDown(button);
        } else {
            conn.sendMouseButtonUp(button);
        }
    }

    private void sendMouseAction(int code, boolean pressed) {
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
            case KeyMapCatalog.WHEEL_BOTH:
                if (pressed) {
                    conn.sendMouseHighResScroll(WHEEL_STEP);
                } else {
                    conn.sendMouseHighResScroll((short) -WHEEL_STEP);
                }
                break;
            default:
                break;
        }
    }

    private int[] effectiveCodes(int[] codes) {
        if (!rightClickMode || codes == null) {
            return codes;
        }
        int[] out = codes.clone();
        for (int i = 0; i < out.length; i++) {
            if (out[i] == KeyMapCatalog.MOUSE_LEFT) {
                out[i] = KeyMapCatalog.MOUSE_RIGHT;
            }
        }
        return out;
    }

    private void sendPressCodes(int[] codes) {
        if (codes == null) {
            return;
        }
        for (int c : codes) {
            if (!KeyMapCatalog.isMouseAction(c)) {
                sendKey(c, true);
            }
        }
        for (int c : codes) {
            if (KeyMapCatalog.isMouseAction(c)) {
                sendMouseAction(c, true);
            }
        }
    }

    private void sendReleaseCodes(int[] codes) {
        if (codes == null) {
            return;
        }
        for (int i = codes.length - 1; i >= 0; i--) {
            int c = codes[i];
            if (KeyMapCatalog.isMouseAction(c)) {
                sendMouseAction(c, false);
            }
        }
        for (int i = codes.length - 1; i >= 0; i--) {
            int c = codes[i];
            if (!KeyMapCatalog.isMouseAction(c)) {
                sendKey(c, false);
            }
        }
    }

    private void quickTap(final int[] codes) {
        if (codes == null || codes.length == 0) {
            return;
        }
        final int[] eff = effectiveCodes(codes);
        sendPressCodes(eff);
        handler.postDelayed(new Runnable() {
            @Override
            public void run() {
                sendReleaseCodes(eff);
            }
        }, 70);
    }

    private void releaseAllHeld() {
        for (Map.Entry<Widget, int[]> en : new ArrayList<>(heldCodes.entrySet())) {
            sendReleaseCodes(en.getValue());
            Widget w = en.getKey();
            if (w.view instanceof KeyMapButtonView) {
                ((KeyMapButtonView) w.view).forceReleaseVisual();
            }
        }
        heldCodes.clear();
        for (Integer code : new ArrayList<>(wheelDirCode.values())) {
            if (code != null) {
                sendReleaseCodes(new int[]{code});
            }
        }
        wheelDirCode.clear();
        rightClickMode = false;
        if (zoomActive) {
            setZoom(false);
        }
        for (Widget w : widgets) {
            if (w.view instanceof KeyMapWheelView) {
                ((KeyMapWheelView) w.view).resetState();
            } else if (w.view instanceof KeyMapMenuView) {
                ((KeyMapMenuView) w.view).cancelInteraction();
            }
        }
        // release any keys held by macros / quick taps roughly (handled by their own timers)
    }

    private final android.os.Handler handler = new android.os.Handler(android.os.Looper.getMainLooper());

    // ------------------------------------------------------------------------------------
    // Runtime widget handlers
    // ------------------------------------------------------------------------------------

    private void handleSimplePressed(Widget w) {
        if (editMode) {
            return;
        }
        KeyMapProfile.Entry e = w.entry;
        if (e.isFunc()) {
            if (e.isFunc(KeyMapProfile.FUNC_HIDE)) {
                allHidden = !allHidden;
                updateVisibility();
            } else if (e.isFunc(KeyMapProfile.FUNC_ZOOM)) {
                zoomActive = true;
                setZoom(true);
            } else if (e.isFunc(KeyMapProfile.FUNC_RIGHTCLICK)) {
                rightClickMode = true;
            } else if (e.isFunc(KeyMapProfile.FUNC_KEYBOARD)) {
                showKeyboardInputDialog();
            } else if (e.isFunc(KeyMapProfile.FUNC_MACRO)) {
                playMacro(e);
            }
            return;
        }
        int[] eff = effectiveCodes(e.codes);
        heldCodes.put(w, eff);
        sendPressCodes(eff);
    }

    private void handleSimpleReleased(Widget w) {
        KeyMapProfile.Entry e = w.entry;
        if (e.isFunc()) {
            if (e.isFunc(KeyMapProfile.FUNC_ZOOM)) {
                zoomActive = false;
                setZoom(false);
            } else if (e.isFunc(KeyMapProfile.FUNC_RIGHTCLICK)) {
                rightClickMode = false;
            }
            return;
        }
        int[] eff = heldCodes.remove(w);
        if (eff != null) {
            sendReleaseCodes(eff);
        }
    }

    private void handleWheelDir(Widget w, int dir) {
        Integer old = wheelDirCode.remove(w);
        if (old != null) {
            sendReleaseCodes(new int[]{old});
        }
        if (dir < 0 || editMode) {
            return;
        }
        int[] codes = w.entry.wheelCodes;
        if (codes == null || codes.length < 4) {
            return;
        }
        int code = codes[clampInt(dir, 0, 3)];
        int[] eff = effectiveCodes(new int[]{code});
        wheelDirCode.put(w, eff[0]);
        sendPressCodes(eff);
    }

    private void handleMenuSlot(Widget w, int index) {
        if (editMode || index < 0 || index >= w.entry.slots.size()) {
            return;
        }
        quickTap(w.entry.slots.get(index).codes);
    }

    private void playMacro(final KeyMapProfile.Entry e) {
        final List<KeyMapProfile.Slot> steps = new ArrayList<>(e.slots);
        for (int i = 0; i < steps.size(); i++) {
            final int[] codes = steps.get(i).codes;
            if (codes == null || codes.length == 0) {
                continue;
            }
            handler.postDelayed(new Runnable() {
                @Override
                public void run() {
                    quickTap(codes);
                }
            }, i * 130L);
        }
    }

    private void setZoom(boolean on) {
        if (streamView == null) {
            return;
        }
        float s = on ? 1.6f : 1f;
        streamView.setScaleX(s);
        streamView.setScaleY(s);
    }

    // ------------------------------------------------------------------------------------
    // 操作轮盘 (full-screen radial wheel) & 收纳盒 (storage box)
    // ------------------------------------------------------------------------------------

    private float toRootX(float rawX) {
        int[] loc = new int[2];
        root.getLocationOnScreen(loc);
        return rawX - loc[0];
    }

    private float toRootY(float rawY) {
        int[] loc = new int[2];
        root.getLocationOnScreen(loc);
        return rawY - loc[1];
    }

    private float[] radialGeometry(KeyMapProfile.Entry e) {
        float scale = e.expandedScale > 0 ? e.expandedScale : 1f;
        float shortSide = Math.min(screenW, screenH);
        float radius = Math.min(shortSide * 0.36f * scale, shortSide * 0.47f);
        float minC = radius + dp(8);
        float cx = clamp(e.x * screenW, minC, Math.max(minC, screenW - minC));
        float cy = clamp(e.y * screenH, minC, Math.max(minC, screenH - minC));
        return new float[]{cx, cy, radius};
    }

    private void showRadialMenu(final Widget w) {
        showRadialMenu(w, false);
    }

    private void showRadialMenu(final Widget w, boolean preview) {
        if (preview && radialMenu != null && radialPreview) {
            float[] geo = radialGeometry(w.entry);
            radialMenu.setGeometry(geo[0], geo[1], geo[2]);
            return;
        }
        dismissListPopup();
        List<KeyMapProfile.Slot> slots = w.entry.slots;
        if (slots == null || slots.size() < 2) {
            return;
        }
        float[] geo = radialGeometry(w.entry);
        KeyMapRadialMenuView menu = new KeyMapRadialMenuView(context, slots, geo[0], geo[1], geo[2]);
        radialPreview = preview;
        if (preview) {
            // Edit-mode preview must never steal touches from the config bar
            menu.setClickable(false);
            menu.setFocusable(false);
        } else {
            menu.setListener(new KeyMapRadialMenuView.Listener() {
                @Override
                public void onSlot(int index) {
                    handleMenuSlot(w, index);
                    dismissRadialMenu();
                }

                @Override
                public void onDismiss() {
                    dismissRadialMenu();
                }
            });
        }
        root.addView(menu, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        radialMenu = menu;
        if (preview) {
            editBar.bringToFront();
            configPanel.bringToFront();
        }
    }

    /** Keep the live edit-mode preview in sync with size changes without re-adding a view. */
    private void refreshRadialPreview(Widget w) {
        if (radialMenu != null && radialPreview && w != null) {
            showRadialMenu(w, true);
        }
    }

    private void dismissRadialMenu() {
        KeyMapRadialMenuView m = radialMenu;
        radialMenu = null;
        radialPreview = false;
        if (m != null && m.getParent() == root) {
            root.removeView(m);
        }
    }

    private void showStorageBox(final Widget w) {
        dismissListPopup();
        final List<KeyMapProfile.Slot> slots = w.entry.slots;
        if (slots == null || slots.isEmpty()) {
            return;
        }
        FrameLayout scrim = new FrameLayout(context);
        scrim.setBackgroundColor(0x22000000);
        scrim.setClickable(true);
        scrim.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                dismissListPopup();
            }
        });
        root.addView(scrim, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));

        // Non-clickable container: taps outside the panel fall through to the scrim.
        FrameLayout box = new FrameLayout(context);
        box.setClickable(false);

        int cellW = dp(56);
        int cellH = dp(42);
        int gap = dp(5);
        int cols = 2;
        int rows = (slots.size() + cols - 1) / cols;
        int panelW = cols * cellW + (cols + 1) * gap;
        int panelH = rows * cellH + (rows + 1) * gap;
        int closeSize = dp(54);

        LinearLayout panel = new LinearLayout(context);
        panel.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(0xB8585858);
        bg.setCornerRadius(dp(10));
        panel.setBackground(bg);
        panel.setPadding(0, 0, 0, 0);
        for (int r = 0; r < rows; r++) {
            LinearLayout row = new LinearLayout(context);
            row.setOrientation(LinearLayout.HORIZONTAL);
            for (int c = 0; c < cols; c++) {
                final int idx = r * cols + c;
                if (idx >= slots.size()) {
                    View placeholder = new View(context);
                    row.addView(placeholder, new LinearLayout.LayoutParams(cellW, cellH));
                    continue;
                }
                final KeyMapProfile.Slot s = slots.get(idx);
                TextView cell = new TextView(context);
                cell.setText(s.label == null || s.label.isEmpty() ? String.valueOf(idx + 1) : s.label);
                cell.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
                cell.setTextColor(TEXT);
                cell.setGravity(Gravity.CENTER);
                cell.setIncludeFontPadding(false);
                cell.setSingleLine(true);
                cell.setEllipsize(android.text.TextUtils.TruncateAt.END);
                GradientDrawable cellBg = new GradientDrawable();
                cellBg.setColor(0xDD7A7A7A);
                cellBg.setCornerRadius(dp(8));
                cell.setBackground(cellBg);
                LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(cellW, cellH);
                clp.leftMargin = c == 0 ? gap : 0;
                clp.rightMargin = c == cols - 1 ? gap : 0;
                clp.topMargin = gap;
                clp.bottomMargin = gap;
                cell.setOnClickListener(new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        if (!editMode) {
                            quickTap(s.codes);
                        }
                        dismissListPopup();
                    }
                });
                row.addView(cell, clp);
            }
            panel.addView(row, new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        }

        TextView close = new TextView(context);
        close.setText("×");
        close.setTextSize(TypedValue.COMPLEX_UNIT_SP, 26);
        close.setTextColor(0xFFFFFFFF);
        close.setGravity(Gravity.CENTER);
        close.setIncludeFontPadding(false);
        GradientDrawable closeBg = new GradientDrawable();
        closeBg.setColor(0xFF3D7BFF);
        closeBg.setShape(GradientDrawable.OVAL);
        close.setBackground(closeBg);
        close.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                dismissListPopup();
            }
        });

        int groupW = closeSize + gap + panelW;
        int groupH = Math.max(closeSize, panelH);
        float widgetCx = w.entry.x * screenW;
        float widgetCy = w.entry.y * screenH;
        int left = clampInt(Math.round(widgetCx - groupW / 2f), dp(6), Math.max(dp(6), screenW - groupW - dp(6)));
        int top = clampInt(Math.round(widgetCy - groupH / 2f), dp(6), Math.max(dp(6), screenH - groupH - dp(6)));
        boolean closeOnLeft = left >= dp(6);
        int closeLeft = closeOnLeft ? left : left + groupW - closeSize;
        int panelLeft = closeOnLeft ? left + closeSize + gap : left;
        int closeTop = top + (groupH - closeSize) / 2;
        int panelTop = top + (groupH - panelH) / 2;

        FrameLayout.LayoutParams cp = new FrameLayout.LayoutParams(closeSize, closeSize);
        cp.leftMargin = closeLeft;
        cp.topMargin = closeTop;
        box.addView(close, cp);

        FrameLayout.LayoutParams pp = new FrameLayout.LayoutParams(panelW, panelH);
        pp.leftMargin = panelLeft;
        pp.topMargin = panelTop;
        box.addView(panel, pp);

        root.addView(box, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        listScrim = scrim;
        listPopup = box;
    }

    private void dismissListPopup() {
        dismissRadialMenu();
        if (listPopup != null) {
            root.removeView(listPopup);
            listPopup = null;
        }
        if (listScrim != null) {
            root.removeView(listScrim);
            listScrim = null;
        }
    }

    // ------------------------------------------------------------------------------------
    // Floating joystick (自由摇杆 左半屏触发)
    // ------------------------------------------------------------------------------------

    private boolean handleRootTouch(MotionEvent event) {
        if (editMode || hiddenFlag || allHidden || panel.isOpen()) {
            return false;
        }
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN: {
                float x = event.getX();
                float y = event.getY();
                if (x > screenW * 0.5f) {
                    return false;
                }
                Widget fw = null;
                for (Widget w : widgets) {
                    if (w.entry.isWheel() && w.entry.floating) {
                        fw = w;
                        break;
                    }
                }
                if (fw == null) {
                    return false;
                }
                floatingWidget = fw;
                floatingPointerId = event.getPointerId(0);
                int size = sizePx(fw);
                floatingMx = clampInt(Math.round(x - size / 2f), 0, Math.max(0, screenW - size));
                floatingMy = clampInt(Math.round(y - size / 2f), 0, Math.max(0, screenH - size));
                FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) fw.view.getLayoutParams();
                lp.leftMargin = floatingMx;
                lp.topMargin = floatingMy;
                fw.view.setLayoutParams(lp);
                fw.view.setVisibility(View.VISIBLE);
                ((KeyMapWheelView) fw.view).floatingStart(x - floatingMx, y - floatingMy);
                return true;
            }
            case MotionEvent.ACTION_MOVE: {
                if (floatingWidget == null) {
                    return false;
                }
                int idx = event.findPointerIndex(floatingPointerId);
                if (idx < 0) {
                    return false;
                }
                float x = event.getX(idx);
                float y = event.getY(idx);
                ((KeyMapWheelView) floatingWidget.view).floatingMove(x - floatingMx, y - floatingMy);
                return true;
            }
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL: {
                if (floatingWidget == null) {
                    return false;
                }
                int idx = event.findPointerIndex(floatingPointerId);
                if (idx >= 0) {
                    float x = event.getX(idx);
                    float y = event.getY(idx);
                    ((KeyMapWheelView) floatingWidget.view).floatingMove(x - floatingMx, y - floatingMy);
                }
                endFloating();
                return true;
            }
            default:
                return false;
        }
    }

    private void endFloating() {
        if (floatingWidget == null) {
            return;
        }
        if (floatingWidget.view instanceof KeyMapWheelView) {
            ((KeyMapWheelView) floatingWidget.view).floatingEnd();
        }
        Widget w = floatingWidget;
        floatingWidget = null;
        floatingPointerId = -1;
        // restore layout to its configured entry position
        applyLayout(w);
        updateVisibility();
    }

    // ------------------------------------------------------------------------------------
    // Keyboard text input function
    // ------------------------------------------------------------------------------------

    private void showKeyboardInputDialog() {
        final EditText et = new EditText(context);
        et.setInputType(InputType.TYPE_CLASS_TEXT);
        et.setHint("输入要发送到电脑的文字");
        new AlertDialog.Builder(context)
                .setTitle("键盘输入")
                .setView(et)
                .setPositiveButton("发送", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        sendText(et.getText().toString());
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void sendText(String s) {
        if (s == null || s.isEmpty()) {
            return;
        }
        long delay = 0;
        for (int i = 0; i < s.length(); i++) {
            char ch = s.charAt(i);
            final boolean shift;
            final int code;
            switch (ch) {
                case ' ':
                    shift = false;
                    code = 0x20;
                    break;
                case '\n':
                    shift = false;
                    code = 0x0D;
                    break;
                case '.':
                    shift = false;
                    code = 0xBE;
                    break;
                case ',':
                    shift = false;
                    code = 0xBC;
                    break;
                case '/':
                    shift = false;
                    code = 0xBF;
                    break;
                case '-':
                    shift = false;
                    code = 0xBD;
                    break;
                case '=':
                    shift = false;
                    code = 0xBB;
                    break;
                case ';':
                    shift = false;
                    code = 0xBA;
                    break;
                case '\'':
                    shift = false;
                    code = 0xDE;
                    break;
                case '[':
                    shift = false;
                    code = 0xDB;
                    break;
                case ']':
                    shift = false;
                    code = 0xDD;
                    break;
                case '\\':
                    shift = false;
                    code = 0xDC;
                    break;
                case '`':
                    shift = false;
                    code = 0xC0;
                    break;
                default:
                    if (ch >= 'a' && ch <= 'z') {
                        shift = false;
                        code = Character.toUpperCase(ch);
                    } else if (ch >= 'A' && ch <= 'Z') {
                        shift = true;
                        code = ch;
                    } else if (ch >= '0' && ch <= '9') {
                        shift = false;
                        code = ch;
                    } else {
                        continue;
                    }
                    break;
            }
            final int vk = code;
            handler.postDelayed(new Runnable() {
                @Override
                public void run() {
                    if (shift) {
                        sendKey(0xA0, true);
                    }
                    sendKey(vk, true);
                    sendKey(vk, false);
                    if (shift) {
                        sendKey(0xA0, false);
                    }
                }
            }, delay);
            delay += 25;
        }
    }

    /** Rounded performance monitor icon button above the gear; highlights while the HUD is on. */
    private class PerfToggleButtonView extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);

        PerfToggleButtonView(Context c) {
            super(c);
            setFocusable(false);
        }

        @Override
        protected void onDraw(Canvas canvas) {
            float w = getWidth(), h = getHeight();
            if (w <= 0 || h <= 0) {
                return;
            }
            boolean active = perfStatsBar != null && perfStatsBar.isUserEnabled();
            float r = Math.min(w, h) * 0.22f;
            RectF bg = new RectF(1, 1, w - 1, h - 1);
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(active ? 0xCC3D7BFF : 0x661E1E24);
            canvas.drawRoundRect(bg, r, r, paint);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(Math.max(1.2f, 1.5f * density));
            paint.setColor(active ? 0xFFFFFFFF : 0x99FFFFFF);
            canvas.drawRoundRect(bg, r, r, paint);

            float[] heights = {0.20f, 0.32f, 0.44f};
            float[] lefts = {0.25f, 0.44f, 0.63f};
            float bw = w * 0.12f;
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(0xFFFFFFFF);
            for (int i = 0; i < heights.length; i++) {
                canvas.drawRoundRect(new RectF(w * lefts[i], h * (0.72f - heights[i]),
                        w * lefts[i] + bw, h * 0.72f), bw * 0.3f, bw * 0.3f, paint);
            }
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(Math.max(1.2f, w * 0.02f));
            canvas.drawLine(w * 0.21f, h * 0.75f, w * 0.79f, h * 0.75f, paint);
        }
    }

    /** Rounded keyboard icon button shown below the gear; highlights while the IME is open. */
    private class KeyboardButtonView extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);

        KeyboardButtonView(Context c) {
            super(c);
            setFocusable(false);
        }

        @Override
        protected void onDraw(Canvas canvas) {
            float w = getWidth(), h = getHeight();
            if (w <= 0 || h <= 0) {
                return;
            }
            boolean active = keyboardCallback != null && keyboardCallback.isShowing();
            float r = Math.min(w, h) * 0.22f;
            RectF bg = new RectF(1, 1, w - 1, h - 1);
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(active ? 0xCC3D7BFF : 0x661E1E24);
            canvas.drawRoundRect(bg, r, r, paint);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(Math.max(1.2f, 1.5f * density));
            paint.setColor(active ? 0xFFFFFFFF : 0x99FFFFFF);
            canvas.drawRoundRect(bg, r, r, paint);

            float kx = w * 0.19f, ky = h * 0.27f, kw = w * 0.62f, kh = h * 0.46f;
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(Math.max(1.4f, w * 0.024f));
            paint.setColor(0xFFFFFFFF);
            canvas.drawRoundRect(new RectF(kx, ky, kx + kw, ky + kh), w * 0.05f, w * 0.05f, paint);

            float dot = Math.max(1.4f, w * 0.022f);
            paint.setStyle(Paint.Style.FILL);
            float[] xs = {0.30f, 0.43f, 0.56f, 0.69f};
            for (float fy : new float[]{0.39f, 0.53f}) {
                for (float fx : xs) {
                    canvas.drawCircle(w * fx, h * fy, dot, paint);
                }
            }
            canvas.drawRoundRect(new RectF(w * 0.39f, h * 0.62f, w * 0.61f, h * 0.65f), 1, 1, paint);
        }
    }
}
