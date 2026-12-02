package io.github.falconts50.racelogger.application;

import io.github.falconts50.racelogger.domain.TelemetryFrame;

/** Single-threaded debounce of advancing, physically active simulator packets. */
final class SessionStartDetector {
    private final long confirmationNanos;
    private boolean hasPacket;
    private int previousPacket;
    private int observations;
    private long activeSince;

    SessionStartDetector(long confirmationNanos) {
        if (confirmationNanos <= 0) throw new IllegalArgumentException("Confirmation delay must be positive");
        this.confirmationNanos = confirmationNanos;
    }

    boolean observe(TelemetryFrame frame, long now) {
        if (!SessionActivity.isActive(frame)) {
            hasPacket = false;
            observations = 0;
            return false;
        }
        long delta = Integer.toUnsignedLong(frame.packetId() - previousPacket);
        boolean discontinuity = hasPacket && (delta == 0 || delta > 10_000);
        previousPacket = frame.packetId();
        hasPacket = true;
        if (discontinuity) {
            observations = 0;
            return false;
        }
        if (observations++ == 0) activeSince = now;
        return observations >= 3 && now - activeSince >= confirmationNanos;
    }

    boolean detecting() { return observations > 0; }
}
