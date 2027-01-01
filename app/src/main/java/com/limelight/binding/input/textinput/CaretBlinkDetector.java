package com.limelight.binding.input.textinput;

import android.graphics.Bitmap;
import android.graphics.Rect;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.view.PixelCopy;
import android.view.Surface;
import android.view.SurfaceView;

/**
 * Detects a blinking text caret on the streamed display after a click.
 *
 * Moonlight's protocol has no "remote text field focused" signal, so we sample a
 * small patch around the click from the SurfaceView using PixelCopy and look for a
 * thin vertical line that repeatedly appears and disappears. Once found, the
 * caller shows Android's soft keyboard.
 */
public class CaretBlinkDetector {
    private static final String TAG = "CaretBlinkDetector";
    private static final int SAMPLES = 16;
    private static final int INTERVAL_MS = 85;
    private static final int START_DELAY_MS = 140;

    private final SurfaceView streamView;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final float density;
    private int generation = 0;

    private Bitmap bitmap;
    private Surface surface;
    private Rect srcRect;
    private int pw, ph;
    private int[] candX, candY, candH;
    private float[][] data;
    private float[] baseLum;
    private Runnable onDetected;
    private int failures = 0;

    public CaretBlinkDetector(SurfaceView streamView) {
        this.streamView = streamView;
        this.density = streamView.getResources().getDisplayMetrics().density;
    }

    /** Start watching for a blinking caret near the given stream-view local coordinates. */
    public void start(float viewX, float viewY, Runnable detected) {
        cancel();
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
            return;
        }
        Surface s = streamView.getHolder().getSurface();
        Rect frame = streamView.getHolder().getSurfaceFrame();
        int vw = streamView.getWidth(), vh = streamView.getHeight();
        if (s == null || !s.isValid() || frame == null || vw <= 0 || vh <= 0) {
            return;
        }
        int sw = frame.width(), sh = frame.height();
        if (sw <= 0 || sh <= 0) {
            return;
        }
        float sx = viewX * sw / vw;
        float sy = viewY * sh / vh;

        int halfW = Math.max(48, Math.round(70 * density * sw / (float) vw));
        int halfH = Math.max(36, Math.round(50 * density * sh / (float) vh));
        int w = Math.min(sw, halfW * 2);
        int h = Math.min(sh, halfH * 2);
        if (w < 16 || h < 16) {
            return;
        }
        int left = clamp(Math.round(sx) - halfW, 0, Math.max(0, sw - w));
        int top = clamp(Math.round(sy) - halfH, 0, Math.max(0, sh - h));

        this.surface = s;
        this.srcRect = new Rect(left, top, left + w, top + h);
        this.pw = w;
        this.ph = h;
        if (bitmap == null || bitmap.getWidth() != w || bitmap.getHeight() != h) {
            if (bitmap != null) {
                bitmap.recycle();
            }
            bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        }
        buildCandidates();
        data = new float[SAMPLES][candX.length];
        failures = 0;
        onDetected = detected;

