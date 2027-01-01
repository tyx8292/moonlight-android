package com.limelight.binding.input.keymapper;

import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.DashPathEffect;
import android.graphics.Paint;
import android.view.MotionEvent;
import android.view.View;

/** A single on-screen mapping button (rendered as a circle with its label). */
public class KeyMapButtonView extends View {
    public interface Listener {
        void onButtonPressed(KeyMapButtonView v);
        void onButtonReleased(KeyMapButtonView v);
        void onEditTap(KeyMapButtonView v);
        void onMoveStep(KeyMapButtonView v, float dx, float dy);
        void onResizeTo(KeyMapButtonView v, float sizePx);
    }

    private final float density;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private KeyMapProfile.Entry entry;
    private Listener listener;
    private boolean editMode = false;
    private boolean pressed = false;
    private boolean selected = false;

    private float downRawX, downRawY;
    private float prevRawX, prevRawY;
    private int startSizePx;
    private boolean dragged, resizing;
    private float totalDx, totalDy;

    public KeyMapButtonView(Context context, KeyMapProfile.Entry entry) {
        super(context);
        this.density = context.getResources().getDisplayMetrics().density;
        this.entry = entry;
        setClickable(true);
        setFocusable(false);
    }

    public void setEntry(KeyMapProfile.Entry entry) {
        this.entry = entry;
        invalidate();
    }

    public KeyMapProfile.Entry getEntry() {
        return entry;
    }

    public void setListener(Listener l) {
        this.listener = l;
    }

    public void setEditMode(boolean editMode) {
        this.editMode = editMode;
        this.pressed = false;
        this.selected = false;
        invalidate();
    }

    public void setSelectedState(boolean selected) {
        this.selected = selected;
        invalidate();
    }

    public int sizePx() {
        return Math.max(1, Math.round(entry.sizeDp * density));
    }

    void forceReleaseVisual() {
        pressed = false;
        invalidate();
    }

    private float handleRadius() {
        return Math.max(6f * density, getWidth() * 0.085f);
    }

    private float[] handleCenter() {
        float hr = handleRadius();
        return new float[]{getWidth() - hr * 1.15f, getHeight() - hr * 1.15f};
    }

    @Override
    protected void onDraw(Canvas canvas) {
        if (entry == null) {
            return;
        }
        float w = getWidth();
        float h = getHeight();
        if (w <= 0 || h <= 0) {
            return;
        }
        float cx = w / 2f, cy = h / 2f;
        float strokePx = 1.5f * density;
        float r = Math.min(w, h) / 2f - strokePx;

        float alpha = Math.max(0.12f, Math.min(1f, entry.alpha));

        paint.setStyle(Paint.Style.FILL);
        paint.setPathEffect(null);
        if (pressed) {
            paint.setColor(0xFF3D7BFF);
        } else {
            paint.setColor((((int) (Math.min(1f, alpha * 0.62f) * 255)) << 24) | 0x202028);
        }
        canvas.drawCircle(cx, cy, r, paint);

        if (editMode) {
            paint.setStyle(Paint.Style.STROKE);
            paint.setColor(selected ? 0xFF3D7BFF : 0xFFFFB300);
            paint.setStrokeWidth((selected ? 2.5f : 2f) * density);
            paint.setPathEffect(new DashPathEffect(new float[]{4f * density, 3f * density}, 0));
            canvas.drawCircle(cx, cy, r, paint);
            paint.setPathEffect(null);

            float hr = handleRadius();
            float[] hc = handleCenter();
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(0xFFFFB300);
            canvas.drawCircle(hc[0], hc[1], hr, paint);
            paint.setColor(0xFF333333);
            paint.setStrokeWidth(1.6f * density);
            float k = hr * 0.42f;
            canvas.drawLine(hc[0] - k, hc[1], hc[0] + k, hc[1], paint);
            canvas.drawLine(hc[0], hc[1] - k, hc[0], hc[1] + k, paint);
        } else {
            paint.setStyle(Paint.Style.STROKE);
            paint.setColor(0xFFFFFFFF);
            paint.setStrokeWidth(strokePx);
            paint.setAlpha((int) (Math.min(1f, alpha) * 230));
            canvas.drawCircle(cx, cy, r, paint);
            paint.setAlpha(255);
        }

        // Label, auto-shrunk to fit
        String label = entry.label == null ? "" : entry.label;
        if (label.length() > 0) {
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(0xFFFFFFFF);
            float maxWidth = r * 1.62f;
            float textSize = r * 0.82f;
            paint.setTextSize(textSize);
            paint.setTextAlign(Paint.Align.CENTER);
            float measured = paint.measureText(label);
            if (measured > maxWidth && measured > 0) {
                textSize = Math.max(7f * density, textSize * maxWidth / measured);
                paint.setTextSize(textSize);
            }
            Paint.FontMetrics fm = paint.getFontMetrics();
            float baseline = cy - (fm.ascent + fm.descent) / 2f;
            canvas.drawText(label, cx, baseline, paint);
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    @Override
    public boolean onTouchEvent(MotionEvent event) {
        if (entry == null) {
            return false;
        }
        float slop = Math.max(6f * density, 8f);

        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                downRawX = prevRawX = event.getRawX();
                downRawY = prevRawY = event.getRawY();
                totalDx = totalDy = 0;
                dragged = false;
                resizing = false;
                if (editMode) {
                    float[] hc = handleCenter();
                    float d = (float) Math.hypot(event.getX() - hc[0], event.getY() - hc[1]);
                    if (d <= Math.max(handleRadius() * 2.2f, 18f * density)) {
                        resizing = true;
                        startSizePx = getWidth();
                    }
                } else {
                    pressed = true;
                    invalidate();
                    if (listener != null) {
                        listener.onButtonPressed(this);
                    }
                }
                return true;

            case MotionEvent.ACTION_MOVE: {
                totalDx = event.getRawX() - downRawX;
                totalDy = event.getRawY() - downRawY;
                if (editMode) {
                    if (resizing) {
                        float newSize = startSizePx + (totalDx + totalDy) * 0.9f;
                        newSize = Math.max(26f * density, Math.min(150f * density, newSize));
                        if (listener != null) {
                            listener.onResizeTo(this, newSize);
                        }
                    } else {
                        float stepX = event.getRawX() - prevRawX;
                        float stepY = event.getRawY() - prevRawY;
                        if (!dragged && Math.hypot(totalDx, totalDy) > slop) {
                            dragged = true;
                        }
                        if (dragged && listener != null) {
                            listener.onMoveStep(this, stepX, stepY);
                        }
                    }
                }
                prevRawX = event.getRawX();
                prevRawY = event.getRawY();
                return true;
            }

            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL: {
                if (editMode) {
                    if (!resizing && !dragged && event.getActionMasked() == MotionEvent.ACTION_UP) {
                        if (listener != null) {
                            listener.onEditTap(this);
                        }
                    }
                    dragged = false;
                    resizing = false;
                } else if (pressed) {
                    pressed = false;
                    invalidate();
                    if (listener != null) {
                        listener.onButtonReleased(this);
                    }
                }
                return true;
            }
            default:
                return false;
        }
    }
}
