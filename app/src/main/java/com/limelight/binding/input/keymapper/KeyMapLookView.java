package com.limelight.binding.input.keymapper;

import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.DashPathEffect;
import android.graphics.Paint;
import android.view.MotionEvent;
import android.view.View;

/** On-screen 3D look pad: dragging sends relative mouse movement to the host. */
public class KeyMapLookView extends View {
    public interface Listener {
        void onLook(KeyMapLookView v, float dx, float dy);
        void onEditTap(KeyMapLookView v);
        void onMoveStep(KeyMapLookView v, float dx, float dy);
    }

    private final float density;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final KeyMapProfile.Entry entry;
    private Listener listener;
    private boolean editMode = false;
    private boolean selected = false;
    private boolean pressed = false;
    private float downRawX, downRawY, prevRawX, prevRawY;
    private boolean dragged;

    public KeyMapLookView(Context context, KeyMapProfile.Entry entry) {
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
        this.pressed = false;
        invalidate();
    }

    public void setSelectedState(boolean selected) {
        this.selected = selected;
        invalidate();
    }

    public int sizePx() {
        return Math.max(1, Math.round(entry.sizeDp * density));
    }

    @Override
    protected void onDraw(Canvas canvas) {
        float w = getWidth(), h = getHeight();
        if (w <= 0 || h <= 0) {
            return;
        }
        float cx = w / 2f, cy = h / 2f;
        float r = Math.min(w, h) / 2f - 1.5f * density;
        float alpha = Math.max(0.15f, Math.min(1f, entry.alpha));

        paint.setStyle(Paint.Style.FILL);
        paint.setColor(pressed ? 0xCC3D7BFF : (((int) (Math.min(1f, alpha * 0.62f) * 255)) << 24 | 0x14141C));
        canvas.drawCircle(cx, cy, r, paint);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(1.8f * density);
        paint.setColor(editMode && selected ? 0xFF3D7BFF : 0xFF7F9CFF);
        canvas.drawCircle(cx, cy, r, paint);

        String label = entry.label == null || entry.label.isEmpty() ? "视角" : entry.label;
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(0xFFFFFFFF);
        paint.setTextAlign(Paint.Align.CENTER);
        paint.setTextSize(r * 0.42f);
        float m = paint.measureText(label);
        if (m > r * 1.5f && m > 0) {
            paint.setTextSize(paint.getTextSize() * r * 1.5f / m);
        }
        Paint.FontMetrics fm = paint.getFontMetrics();
        canvas.drawText(label, cx, cy - (fm.ascent + fm.descent) / 2f, paint);

        if (editMode) {
            paint.setStyle(Paint.Style.STROKE);
            paint.setColor(selected ? 0xFF3D7BFF : 0xFFFFB300);
            paint.setStrokeWidth((selected ? 2.5f : 2f) * density);
            paint.setPathEffect(new DashPathEffect(new float[]{5f * density, 4f * density}, 0));
            canvas.drawCircle(cx, cy, r, paint);
            paint.setPathEffect(null);
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    @Override
    public boolean onTouchEvent(MotionEvent event) {
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                downRawX = prevRawX = event.getRawX();
                downRawY = prevRawY = event.getRawY();
                dragged = false;
                if (editMode) {
                    return true;
                }
                pressed = true;
                invalidate();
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
                } else if (pressed && listener != null) {
                    float gain = 1.6f;
                    listener.onLook(this, (event.getRawX() - prevRawX) * gain, (event.getRawY() - prevRawY) * gain);
                    prevRawX = event.getRawX();
                    prevRawY = event.getRawY();
                }
                return true;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                if (editMode) {
                    if (!dragged && event.getActionMasked() == MotionEvent.ACTION_UP && listener != null) {
                        listener.onEditTap(this);
                    }
                    dragged = false;
                } else if (pressed) {
                    pressed = false;
                    invalidate();
                }
                return true;
            default:
                return false;
        }
    }
}
