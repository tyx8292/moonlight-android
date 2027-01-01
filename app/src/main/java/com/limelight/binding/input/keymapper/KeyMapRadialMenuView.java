package com.limelight.binding.input.keymapper;

import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.view.MotionEvent;
import android.view.View;

import java.util.List;

/**
 * Full-screen radial "操作轮盘" opened by holding a wheel-menu button.
 * The finger that pressed the button is forwarded here via feedMove/feedUp,
 * so dragging straight out of the small button selects a sector without
 * lifting and re-touching.
 */
public class KeyMapRadialMenuView extends View {
    public interface Listener {
        void onSlot(int index);
        void onDismiss();
    }

    private final float density;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();
    private final List<KeyMapProfile.Slot> slots;
    private float cx, cy, r;
    private Listener listener;
    private int hovered = -1;
    private float downX, downY;

    public KeyMapRadialMenuView(Context context, List<KeyMapProfile.Slot> slots,
                                float cx, float cy, float radius) {
        super(context);
        this.density = context.getResources().getDisplayMetrics().density;
        this.slots = slots;
        this.cx = cx;
        this.cy = cy;
        this.r = radius;
        setClickable(true);
        setFocusable(false);
    }

    public void setListener(Listener l) {
        this.listener = l;
    }

    /** Resize/reposition in place (used by edit-mode size preview). */
    public void setGeometry(float cx, float cy, float r) {
        this.cx = cx;
        this.cy = cy;
        this.r = r;
        invalidate();
    }

    public void feedMove(float x, float y) {
        hovered = sectorAt(x, y);
        invalidate();
    }

    /** Called when the original finger is lifted. Returns true if it selected something. */
    public boolean feedUp(float x, float y) {
        int idx = sectorAt(x, y);
        if (idx >= 0 && listener != null) {
            listener.onSlot(idx);
            return true;
        }
        if (listener != null) {
            listener.onDismiss();
        }
        return false;
    }

    private int sectorAt(float x, float y) {
        int n = slots == null ? 0 : slots.size();
        float dx = x - cx, dy = y - cy;
        float dist = (float) Math.hypot(dx, dy);
        if (n < 2 || dist < r * 0.24f || dist > r * 1.25f) {
            return -1;
        }
        double deg = Math.toDegrees(Math.atan2(dy, dx)) + 90.0;
        while (deg < 0) {
            deg += 360.0;
        }
        deg %= 360.0;
        return Math.max(0, Math.min(n - 1, (int) (deg / (360.0 / n))));
    }

    @Override
    protected void onDraw(Canvas canvas) {
        int n = slots == null ? 0 : slots.size();
        float inner = r * 0.24f;

        // Full-screen dim veil
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(0x33000000);
        canvas.drawRect(0, 0, getWidth(), getHeight(), paint);

        // Translucent grey wheel body, like the reference app
        paint.setColor(0xCC5A5A5A);
        canvas.drawCircle(cx, cy, r, paint);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(2.5f * density);
        paint.setColor(0xFF3D7BFF);
        canvas.drawCircle(cx, cy, r, paint);

        if (n >= 2) {
            for (int i = 0; i < n; i++) {
                double start = Math.toRadians(-90 + i * 360.0 / n);
                double end = Math.toRadians(-90 + (i + 1) * 360.0 / n);
                if (i == hovered) {
                    path.reset();
                    path.moveTo(cx + inner * (float) Math.cos(start), cy + inner * (float) Math.sin(start));
                    path.arcTo(cx - r, cy - r, cx + r, cy + r,
                            (float) Math.toDegrees(start), (float) Math.toDegrees(end - start), false);
                    path.lineTo(cx + inner * (float) Math.cos(end), cy + inner * (float) Math.sin(end));
                    path.arcTo(cx - inner, cy - inner, cx + inner, cy + inner,
                            (float) Math.toDegrees(end), -(float) Math.toDegrees(end - start), false);
                    path.close();
                    paint.setStyle(Paint.Style.FILL);
                    paint.setColor(0x993D7BFF);
                    canvas.drawPath(path, paint);
                }
                paint.setStyle(Paint.Style.STROKE);
                paint.setStrokeWidth(1.5f * density);
                paint.setColor(0x66FFFFFF);
                canvas.drawLine(cx + inner * (float) Math.cos(start), cy + inner * (float) Math.sin(start),
                        cx + r * (float) Math.cos(start), cy + r * (float) Math.sin(start), paint);
            }
            for (int i = 0; i < n; i++) {
                double mid = Math.toRadians(-90 + (i + 0.5) * 360.0 / n);
                float tr = r * 0.66f;
                float tx = cx + tr * (float) Math.cos(mid);
                float ty = cy + tr * (float) Math.sin(mid);
                KeyMapProfile.Slot s = slots.get(i);
                String label = s == null || s.label == null || s.label.isEmpty()
                        ? String.valueOf(i + 1) : s.label;
                boolean hot = i == hovered;
                paint.setStyle(Paint.Style.FILL);
                paint.setColor(hot ? 0xFFFFFFFF : 0xFFF0F0F4);
                paint.setTextAlign(Paint.Align.CENTER);
                float size = r * 0.24f;
                paint.setTextSize(size);
                float maxW = r * 0.48f;
                float m = paint.measureText(label);
                if (m > maxW && m > 0) {
                    paint.setTextSize(size * maxW / m);
                }
                Paint.FontMetrics fm = paint.getFontMetrics();
                canvas.drawText(label, tx, ty - (fm.ascent + fm.descent) / 2f, paint);
            }
        }

        // Center button: blue dot with white X (press to dismiss)
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(0xFF3D7BFF);
        canvas.drawCircle(cx, cy, inner, paint);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(1.5f * density);
        paint.setColor(0xCCFFFFFF);
        canvas.drawCircle(cx, cy, inner, paint);
        paint.setStrokeWidth(Math.min(Math.max(2f * density, inner * 0.14f), inner * 0.45f));
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setColor(0xFFFFFFFF);
        float k = inner * 0.36f;
        canvas.drawLine(cx - k, cy - k, cx + k, cy + k, paint);
        canvas.drawLine(cx + k, cy - k, cx - k, cy + k, paint);
    }

    @SuppressLint("ClickableViewAccessibility")
    @Override
    public boolean onTouchEvent(MotionEvent event) {
        if (!isClickable()) {
            return false;
        }
        float x = event.getX(), y = event.getY();
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                downX = x;
                downY = y;
                feedMove(x, y);
                return true;
            case MotionEvent.ACTION_MOVE:
                feedMove(x, y);
                return true;
            case MotionEvent.ACTION_UP:
                if ((float) Math.hypot(x - cx, y - cy) < r * 0.24f
                        && (float) Math.hypot(x - downX, y - downY) < 20f * density) {
                    if (listener != null) {
                        listener.onDismiss();
                    }
                } else {
                    feedUp(x, y);
                }
                return true;
            case MotionEvent.ACTION_CANCEL:
                if (listener != null) {
                    listener.onDismiss();
                }
                return true;
            default:
                return false;
        }
    }
}
