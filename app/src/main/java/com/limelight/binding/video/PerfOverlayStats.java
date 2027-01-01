package com.limelight.binding.video;

/**
 * Structured per-second stream performance metrics, adapted from the AxiXi fork.
 * Used by the compact single-line HUD shown in-game.
 */
public class PerfOverlayStats {
    public int width;
    public int height;
    public int targetFps;
    public int networkLatencyMs;
    public int networkLatencyVarianceMs;

    public float totalFps;
    public float receivedFps;
    public float renderedFps;
    public float frameLossPercent;
    public float decodeTimeMs = -1f;
    public float hostProcessingLatencyMinMs;
    public float hostProcessingLatencyMaxMs;
    public float hostProcessingLatencyAvgMs;
    public float networkRateKbps;

    public boolean hdr;
    public String codecName;
}