        final int gen = ++generation;
        handler.postDelayed(new Runnable() {
            @Override
            public void run() {
                capture(gen, 0);
            }
        }, START_DELAY_MS);
    }

    private void buildCandidates() {
        int centerX = pw / 2;
        int centerY = ph / 2;
        int xMin = Math.max(3, centerX - Math.round(22 * density));
        int xMax = Math.min(pw - 4, centerX + Math.round(36 * density));
        int yMin = Math.max(4, centerY - Math.round(20 * density));
        int yMax = Math.min(ph - 4, centerY + Math.round(20 * density));
        int[] heights = new int[]{
                Math.max(8, Math.round(11 * density)),
                Math.max(12, Math.round(16 * density)),
                Math.max(16, Math.round(22 * density))
        };
        if (xMin > xMax || yMin > yMax) {
            candX = new int[0];
            candY = new int[0];
            candH = new int[0];
            return;
        }
        int yStep = Math.max(2, Math.round(3 * density));
        int count = (xMax - xMin + 1) * ((yMax - yMin) / yStep + 1) * heights.length;
        candX = new int[count];
        candY = new int[count];
        candH = new int[count];
        int k = 0;
        for (int x = xMin; x <= xMax; x++) {
            for (int y = yMin; y <= yMax; y += yStep) {
                for (int hc : heights) {
                    candX[k] = x;
                    candY[k] = y;
                    candH[k] = hc;
                    k++;
                }
            }
        }
        // Trim array if last y step didn't fill exactly
        if (k < count) {
            candX = java.util.Arrays.copyOf(candX, k);
            candY = java.util.Arrays.copyOf(candY, k);
            candH = java.util.Arrays.copyOf(candH, k);
        }
    }

    private void capture(final int gen, final int index) {
        if (gen != generation || surface == null || !surface.isValid() || bitmap == null) {
            return;
        }
        try {
            PixelCopy.request(surface, srcRect, bitmap, new PixelCopy.OnPixelCopyFinishedListener() {
                @Override
                public void onPixelCopyFinished(int copyResult) {
                    if (gen != generation) {
                        return;
                    }
                    if (copyResult != PixelCopy.SUCCESS) {
                        failures++;
                        if (failures >= 3) {
                            cancel();
                            return;
                        }
                    } else {
                        analyzeFrame(index);
                    }
                    if (gen != generation) {
                        return;
                    }
                    if (index + 1 < SAMPLES) {
                        handler.postDelayed(new Runnable() {
                            @Override
                            public void run() {
                                capture(gen, index + 1);
                            }
                        }, INTERVAL_MS);
                    } else {
                        finish();
                    }
                }
            }, handler);
        } catch (Exception e) {
            Log.w(TAG, "PixelCopy failed: " + e.getMessage());
            cancel();
        }
    }

    private void analyzeFrame(int frame) {
        int w = pw, h = ph;
        float[] lum = new float[w * h];
        int[] pixels = new int[w * h];
        bitmap.getPixels(pixels, 0, w, 0, 0, w, h);
        for (int i = 0; i < pixels.length; i++) {
            int c = pixels[i];
            lum[i] = (((c >> 16) & 0xFF) * 0.299f + ((c >> 8) & 0xFF) * 0.587f + (c & 0xFF) * 0.114f);
        }
        if (baseLum == null || baseLum.length != candX.length) {
            baseLum = new float[candX.length];
        }
        for (int i = 0; i < candX.length; i++) {
            int x = candX[i];
            int y0 = Math.max(0, candY[i] - candH[i] / 2);
            int y1 = Math.min(h - 1, candY[i] + candH[i] / 2);
            float line = 0, side = 0;
            int rows = 0;
            for (int y = y0; y <= y1; y++) {
                int row = y * w;
                line += lum[row + x];
                side += 0.25f * (lum[row + x - 2] + lum[row + x - 1] +
                        lum[row + x + 1] + lum[row + x + 2]);
                rows++;
            }
            if (rows > 0) {
                data[frame][i] = (line - side) / rows;
                baseLum[i] = side / rows;
            }
        }
    }

    private void finish() {
        if (data == null || candX.length == 0) {
            return;
        }
        float threshold = 34f;
        int best = -1;
        float bestScore = 0;
        for (int i = 0; i < candX.length; i++) {
            int on = 0, off = 0, transitions = 0;
            float strength = 0;
            boolean prev = false;
            boolean hasPrev = false;
            for (int f = 0; f < SAMPLES; f++) {
                float d = data[f][i];
                boolean isOn = Math.abs(d) > threshold &&
                        Math.abs(d) > baseLum[i] * 0.16f;
                if (hasPrev && isOn != prev) {
                    transitions++;
                }
                if (isOn) {
                    on++;
                    strength += Math.abs(d);
                } else if (Math.abs(d) < threshold * 0.65f) {
                    off++;
                }
                prev = isOn;
                hasPrev = true;
            }
            if (on >= 3 && off >= 3 && transitions >= 1) {
                // Prefer strong contrast near the click point
                float dist = Math.abs(candX[i] - pw / 2f) * 0.4f +
                        Math.abs(candY[i] - ph / 2f) * 0.15f;
                float score = (strength / on) * (Math.min(on, 8) * 0.25f) *
                        (transitions >= 2 ? 1.35f : 1f) - dist;
                if (score > bestScore) {
                    bestScore = score;
                    best = i;
                }
            }
        }
        if (best >= 0 && bestScore > 45f) {
            Log.d(TAG, "Blinking caret detected at " + candX[best] + "," + candY[best] +
                    " score=" + bestScore);
            Runnable cb = onDetected;
            cancel();
            if (cb != null) {
                cb.run();
            }
        } else {
            cancel();
        }
    }

    public void cancel() {
        generation++;
        handler.removeCallbacksAndMessages(null);
        data = null;
        onDetected = null;
        surface = null;
    }

    private static int clamp(int v, int lo, int hi) {
        return v < lo ? lo : (v > hi ? hi : v);
    }
}
