package com.limelight.binding.input.virtualmouse;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.annotation.SuppressLint;
import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.util.DisplayMetrics;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.animation.DecelerateInterpolator;
import android.widget.FrameLayout;

import com.limelight.nvstream.NvConnection;
import com.limelight.nvstream.input.MouseButtonPacket;

/**
 * UU-style floating virtual mouse widget.
 *
 * Collapsed: a small round icon that can be dragged anywhere on screen.
 * Tap the icon to expand into a big mouse graphic with:
 *   - top-left area   = left button
 *   - top-right area  = right button
 *   - wheel pill      = scroll up (top half / up arrow) / scroll down (bottom half / down arrow)
 *   - middle pill     = middle button
 *   - bottom area     = body: tap for left click, press & drag to move the widget itself
 *   - top-right X     = collapse back to the small icon
 *
 * The widget represents a physical mouse (UU style): the remote pointer is
 * anchored at the top-left corner of the big mouse and moves with it. Dragging
 * the widget moves it around the screen; once it is pushed against a screen
 * edge, continued dragging scrolls the streamed picture instead (the picture
 * stays where it was scrolled to, it does not snap back), so the widget "leaves
 * the picture" and the pointer can reach every corner of the remote desktop.
 * Collapsing back to the icon animates the picture back to center. A larger
 * virtual pointer is drawn at the anchor so it stays visible.
 *
 * The collapsed icon position is persisted as a fraction of the screen size.
 */
public class VirtualMouseOverlay {
    private static final String PREFS_NAME = "virtual_mouse";
    private static final String PREF_X = "center_x";
    private static final String PREF_Y = "center_y";

    private static final short WHEEL_STEP = 120;
    private static final long WHEEL_REPEAT_START_MS = 450;
    private static final long WHEEL_REPEAT_INTERVAL_MS = 90;

    // Once the big mouse is pushed against a screen edge, the picture pans at this
    // multiple of the finger speed so reaching the desktop edges still feels fast.
    private static final float PAN_GAIN = 2.0f;

    private final Context context;
    private final NvConnection conn;
    private final FrameLayout parent;
    private final View streamView;
    private final SharedPreferences prefs;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final int touchSlop;

    private final IconView iconView;
    private final PadView padView;
    private final FrameLayout root;

    private final float density;
    private int screenWidth;
    private int screenHeight;
    private final int iconSize;
    private int padWidth;   // includes close-button padding on both axes
    private int padHeight;
    private final View.OnLayoutChangeListener layoutListener;

    private boolean expanded = false;
    private boolean hidden = false;
    private float centerX; // px, icon center in parent coordinates
    private float centerY;

    // Expanded state (UU style):
    //  - widgetLeftX/TopY : the pad's top-left corner on screen (root coordinates)
    //  - panX/panY        : how far the streamed picture is shifted (translation)
    // The remote pointer is anchored at the pad's top-left corner:
    //   pointer = widgetLeft - (pictureLeft + panX)
    // The picture only scrolls while the widget is pushed against a screen edge
    // and stays where it was scrolled to afterwards (no snap-back). Collapsing
    // animates the picture back to center.
    private float widgetLeftX, widgetTopY;
    private float panX, panY;
    private ValueAnimator recenterAnim;
    private int lastSentX = -1, lastSentY = -1;

    /** Notified when the user left-clicks, so the caret detector can watch for a text cursor. */
    public interface ClickCallback {
        void onLeftClick(float streamX, float streamY);
    }
    private ClickCallback clickCallback;

    public void setClickCallback(ClickCallback cb) {
        this.clickCallback = cb;
    }

    private void notifyLeftClick() {
        if (clickCallback != null) {
            clickCallback.onLeftClick(pointerX(), pointerY());
        }
    }

    public VirtualMouseOverlay(Context context, NvConnection conn, FrameLayout parent, View streamView) {
        this.context = context;
        this.conn = conn;
        this.parent = parent;
        this.streamView = streamView;
        this.prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        this.touchSlop = ViewConfiguration.get(context).getScaledTouchSlop();

        DisplayMetrics dm = context.getResources().getDisplayMetrics();
        density = dm.density;
        screenWidth = dm.widthPixels;
        screenHeight = dm.heightPixels;

        iconSize = Math.round(52 * density);
        updatePadSize();

        // Default position: right side, vertically centered
        centerX = prefs.getFloat(PREF_X, 0.86f) * screenWidth;
        centerY = prefs.getFloat(PREF_Y, 0.50f) * screenHeight;

        iconView = new IconView(context);
        padView = new PadView(context);
        padView.setVisibility(View.GONE);

        // Use an intermediate full-screen container (same pattern as the key map
        // overlay) so all coordinates are relative to our own, well-defined bounds.
        root = new FrameLayout(context);
        root.setClickable(false);
        root.addView(iconView, new FrameLayout.LayoutParams(iconSize, iconSize));
        root.addView(padView, new FrameLayout.LayoutParams(padWidth, padHeight));
        parent.addView(root, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));

