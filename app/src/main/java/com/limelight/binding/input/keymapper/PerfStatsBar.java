package com.limelight.binding.input.keymapper;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.util.TypedValue;
import android.view.Gravity;
import android.widget.TextView;

import com.limelight.binding.video.PerfOverlayStats;

import java.util.Locale;

/**
 * AxiXi-style compact single-line performance HUD shown at the top of the stream.
 * Toggled by the button above the key-mapping gear.
 */
public class PerfStatsBar extends TextView {
    private static final String PREFS_NAME = "keymapper_prefs";
    private static final String PREF_SHOW_PERF_STATS = "show_axi_perf_stats";

    private final SharedPreferences prefs;
    private boolean userEnabled;
    private boolean lifecycleVisible = true;

    public PerfStatsBar(Context context) {
        super(context);
        prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        userEnabled = prefs.getBoolean(PREF_SHOW_PERF_STATS, true);

        float density = context.getResources().getDisplayMetrics().density;
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        setTextColor(Color.WHITE);
        setTypeface(Typeface.create(Typeface.DEFAULT, Typeface.BOLD));
        setGravity(Gravity.CENTER);
        setSingleLine(true);
        setMaxLines(1);
        setEllipsize(android.text.TextUtils.TruncateAt.END);
        setIncludeFontPadding(false);
        setShadowLayer(1f, 0f, 1f, 0xAA000000);
        setPadding(Math.round(8 * density), Math.round(4 * density),
                Math.round(8 * density), Math.round(4 * density));

        GradientDrawable bg = new GradientDrawable();
        bg.setColor(0xB31A1A20);
        bg.setCornerRadius(5 * density);
        setBackground(bg);

        setVisibility(GONE);
    }

    public boolean isUserEnabled() {
        return userEnabled;
    }

    public boolean toggle() {
        userEnabled = !userEnabled;
        prefs.edit().putBoolean(PREF_SHOW_PERF_STATS, userEnabled).apply();
        if (userEnabled && getText().length() == 0) {
            setText("--");
        }
        applyVisibility();
        return userEnabled;
    }

    /** Called by Game when entering/leaving PiP or stopping the stream. */
    public void setLifecycleVisible(boolean visible) {
        lifecycleVisible = visible;
        applyVisibility();
    }

    private void applyVisibility() {
        setVisibility(userEnabled && lifecycleVisible ? VISIBLE : GONE);
    }

    public void update(PerfOverlayStats stats) {
        if (stats == null) {
            return;
        }
        String resolution = stats.width > 0 && stats.height > 0
                ? stats.width + "x" + stats.height
                : "?x?";
        String codec = stats.codecName + " with HDR " + (stats.hdr ? "On" : "Off");
        String fps = String.format(Locale.US, "%.2f fps", stats.totalFps);
        String throughput = String.format(Locale.US, "%.2f M/s",
                Math.max(0f, stats.networkRateKbps / 1024f / 8f));
        String latency = String.format(Locale.US, "%d ±%dms",
                stats.networkLatencyMs, stats.networkLatencyVarianceMs);
        String decode = stats.decodeTimeMs >= 0
                ? String.format(Locale.US, "%.2f ms", stats.decodeTimeMs)
                : "-- ms";
        String host = String.format(Locale.US, "%.1f/%.1f/%.1f/%.1f",
                stats.hostProcessingLatencyMinMs,
                stats.hostProcessingLatencyMaxMs,
                stats.hostProcessingLatencyAvgMs,
                stats.frameLossPercent);

        setText(resolution + "@" + String.format(Locale.US, "%.2f", stats.totalFps)
                + "  " + codec
                + "  " + fps
                + "  " + throughput
                + "  " + latency
                + "  " + decode
                + "  " + host);
        applyVisibility();
    }
}
