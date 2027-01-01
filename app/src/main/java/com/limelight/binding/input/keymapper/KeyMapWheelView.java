package com.limelight.binding.input.keymapper;

import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.DashPathEffect;
import android.graphics.Paint;
import android.view.MotionEvent;
import android.view.View;

/**
 * On-screen direction wheel ("轮盘"): translucent circle with 4 mapped direction keys
 * (default W/S/A/D) and a draggable knob. Dragging the knob toward a direction presses
 * the mapped key until the direction changes or the finger is lifted.
 */
public class KeyMapWheelView extends View {
    public interface Listener {
        /** dir: 0=up 1=down 2=left 3=right, -1 = released. */
        void onDirChanged(KeyMapWheelView v, int dir);
        void onEditTap(KeyMapWheelView v);
        void onMoveStep(KeyMapWheelView v, float dx, float dy);
    }

    private final float density;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private KeyMapProfile.Entry entry;
    private Listener listener;
    private boolean editMode = false;
    private boolean selected = false;
    private boolean pressed = false;

    private int activeDir = -1;
    private float knobDx, knobDy;

    private float downRawX, downRawY, prevRawX, prevRawY;
    private boolean dragged;
    private boolean tracking = false;
    private float downX, downY;

    public KeyMapWheelView(Context context, KeyMapProfile.Entry entry) {
        super(context);
        this.density = context.getResources().getDisplayMetrics().density;
        this.entry = entry;
        setClickable(true);
        setFocusable(false);
    }

    public KeyMapProfile.Entry getEntry() {
        return entry;
    }

    public void setListener(Listener l) {
        this.listener = l;
    }

    public void setEditMode(boolean editMode) {
        this.editMode = editMode;
        this.selected = false;
        resetState();
    }

    public void setSelectedState(boolean selected) {
        this.selected = selected;
        invalidate();
    }

    public int sizePx() {
        return Math.max(1, Math.round(entry.sizeDp * density));
    }

    public int getActiveDir() {
        return activeDir;
    }

    public void resetState() {
        if (activeDir != -1 && listener != null) {
            int old = activeDir;
            activeDir = -1;
            listener.onDirChanged(this, -1);
        }
        activeDir = -1;
        knobDx = knobDy = 0;
        pressed = false;
        tracking = false;
        invalidate();
    }

    private float radius() {
        return Math.min(getWidth(), getHeight()) / 2f;
    }

    /** Floating joystick mode: begin tracking at a view-local point. */
    public void floatingStart(float localX, float localY) {
        pressed = true;
        updateFromLocal(localX, localY);
    }

    public void floatingMove(float localX, float localY) {
        if (pressed) {
            updateFromLocal(localX, localY);
        }
    }

    public void floatingEnd() {
        if (activeDir != -1 && listener != null) {
            activeDir = -1;
            listener.onDirChanged(this, -1);
        }
        activeDir = -1;
        knobDx = knobDy = 0;
        pressed = false;
        invalidate();
    }

    /** Update the knob from view-local touch coordinates; returns new active direction. */
    private int updateFromLocal(float lx, float ly) {
        float r = radius();
        float dx = lx - getWidth() / 2f;
        float dy = ly - getHeight() / 2f;
        float maxKnob = r * 0.42f;
        float dist = (float) Math.hypot(dx, dy);
        if (dist > maxKnob) {
            dx = dx * maxKnob / dist;
            dy = dy * maxKnob / dist;
        }
        knobDx = dx;
        knobDy = dy;
        int dir;
        if (dist < r * 0.20f) {
            dir = -1;
        } else if (Math.abs(dx) > Math.abs(dy)) {
            dir = dx > 0 ? 3 : 2;
        } else {
            dir = dy > 0 ? 1 : 0;
        }
        if (dir != activeDir) {
            activeDir = dir;
            if (listener != null) {
                listener.onDirChanged(this, dir);
            }
        }
        invalidate();
        return dir;
    }

