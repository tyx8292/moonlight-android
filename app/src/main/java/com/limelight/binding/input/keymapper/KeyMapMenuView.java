package com.limelight.binding.input.keymapper;

import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.DashPathEffect;
import android.graphics.Paint;
import android.graphics.Path;
import android.view.MotionEvent;
import android.view.View;

/**
 * Function clip widget ("功能夹"): holds 2..6 sub-actions.
 *  - 轮盘功能夹 (wheelmenu): touch & drag radially to pick a sector, release to trigger it.
 *  - 列表功能夹 (listmenu): tap to open the list popup (handled by the overlay).
 */
public class KeyMapMenuView extends View {
    public interface Listener {
        void onSlotTriggered(KeyMapMenuView v, int index);
        void onListTap(KeyMapMenuView v);
        void onEditTap(KeyMapMenuView v);
        void onMoveStep(KeyMapMenuView v, float dx, float dy);
        /** Wheel-menu only: open the full-screen radial wheel and forward this gesture. */
        void onExpandRequest(KeyMapMenuView v);
        void onExpandMove(KeyMapMenuView v, float rawX, float rawY);
        void onExpandUp(KeyMapMenuView v, float rawX, float rawY);
    }

    private final float density;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();
    private KeyMapProfile.Entry entry;
    private Listener listener;
    private boolean editMode = false;
    private boolean selected = false;
    private boolean expanded = false;
    private int hovered = -1;

    private float downRawX, downRawY, prevRawX, prevRawY;
    private boolean dragged;

    public KeyMapMenuView(Context context, KeyMapProfile.Entry entry) {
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
        this.expanded = false;
        this.hovered = -1;
        invalidate();
    }

    public void setSelectedState(boolean selected) {
        this.selected = selected;
        invalidate();
    }

    public int sizePx() {
        return Math.max(1, Math.round(entry.sizeDp * density));
    }

    public void cancelInteraction() {
        expanded = false;
        hovered = -1;
        invalidate();
    }

    private int slotCount() {
        return Math.min(9, entry.slots.size());
    }

