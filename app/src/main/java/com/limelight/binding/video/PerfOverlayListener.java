package com.limelight.binding.video;

public interface PerfOverlayListener {
    void onPerfUpdate(final String text);

    void onPerfUpdate(final PerfOverlayStats stats);
}