    @Override
    protected void onDraw(Canvas canvas) {
        if (entry == null) {
            return;
        }
        float w = getWidth(), h = getHeight();
        if (w <= 0 || h <= 0) {
            return;
        }
        float cx = w / 2f, cy = h / 2f;
        float r = Math.min(w, h) / 2f - 1.5f * density;
        float alpha = Math.max(0.15f, Math.min(1f, entry.alpha));

        // Body
        paint.setStyle(Paint.Style.FILL);
        paint.setColor((((int) (Math.min(1f, alpha * 0.62f) * 255)) << 24) | 0x101016);
        canvas.drawCircle(cx, cy, r, paint);

        // Outer ring (blue like the reference UI)
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(2f * density);
        paint.setColor(0xFF3D7BFF);
        paint.setAlpha((int) (Math.min(1f, Math.max(alpha, 0.5f)) * 220));
        canvas.drawCircle(cx, cy, r, paint);
        paint.setAlpha(255);

        // Direction labels
        int[] codes = entry.wheelCodes;
        if (codes != null && codes.length == 4) {
            float lr = r * 0.64f;
            float[] px = {cx, cx, cx - lr, cx + lr};
            float[] py = {cy - lr, cy + lr, cy, cy};
            paint.setTextAlign(Paint.Align.CENTER);
            paint.setStyle(Paint.Style.FILL);
            for (int i = 0; i < 4; i++) {
                boolean act = i == activeDir;
                paint.setColor(act ? 0xFF6EA8FF : 0xFFFFFFFF);
                paint.setAlpha((int) (Math.min(1f, Math.max(alpha, 0.45f)) * (act ? 255 : 225)));
                String label = KeyMapCatalog.labelFor(codes[i]);
                float textSize = r * 0.23f;
                paint.setTextSize(textSize);
                float maxW = r * 0.62f;
                float m = paint.measureText(label);
                if (m > maxW && m > 0) {
                    paint.setTextSize(textSize * maxW / m);
                }
                Paint.FontMetrics fm = paint.getFontMetrics();
                canvas.drawText(label, px[i], py[i] - (fm.ascent + fm.descent) / 2f, paint);
            }
            paint.setAlpha(255);
        }

        // Center knob
        float kr = r * 0.30f;
        float kx = cx + knobDx, ky = cy + knobDy;
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(0xCC3A3A44);
        canvas.drawCircle(kx, ky, kr, paint);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(1.5f * density);
        paint.setColor(0xFF8A8A95);
        canvas.drawCircle(kx, ky, kr, paint);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(0xFF55555F);
        canvas.drawCircle(kx, ky, kr * 0.45f, paint);

        if (editMode) {
            paint.setStyle(Paint.Style.STROKE);
            paint.setColor(selected ? 0xFF3D7BFF : 0xFFFFB300);
            paint.setStrokeWidth((selected ? 2.5f : 2f) * density);
            paint.setPathEffect(new DashPathEffect(new float[]{5f * density, 4f * density}, 0));
            canvas.drawCircle(cx, cy, r, paint);
            paint.setPathEffect(null);
            if (entry.floating) {
                paint.setStyle(Paint.Style.FILL);
                paint.setColor(0xCC3D7BFF);
                canvas.drawRoundRect(cx - r * 0.34f, cy + r * 0.52f, cx + r * 0.34f, cy + r * 0.74f,
                        r * 0.12f, r * 0.12f, paint);
                paint.setColor(0xFFFFFFFF);
                paint.setTextAlign(Paint.Align.CENTER);
                paint.setTextSize(r * 0.16f);
                Paint.FontMetrics fm = paint.getFontMetrics();
                canvas.drawText("自由", cx, cy + r * 0.63f - (fm.ascent + fm.descent) / 2f, paint);
            }
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    @Override
    public boolean onTouchEvent(MotionEvent event) {
        if (entry == null) {
            return false;
        }
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                downRawX = prevRawX = event.getRawX();
                downRawY = prevRawY = event.getRawY();
                downX = event.getX();
                downY = event.getY();
                dragged = false;
                if (editMode) {
                    return true;
                }
                pressed = true;
                updateFromLocal(downX, downY);
                return true;
            case MotionEvent.ACTION_MOVE:
                if (editMode) {
                    float tdx = event.getRawX() - downRawX;
                    float tdy = event.getRawY() - downRawY;
                    if (!dragged && Math.hypot(tdx, tdy) > Math.max(6f * density, 8f)) {
                        dragged = true;
                    }
                    if (dragged && listener != null) {
                        listener.onMoveStep(this, event.getRawX() - prevRawX, event.getRawY() - prevRawY);
                    }
                    prevRawX = event.getRawX();
                    prevRawY = event.getRawY();
                } else if (pressed) {
                    updateFromLocal(event.getX(), event.getY());
                }
                return true;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                if (editMode) {
                    if (!dragged && event.getActionMasked() == MotionEvent.ACTION_UP && listener != null) {
                        listener.onEditTap(this);
                    }
                    dragged = false;
                } else {
                    if (activeDir != -1 && listener != null) {
                        activeDir = -1;
                        listener.onDirChanged(this, -1);
                    }
                    activeDir = -1;
                    knobDx = knobDy = 0;
                    pressed = false;
                    invalidate();
                }
                return true;
            default:
                return false;
        }
    }
}