        positionViews();

        // onCreate() requests landscape, but the rotation completes asynchronously.
        // Until then DisplayMetrics still holds the old (portrait) size, which would
        // put the widget off-screen once the activity rotates. Re-fit to the real
        // container size whenever it is laid out or changes (rotation, PiP, split screen).
        layoutListener = new View.OnLayoutChangeListener() {
            @Override
            public void onLayoutChange(View v, int left, int top, int right, int bottom,
                                       int oldLeft, int oldTop, int oldRight, int oldBottom) {
                applySize(right - left, bottom - top);
            }
        };
        root.addOnLayoutChangeListener(layoutListener);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            // Deliver touches to this overlay at the same low latency as the stream itself
            root.requestUnbufferedDispatch(
                    android.view.InputDevice.SOURCE_CLASS_BUTTON |
                    android.view.InputDevice.SOURCE_CLASS_POINTER);
        }
        root.post(new Runnable() {
            @Override
            public void run() {
                refreshLayout();
            }
        });
    }

    private void updatePadSize() {
        int minDim = Math.min(screenWidth, screenHeight);
        float padS = Math.max(minDim * 0.26f, 72 * density); // pad width without close-button padding
        // Width = close-button padding + visible pad + cursor lane (the pointer sits
        // outside the pad, in its own lane to the left, and never overlaps it).
        padWidth = Math.round(padS * (1.20f + 0.17f));
        padHeight = Math.round(padS * 1.12f + padS * 0.20f);
    }

    /** Anchor (pointer / widget top-left) is at pad-local (inset, inset); pad view spans to the right/bottom of it. */
    private float maxWidgetLeft() {
        return Math.max(0, screenWidth - padWidth + padView.padInset());
    }

    private float maxWidgetTop() {
        return Math.max(0, screenHeight - padHeight + padView.padInset());
    }

    /** Re-fit the widget after the container size changed (e.g. rotation). */
    public void refreshLayout() {
        int w = root.getWidth();
        int h = root.getHeight();
        if (w <= 0 || h <= 0) {
            w = parent.getWidth();
            h = parent.getHeight();
        }
        if (w <= 0 || h <= 0) {
            DisplayMetrics dm = context.getResources().getDisplayMetrics();
            w = dm.widthPixels;
            h = dm.heightPixels;
        }
        applySize(w, h);
    }

    private void applySize(int w, int h) {
        if (w <= 0 || h <= 0) {
            return;
        }
        if (w == screenWidth && h == screenHeight) {
            return;
        }

        // Preserve the widget's relative position when the screen dimensions change
        float fx = screenWidth > 0 ? centerX / screenWidth : 0.86f;
        float fy = screenHeight > 0 ? centerY / screenHeight : 0.50f;
        float wfx = screenWidth > 0 ? widgetLeftX / screenWidth : 0f;
        float wfy = screenHeight > 0 ? widgetTopY / screenHeight : 0f;

        screenWidth = w;
        screenHeight = h;
        updatePadSize();

        centerX = fx * w;
        centerY = fy * h;
        widgetLeftX = wfx * w;
        widgetTopY = wfy * h;

        FrameLayout.LayoutParams ip = (FrameLayout.LayoutParams) iconView.getLayoutParams();
        ip.width = iconSize;
        ip.height = iconSize;
        iconView.setLayoutParams(ip);

        FrameLayout.LayoutParams pp = (FrameLayout.LayoutParams) padView.getLayoutParams();
        pp.width = padWidth;
        pp.height = padHeight;
        padView.setLayoutParams(pp);

        if (expanded) {
            cancelRecenter();
            widgetLeftX = clamp(widgetLeftX, 0, maxWidgetLeft());
            widgetTopY = clamp(widgetTopY, 0, maxWidgetTop());
            panX = panY = 0;
            applyPan();
        }

        positionViews();

        // Keep visibility consistent with the current hidden/expanded state
        if (hidden) {
            iconView.setVisibility(View.GONE);
            padView.setVisibility(View.GONE);
        } else {
            iconView.setVisibility(expanded ? View.GONE : View.VISIBLE);
            padView.setVisibility(expanded ? View.VISIBLE : View.GONE);
            if (expanded) {
                sendCursor(true);
            }
        }
    }

    public void hide() {
        hidden = true;
        iconView.setVisibility(View.GONE);
        padView.setVisibility(View.GONE);
    }

    public void show() {
        hidden = false;
        iconView.setVisibility(expanded ? View.GONE : View.VISIBLE);
        padView.setVisibility(expanded ? View.VISIBLE : View.GONE);
    }

    public void destroy() {
        handler.removeCallbacksAndMessages(null);
        padView.releaseAllButtons();
        cancelRecenter();
        root.removeOnLayoutChangeListener(layoutListener);
        parent.removeView(root);
        // Make sure the picture is not left panned if we are torn down mid-drag
        panX = panY = 0;
        applyPan();
    }

    private void savePosition() {
        prefs.edit()
                .putFloat(PREF_X, centerX / screenWidth)
                .putFloat(PREF_Y, centerY / screenHeight)
                .apply();
    }

    // ------------------------------------------------------------------------------------
    // Stream geometry helpers
    // ------------------------------------------------------------------------------------

    private float svWidth() {
        if (streamView != null && streamView.getWidth() > 0) {
            return streamView.getWidth();
        }
        return screenWidth;
    }

    private float svHeight() {
        if (streamView != null && streamView.getHeight() > 0) {
            return streamView.getHeight();
        }
        return screenHeight;
    }

    private float svLeft() {
        return streamView != null ? streamView.getLeft() : 0;
    }

    private float svTop() {
        return streamView != null ? streamView.getTop() : 0;
    }

    private void applyPan() {
        if (streamView != null) {
            streamView.setTranslationX(panX);
            streamView.setTranslationY(panY);
        }
    }

    /** Remote pointer X in stream coordinates: the pad's top-left corner. */
    private float pointerX() {
        return clamp(widgetLeftX - svLeft() - panX, 0, svWidth());
    }

    /** Remote pointer Y in stream coordinates: the pad's top-left corner. */
    private float pointerY() {
        return clamp(widgetTopY - svTop() - panY, 0, svHeight());
    }

    private void cancelRecenter() {
        if (recenterAnim != null) {
            recenterAnim.cancel();
            recenterAnim = null;
        }
    }

    /** Send the absolute pointer position (the pad's top-left corner) to the host. */
    private void sendCursor(boolean force) {
        if (!expanded) {
            return;
        }
        int w = Math.round(svWidth());
        int h = Math.round(svHeight());
        if (w <= 0 || h <= 0) {
            return;
        }
        int x = clamp(Math.round(pointerX()), 0, w);
        int y = clamp(Math.round(pointerY()), 0, h);
        if (!force && x == lastSentX && y == lastSentY) {
            return;
        }
        lastSentX = x;
        lastSentY = y;
        conn.sendMousePosition((short) x, (short) y, (short) w, (short) h);
    }

    /**
     * Move the widget by a finger delta (incremental, so reversing direction is
     * always 1:1 and never jumps). Movement that cannot move the widget any further
     * because it is already against a screen edge scrolls the picture instead, at
     * {@link #PAN_GAIN} times the finger speed so pushing into the edge stays snappy
     * and the remote pointer keeps up with the hand.
     */
    private void dragWidgetBy(float dx, float dy) {
        float maxL = maxWidgetLeft();
        float maxT = maxWidgetTop();

        float wantX = widgetLeftX + dx;
        float wx = clamp(wantX, 0, maxL);
        float overX = wantX - wx;          // finger travel that hit the screen edge

        float wantY = widgetTopY + dy;
        float wy = clamp(wantY, 0, maxT);
        float overY = wantY - wy;

        widgetLeftX = wx;
        widgetTopY = wy;

        // Picture scrolls opposite to the leftover finger travel; keep the pointer
        // (widget top-left in stream coordinates) inside the remote desktop.
        float minPanX = wx - svLeft() - svWidth();
        float maxPanX = wx - svLeft();
        float minPanY = wy - svTop() - svHeight();
        float maxPanY = wy - svTop();

        panX = clamp(panX - overX * PAN_GAIN,
                Math.min(minPanX, maxPanX), Math.max(minPanX, maxPanX));
        panY = clamp(panY - overY * PAN_GAIN,
                Math.min(minPanY, maxPanY), Math.max(minPanY, maxPanY));

        applyPan();
        positionViews();
        sendCursor(false);
    }

    private void positionViews() {
        centerX = clamp(centerX, 0, screenWidth);
        centerY = clamp(centerY, 0, screenHeight);

        FrameLayout.LayoutParams ip = (FrameLayout.LayoutParams) iconView.getLayoutParams();
        int iw = iconSize;
        applyMargins(iconView,
                clamp(Math.round(centerX - iw / 2f), 0, Math.max(0, screenWidth - iw)),
                clamp(Math.round(centerY - iw / 2f), 0, Math.max(0, screenHeight - iw)));

        float inset = padView.padInset();
        float ax, ay;
        if (expanded) {
            ax = widgetLeftX;
            ay = widgetTopY;
        } else {
            ax = centerX - padWidth / 2f + inset;
            ay = centerY - padHeight / 2f + inset;
        }
        applyMargins(padView,
                clamp(Math.round(ax - inset), 0, Math.max(0, screenWidth - padWidth)),
                clamp(Math.round(ay - inset), 0, Math.max(0, screenHeight - padHeight)));
    }

    /** Only touch LayoutParams when something actually moved, to avoid layout churn while dragging. */
    private void applyMargins(View v, int left, int top) {
        FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) v.getLayoutParams();
        if (lp.leftMargin != left || lp.topMargin != top) {
            lp.leftMargin = left;
            lp.topMargin = top;
            v.setLayoutParams(lp);
        }
    }

    private void expand() {
        cancelRecenter();
        expanded = true;
        iconView.setVisibility(View.GONE);
        padView.setVisibility(View.VISIBLE);
        padView.resetState();

        // The big mouse appears centered where the small icon was. The anchor (pointer)
        // is the top-left of the whole footprint: cursor lane + pad.
        float inset = padView.padInset();
        widgetLeftX = clamp(centerX - (padWidth - inset) / 2f, 0, maxWidgetLeft());
        widgetTopY = clamp(centerY - (padHeight - inset) / 2f, 0, maxWidgetTop());
        panX = panY = 0;
        applyPan();
        positionViews();
        sendCursor(true);
    }

    private void collapse() {
        padView.releaseAllButtons();
        padView.resetState();
        float px = pointerX(), py = pointerY();
        expanded = false;

        // Park the small icon on the pointer's spot in the re-centered picture
        float ix = svLeft() + px;
        float iy = svTop() + py;
        centerX = clamp(ix, iconSize / 2f, Math.max(iconSize / 2f, screenWidth - iconSize / 2f));
        centerY = clamp(iy, iconSize / 2f, Math.max(iconSize / 2f, screenHeight - iconSize / 2f));

        padView.setVisibility(View.GONE);
        iconView.setVisibility(View.VISIBLE);
        positionViews();
        savePosition();
        lastSentX = lastSentY = -1;

        // Slide the picture back to center (UU animates this too)
        cancelRecenter();
        if (panX != 0f || panY != 0f) {
            final float fromX = panX, fromY = panY;
            ValueAnimator anim = ValueAnimator.ofFloat(0f, 1f);
            anim.setDuration(240);
            anim.setInterpolator(new DecelerateInterpolator());
            anim.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
                @Override
                public void onAnimationUpdate(ValueAnimator a) {
                    float f = (Float) a.getAnimatedValue();
                    panX = fromX * (1f - f);
                    panY = fromY * (1f - f);
                    applyPan();
                }
            });
            anim.addListener(new AnimatorListenerAdapter() {
                @Override
                public void onAnimationEnd(Animator a) {
                    panX = panY = 0f;
                    applyPan();
                    recenterAnim = null;
                }
            });
            recenterAnim = anim;
            anim.start();
        }
    }

    private static int clamp(int v, int min, int max) {
        return Math.max(min, Math.min(max, v));
    }

    private static float clamp(float v, float min, float max) {
        return Math.max(min, Math.min(max, v));
    }

    private void sendWheel(boolean up) {
        conn.sendMouseHighResScroll((short) (up ? WHEEL_STEP : -WHEEL_STEP));
    }

    // ------------------------------------------------------------------------------------
    // Collapsed icon
    // ------------------------------------------------------------------------------------

    private class IconView extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private float downRawX, downRawY;
        private int startLeft, startTop;
        private boolean dragging;

        IconView(Context context) {
            super(context);
            setClickable(true);
        }

        @Override
        protected void onDraw(Canvas canvas) {
            float w = getWidth(), h = getHeight();
            float cx = w / 2f, cy = h / 2f;
            float r = Math.min(w, h) / 2f;

            // Light outline so the icon stays visible on dark backgrounds too
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(0x88FFFFFF);
            canvas.drawCircle(cx, cy, r, paint);

            // Dark translucent disc
            paint.setColor(0xCC2B2B2B);
            canvas.drawCircle(cx, cy, r * 0.90f, paint);

            // White mouse body
            float bw = r * 0.80f, bh = r * 1.06f;
            float left = cx - bw / 2f, top = cy - bh / 2f;
            paint.setColor(0xFFFFFFFF);
            canvas.drawRoundRect(new RectF(left, top, left + bw, top + bh), bw * 0.46f, bw * 0.46f, paint);

            // Wheel slot
            float sw = bw * 0.15f, sh = bh * 0.30f;
            paint.setColor(0xCC2B2B2B);
            canvas.drawRoundRect(new RectF(cx - sw / 2f, top, cx + sw / 2f, top + sh), sw * 0.5f, sw * 0.5f, paint);
        }

        @SuppressLint("ClickableViewAccessibility")
        @Override
        public boolean onTouchEvent(MotionEvent event) {
            if (hidden) {
                return false;
            }
            switch (event.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    requestUnbufferedDispatch(event);
                    downRawX = event.getRawX();
                    downRawY = event.getRawY();
                    startLeft = ((FrameLayout.LayoutParams) iconView.getLayoutParams()).leftMargin;
                    startTop = ((FrameLayout.LayoutParams) iconView.getLayoutParams()).topMargin;
                    dragging = false;
                    return true;
                case MotionEvent.ACTION_MOVE: {
                    float dx = event.getRawX() - downRawX;
                    float dy = event.getRawY() - downRawY;
                    if (!dragging && Math.hypot(dx, dy) > touchSlop) {
                        dragging = true;
                    }
                    if (dragging) {
                        centerX = startLeft + iconSize / 2f + dx;
                        centerY = startTop + iconSize / 2f + dy;
                        positionViews();
                    }
                    return true;
                }
                case MotionEvent.ACTION_UP:
                    if (dragging) {
                        savePosition();
                    } else {
                        expand();
                    }
                    dragging = false;
                    return true;
                case MotionEvent.ACTION_CANCEL:
                    if (dragging) {
                        savePosition();
                    }
                    dragging = false;
                    return true;
                default:
                    return false;
            }
        }
    }

    // ------------------------------------------------------------------------------------
    // Expanded big mouse
    // ------------------------------------------------------------------------------------

    private static final int REGION_NONE = 0;
    private static final int REGION_LEFT = 1;
    private static final int REGION_RIGHT = 2;
    private static final int REGION_MIDDLE = 3;
    private static final int REGION_WHEEL_UP = 4;
    private static final int REGION_WHEEL_DOWN = 5;
    private static final int REGION_BODY = 6;
    private static final int REGION_CLOSE = 7;
    private static final int REGION_DRAG = 8;      // transparent padding ring: drag widget

    private static final int MODE_NONE = 0;
    private static final int MODE_BUTTON = 1;
    private static final int MODE_WHEEL = 2;
    private static final int MODE_WIDGET_DRAG = 3;
    private static final int MODE_BODY = 4;   // finger on body: tap = left click, drag = move widget

    private class PadView extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path clipPath = new Path();
        private final Path arrowPath = new Path();

        // Pad geometry (pad-local coordinates, origin at visible pad top-left)
        private float S;      // visible pad width
        private float H;      // visible pad height
        private float xp;     // padding around pad inside the view
        private float outX;   // cursor lane: width reserved left of the pad for the virtual pointer
        private float radius;
        private float stroke;
        private float midY;
        private float vLineX;
        private final RectF wheelBox = new RectF();
        private final RectF middleBox = new RectF();
        private float closeR;

        private int pressedRegion = REGION_NONE;
        private int mode = MODE_NONE;
        private float downLocalX, downLocalY;
        private float downRawX, downRawY;
        private float lastRawX, lastRawY;
        private boolean widgetDragging;

        private final Runnable wheelRepeat = new Runnable() {
            @Override
            public void run() {
                if (mode == MODE_WHEEL && pressedRegion == REGION_WHEEL_UP) {
                    sendWheel(true);
                    handler.postDelayed(this, WHEEL_REPEAT_INTERVAL_MS);
                } else if (mode == MODE_WHEEL && pressedRegion == REGION_WHEEL_DOWN) {
                    sendWheel(false);
                    handler.postDelayed(this, WHEEL_REPEAT_INTERVAL_MS);
                }
            }
        };

        private void beginWidgetDrag() {
            lastRawX = downRawX;
            lastRawY = downRawY;
        }

        PadView(Context context) {
            super(context);
            setClickable(true);
            setFocusable(false);
        }

        @Override
        protected void onSizeChanged(int w, int h, int oldw, int oldh) {
            super.onSizeChanged(w, h, oldw, oldh);
            // Force geometry recomputation for the new view size
            S = 0;
        }

        private void ensureGeometry() {
            if (S > 0) {
                return;
            }
            // view width = cursor lane (0.28*S) + pad padding + visible pad (1.20*S in total for the pad part)
            S = getWidth() / 1.37f;
            outX = S * 0.17f;
            xp = S * 0.10f;
            H = S * 1.12f;
            radius = S * 0.24f;
            stroke = Math.max(2f, S * 0.012f);
            midY = H * 0.585f;
            vLineX = S * 0.485f;
            wheelBox.set(S * 0.355f, H * 0.100f, S * 0.620f, H * 0.378f);
            middleBox.set(S * 0.390f, H * 0.455f, S * 0.620f, H * 0.630f);
            closeR = S * 0.085f;
        }

        /** Padding between the view edge and the visible pad rect (the close button sits in it). */
        float padInset() {
            if (getWidth() > 0) {
                ensureGeometry();
                return xp;
            }
            // Pad view width is 1.48 * S and xp is 0.10 * S
            return padWidth / 13.7f;
        }

        void resetState() {
            handler.removeCallbacks(wheelRepeat);
            mode = MODE_NONE;
            pressedRegion = REGION_NONE;
            widgetDragging = false;
            invalidate();
        }

        void releaseAllButtons() {
            handler.removeCallbacks(wheelRepeat);
            if (mode == MODE_BUTTON) {
                if (pressedRegion == REGION_LEFT) {
                    conn.sendMouseButtonUp(MouseButtonPacket.BUTTON_LEFT);
                } else if (pressedRegion == REGION_RIGHT) {
                    conn.sendMouseButtonUp(MouseButtonPacket.BUTTON_RIGHT);
                } else if (pressedRegion == REGION_MIDDLE) {
                    conn.sendMouseButtonUp(MouseButtonPacket.BUTTON_MIDDLE);
                }
            }
            mode = MODE_NONE;
            pressedRegion = REGION_NONE;
            invalidate();
        }

        private int regionAt(float vx, float vy) {
            // vx, vy are view-local coordinates; the visible pad starts right of the cursor lane
            float lx = vx - (xp + outX);
            float ly = vy - xp;

            float cdx = lx - S, cdy = ly;
            if (Math.hypot(cdx, cdy) <= closeR * 1.35f) {
                return REGION_CLOSE;
            }
            if (lx < 0 || lx > S || ly < 0 || ly > H) {
                // Transparent padding around the pad also drags the whole widget
                return REGION_DRAG;
            }
            if (wheelBox.contains(lx, ly)) {
                return ly < wheelBox.centerY() ? REGION_WHEEL_UP : REGION_WHEEL_DOWN;
            }
            if (middleBox.contains(lx, ly)) {
                return REGION_MIDDLE;
            }
            if (ly > midY) {
                return REGION_BODY;
            }
            return lx < vLineX ? REGION_LEFT : REGION_RIGHT;
        }

        @Override
        protected void onDraw(Canvas canvas) {
            if (getWidth() == 0) {
                return;
            }
            ensureGeometry();
            float padLeft = xp + outX, padTop = xp;

            // Save and translate so pad's top-left is (0, 0) in canvas coordinates
            canvas.save();
            canvas.translate(padLeft, padTop);

            // Pad background
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(0xFFE8E8F7);
            RectF padRect = new RectF(0, 0, S, H);
            canvas.drawRoundRect(padRect, radius, radius, paint);

            // Pressed region highlight (clipped to pad)
            if (pressedRegion != REGION_NONE && pressedRegion != REGION_CLOSE
                    && pressedRegion != REGION_DRAG && mode != MODE_NONE) {
                paint.setColor(0xFFD2D2EA);
                RectF hr = null;
                switch (pressedRegion) {
                    case REGION_LEFT:
                        hr = new RectF(0, 0, vLineX, midY);
                        break;
                    case REGION_RIGHT:
                        hr = new RectF(vLineX, 0, S, midY);
                        break;
                    case REGION_MIDDLE:
                        hr = new RectF(middleBox);
                        break;
                    case REGION_WHEEL_UP:
                        hr = new RectF(wheelBox.left, wheelBox.top, wheelBox.right, wheelBox.centerY());
                        break;
                    case REGION_WHEEL_DOWN:
                        hr = new RectF(wheelBox.left, wheelBox.centerY(), wheelBox.right, wheelBox.bottom);
                        break;
                    case REGION_BODY:
                        hr = new RectF(0, midY, S, H);
                        break;
                }
                if (hr != null) {
                    clipPath.reset();
                    clipPath.addRoundRect(padRect, radius, radius, Path.Direction.CW);
                    canvas.save();
                    canvas.clipPath(clipPath);
                    canvas.drawRect(hr, paint);
                    canvas.restore();
                }
            }

            // Divider lines
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(stroke);
            paint.setColor(0xFF8C8C8C);
            paint.setStrokeCap(Paint.Cap.ROUND);
            // horizontal mid divider
            canvas.drawLine(0, midY, S, midY, paint);
            // vertical divider above the wheel
            canvas.drawLine(vLineX, 0, vLineX, wheelBox.top, paint);
            // vertical divider between wheel and middle button
            canvas.drawLine(vLineX, wheelBox.bottom, vLineX, middleBox.top, paint);

            // Wheel pill (fill first so the dividers under it are hidden, like the real mouse graphic)
            int pillFill = (pressedRegion == REGION_WHEEL_UP || pressedRegion == REGION_WHEEL_DOWN) && mode != MODE_NONE
                    ? 0xFFD2D2EA : 0xFFE8E8F7;
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(pillFill);
            canvas.drawRoundRect(wheelBox, S * 0.05f, S * 0.05f, paint);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(stroke);
            paint.setColor(0xFF8C8C8C);
            canvas.drawRoundRect(wheelBox, S * 0.05f, S * 0.05f, paint);

            // Arrow glyphs inside the wheel pill
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(0xFF8C8C8C);
            float cx = vLineX;
            float aw = S * 0.042f, ah = S * 0.040f;
            // up arrow
            float uy = wheelBox.top + (wheelBox.height() * 0.27f);
            Path up = new Path();
            up.moveTo(cx, uy - ah);
            up.lineTo(cx + aw, uy + ah * 0.55f);
            up.lineTo(cx - aw, uy + ah * 0.55f);
            up.close();
            canvas.drawPath(up, paint);
            // down arrow
            float dy = wheelBox.top + (wheelBox.height() * 0.73f);
            Path down = new Path();
            down.moveTo(cx, dy + ah);
            down.lineTo(cx + aw, dy - ah * 0.55f);
            down.lineTo(cx - aw, dy - ah * 0.55f);
            down.close();
            canvas.drawPath(down, paint);

            // Middle button box + glyph
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(pressedRegion == REGION_MIDDLE && mode != MODE_NONE ? 0xFFD2D2EA : 0xFFE8E8F7);
            canvas.drawRoundRect(middleBox, S * 0.055f, S * 0.055f, paint);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(stroke);
            paint.setColor(0xFF8C8C8C);
            canvas.drawRoundRect(middleBox, S * 0.055f, S * 0.055f, paint);
            paint.setStrokeCap(Paint.Cap.ROUND);
            float gl = middleBox.left + middleBox.width() * 0.24f;
            float gr = middleBox.right - middleBox.width() * 0.24f;
            canvas.drawLine(gl, middleBox.top + middleBox.height() * 0.40f, gr, middleBox.top + middleBox.height() * 0.40f, paint);
            canvas.drawLine(gl, middleBox.top + middleBox.height() * 0.62f, gr, middleBox.top + middleBox.height() * 0.62f, paint);

            // Pad border (redraw on top so it looks crisp)
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(stroke);
            paint.setColor(0xFF8C8C8C);
            canvas.drawRoundRect(padRect, radius, radius, paint);

            canvas.restore();

            // Close (X) button at top-right corner of the pad, drawn in view coordinates
            float ccx = padLeft + S, ccy = padTop;
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(pressedRegion == REGION_CLOSE ? 0xCC555555 : 0xAA3A3A3A);
            canvas.drawCircle(ccx, ccy, closeR, paint);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(Math.max(2f, closeR * 0.22f));
            paint.setColor(0xFFFFFFFF);
            paint.setStrokeCap(Paint.Cap.ROUND);
            float k = closeR * 0.42f;
            canvas.drawLine(ccx - k, ccy - k, ccx + k, ccy + k, paint);
            canvas.drawLine(ccx + k, ccy - k, ccx - k, ccy + k, paint);

            // Enlarged virtual pointer in its own lane left of the pad (never overlaps it).
            // Its tip sits on the widget anchor, i.e. the exact remote pointer position.
            drawVirtualPointer(canvas, xp, xp);
        }

        private void drawVirtualPointer(Canvas canvas, float tipX, float tipY) {
            // Classic arrow cursor, designed in a 12 x 19 box with the tip at (0, 0).
            float h = S * 0.21f;      // pointer height
            float u = h / 19f;

            arrowPath.reset();
            arrowPath.moveTo(tipX, tipY);
            arrowPath.lineTo(tipX, tipY + 16.5f * u);
            arrowPath.lineTo(tipX + 4.4f * u, tipY + 12.8f * u);
            arrowPath.lineTo(tipX + 7.2f * u, tipY + 19f * u);
            arrowPath.lineTo(tipX + 9.9f * u, tipY + 17.7f * u);
            arrowPath.lineTo(tipX + 7.1f * u, tipY + 11.6f * u);
            arrowPath.lineTo(tipX + 12f * u, tipY + 11.6f * u);
            arrowPath.close();

            // Soft drop shadow so the cursor stays readable on bright and dark content
            canvas.save();
            canvas.translate(h * 0.025f, h * 0.035f);
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(0x4D000000);
            canvas.drawPath(arrowPath, paint);
            canvas.restore();

            // White fill + clean dark outline with rounded joins (modern cursor look)
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(0xFFFFFFFF);
            canvas.drawPath(arrowPath, paint);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(Math.max(2.5f, h * 0.060f));
            paint.setStrokeJoin(Paint.Join.ROUND);
            paint.setStrokeCap(Paint.Cap.ROUND);
            paint.setColor(0xFF1A1A1A);
            canvas.drawPath(arrowPath, paint);
        }

        private void sendScrollOnce(int region) {
            sendWheel(region == REGION_WHEEL_UP);
        }

        @SuppressLint("ClickableViewAccessibility")
        @Override
        public boolean onTouchEvent(MotionEvent event) {
            if (hidden || getWidth() == 0) {
                return false;
            }
            ensureGeometry();

            switch (event.getActionMasked()) {
                case MotionEvent.ACTION_DOWN: {
                    requestUnbufferedDispatch(event);
                    downRawX = event.getRawX();
                    downRawY = event.getRawY();
                    downLocalX = event.getX();
                    downLocalY = event.getY();
                    widgetDragging = false;
                    int region = regionAt(downLocalX, downLocalY);
                    if (region == REGION_NONE) {
                        return false;
                    }
                    pressedRegion = region;
                    switch (region) {
                        case REGION_CLOSE:
                            mode = MODE_NONE;
                            break;
                        case REGION_LEFT:
                            mode = MODE_BUTTON;
                            conn.sendMouseButtonDown(MouseButtonPacket.BUTTON_LEFT);
                            break;
                        case REGION_RIGHT:
                            mode = MODE_BUTTON;
                            conn.sendMouseButtonDown(MouseButtonPacket.BUTTON_RIGHT);
                            break;
                        case REGION_MIDDLE:
                            mode = MODE_BUTTON;
                            conn.sendMouseButtonDown(MouseButtonPacket.BUTTON_MIDDLE);
                            break;
                        case REGION_WHEEL_UP:
                        case REGION_WHEEL_DOWN:
                            mode = MODE_WHEEL;
                            sendScrollOnce(region);
                            handler.postDelayed(wheelRepeat, WHEEL_REPEAT_START_MS);
                            break;
                        case REGION_BODY:
                            // Tap = left click, drag = move the widget (decided on move)
                            mode = MODE_BODY;
                            beginWidgetDrag();
                            break;
                        case REGION_DRAG:
                            mode = MODE_WIDGET_DRAG;
                            beginWidgetDrag();
                            break;
                    }
                    invalidate();
                    return true;
                }
                case MotionEvent.ACTION_MOVE: {
                    if (mode == MODE_BODY && !widgetDragging) {
                        float dx = event.getRawX() - downRawX;
                        float dy = event.getRawY() - downRawY;
                        if (Math.hypot(dx, dy) > touchSlop) {
                            widgetDragging = true;
                            mode = MODE_WIDGET_DRAG;
                        }
                    }
                    if (mode == MODE_WIDGET_DRAG) {
                        // UU behavior: the widget follows the finger inside the screen.
                        // Once it is pushed against a screen edge, further finger movement
                        // scrolls the picture instead (faster than the finger, so the edge
                        // does not feel sluggish), so the pointer (the widget's top-left
                        // corner) keeps travelling over the remote desktop. The picture stays
                        // where it was scrolled to (no snap-back) until collapsed.
                        float nx = event.getRawX();
                        float ny = event.getRawY();
                        dragWidgetBy(nx - lastRawX, ny - lastRawY);
                        lastRawX = nx;
                        lastRawY = ny;
                    }
                    return true;
                }
                case MotionEvent.ACTION_UP: {
                    handler.removeCallbacks(wheelRepeat);
                    if (pressedRegion == REGION_CLOSE) {
                        pressedRegion = REGION_NONE;
                        mode = MODE_NONE;
                        invalidate();
                        collapse();
                        return true;
                    }
                    if (mode == MODE_BUTTON) {
                        sendButtonUp(pressedRegion);
                    } else if (mode == MODE_BODY) {
                        // Quick tap on the body = left click
                        conn.sendMouseButtonDown(MouseButtonPacket.BUTTON_LEFT);
                        handler.postDelayed(new Runnable() {
                            @Override
                            public void run() {
                                conn.sendMouseButtonUp(MouseButtonPacket.BUTTON_LEFT);
                                notifyLeftClick();
                            }
                        }, 60);
                    }
                    pressedRegion = REGION_NONE;
                    mode = MODE_NONE;
                    widgetDragging = false;
                    invalidate();
                    return true;
                }
                case MotionEvent.ACTION_CANCEL: {
                    releaseAllButtons();
                    widgetDragging = false;
                    return true;
                }
                default:
                    return false;
            }
        }

        private void sendButtonUp(int region) {
            switch (region) {
                case REGION_LEFT:
                    conn.sendMouseButtonUp(MouseButtonPacket.BUTTON_LEFT);
                    notifyLeftClick();
                    break;
                case REGION_RIGHT:
                    conn.sendMouseButtonUp(MouseButtonPacket.BUTTON_RIGHT);
                    break;
                case REGION_MIDDLE:
                    conn.sendMouseButtonUp(MouseButtonPacket.BUTTON_MIDDLE);
                    break;
            }
        }
    }
}