    private int sectorAt(float lx, float ly) {
        int n = slotCount();
        float cx = getWidth() / 2f, cy = getHeight() / 2f;
        float r = Math.min(getWidth(), getHeight()) / 2f;
        float dx = lx - cx, dy = ly - cy;
        float dist = (float) Math.hypot(dx, dy);
        if (n < 2 || dist < r * 0.22f) {
            return -1;
        }
        double deg = Math.toDegrees(Math.atan2(dy, dx)) + 90.0; // 0 = up, clockwise
        while (deg < 0) {
            deg += 360.0;
        }
        deg %= 360.0;
        int idx = (int) (deg / (360.0 / n));
        return Math.max(0, Math.min(n - 1, idx));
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
        int n = slotCount();

        paint.setStyle(Paint.Style.FILL);
        paint.setColor((((int) (Math.min(1f, alpha * 0.62f) * 255)) << 24) | 0x101016);
        canvas.drawCircle(cx, cy, r, paint);

        float inner = r * 0.30f;
        if (n >= 2) {
            for (int i = 0; i < n; i++) {
                double start = Math.toRadians(-90 + i * 360.0 / n);
                double end = Math.toRadians(-90 + (i + 1) * 360.0 / n);
                if (expanded && i == hovered) {
                    path.reset();
                    path.moveTo(cx + inner * (float) Math.cos(start), cy + inner * (float) Math.sin(start));
                    path.arcTo(cx - r, cy - r, cx + r, cy + r,
                            (float) Math.toDegrees(start), (float) Math.toDegrees(end - start), false);
                    path.lineTo(cx + inner * (float) Math.cos(end), cy + inner * (float) Math.sin(end));
                    path.arcTo(cx - inner, cy - inner, cx + inner, cy + inner,
                            (float) Math.toDegrees(end), -(float) Math.toDegrees(end - start), false);
                    path.close();
                    paint.setStyle(Paint.Style.FILL);
                    paint.setColor(0x553D7BFF);
                    canvas.drawPath(path, paint);
                }
                // divider
                paint.setStyle(Paint.Style.STROKE);
                paint.setStrokeWidth(1.2f * density);
                paint.setColor(0x55FFFFFF);
                canvas.drawLine(cx + inner * (float) Math.cos(start), cy + inner * (float) Math.sin(start),
                        cx + r * (float) Math.cos(start), cy + r * (float) Math.sin(start), paint);
            }
            // slot labels
            for (int i = 0; i < n; i++) {
                double mid = Math.toRadians(-90 + (i + 0.5) * 360.0 / n);
                float tr = r * 0.68f;
                float tx = cx + tr * (float) Math.cos(mid);
                float ty = cy + tr * (float) Math.sin(mid);
                String label = entry.slots.get(i).label;
                if (label == null || label.isEmpty()) {
                    label = String.valueOf(i + 1);
                }
                boolean hot = expanded && i == hovered;
                paint.setStyle(Paint.Style.FILL);
                paint.setColor(hot ? 0xFF9CC2FF : 0xFFFFFFFF);
                paint.setTextAlign(Paint.Align.CENTER);
                paint.setTextSize(r * 0.24f);
                float maxW = r * 0.52f;
                float m = paint.measureText(label);
                if (m > maxW && m > 0) {
                    paint.setTextSize(r * 0.24f * maxW / m);
                }
                Paint.FontMetrics fm = paint.getFontMetrics();
                canvas.drawText(label, tx, ty - (fm.ascent + fm.descent) / 2f, paint);
            }
        } else {
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(0xFFFFFFFF);
            paint.setTextAlign(Paint.Align.CENTER);
            paint.setTextSize(r * 0.34f);
            Paint.FontMetrics fm = paint.getFontMetrics();
            canvas.drawText(entry.label == null ? "" : entry.label, cx, cy - (fm.ascent + fm.descent) / 2f, paint);
        }

        // Blue outer ring
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(2f * density);
        paint.setColor(0xFF3D7BFF);
        paint.setAlpha((int) (Math.min(1f, Math.max(alpha, 0.5f)) * 220));
        canvas.drawCircle(cx, cy, r, paint);
        paint.setAlpha(255);

        // Center button with X
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(0xCC25252C);
        canvas.drawCircle(cx, cy, inner, paint);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(1.2f * density);
        paint.setColor(0x66FFFFFF);
        canvas.drawCircle(cx, cy, inner, paint);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(Math.max(1.8f * density, inner * 0.12f));
        paint.setColor(0xFFFFFFFF);
        paint.setStrokeCap(Paint.Cap.ROUND);
        float k = inner * 0.34f;
        canvas.drawLine(cx - k, cy - k, cx + k, cy + k, paint);
        canvas.drawLine(cx + k, cy - k, cx - k, cy + k, paint);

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
        if (entry == null) {
            return false;
        }
        boolean isList = KeyMapProfile.FUNC_LIST_MENU.equals(entry.func);
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                downRawX = prevRawX = event.getRawX();
                downRawY = prevRawY = event.getRawY();
                dragged = false;
                if (editMode || isList) {
                    return true;
                }
                // 操作轮盘: open the big radial wheel and forward this same finger to it
                if (listener != null) {
                    listener.onExpandRequest(this);
                }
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
                } else if (!isList && listener != null) {
                    listener.onExpandMove(this, event.getRawX(), event.getRawY());
                }
                return true;
            case MotionEvent.ACTION_UP:
                if (editMode) {
                    if (!dragged && listener != null) {
                        listener.onEditTap(this);
                    }
                    dragged = false;
                    return true;
                }
                if (isList) {
                    float dist = (float) Math.hypot(event.getRawX() - downRawX, event.getRawY() - downRawY);
                    if (dist < Math.max(8f * density, 12f) && listener != null) {
                        listener.onListTap(this);
                    }
                    return true;
                }
                if (listener != null) {
                    listener.onExpandUp(this, event.getRawX(), event.getRawY());
                }
                expanded = false;
                hovered = -1;
                invalidate();
                return true;
            case MotionEvent.ACTION_CANCEL:
                expanded = false;
                hovered = -1;
                invalidate();
                dragged = false;
                if (!editMode && !isList && listener != null) {
                    listener.onExpandUp(this, -10000f, -10000f);
                }
                return true;
            default:
                return false;
        }
    }
}
