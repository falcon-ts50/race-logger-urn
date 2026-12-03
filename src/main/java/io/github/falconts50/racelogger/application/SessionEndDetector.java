package io.github.falconts50.racelogger.application;

import io.github.falconts50.racelogger.domain.TelemetryFrame;

/** Experimental fallback until the simulator's graphics/session status is decoded. */
final class SessionEndDetector {
    private final long timeoutNanos;
    private boolean hasBeenActive;
    private boolean zeroRun;
    private long zeroSince;

    SessionEndDetector(long timeoutNanos) {
        this(timeoutNanos, false);
    }

    SessionEndDetector(long timeoutNanos, boolean confirmedActivity) {
        this.timeoutNanos = timeoutNanos;
        this.hasBeenActive = confirmedActivity;
    }

    boolean ended(TelemetryFrame frame, long now) {
        if (timeoutNanos == 0) return false;
        if (SessionActivity.isActive(frame)) hasBeenActive = true;
        if (!hasBeenActive || !allZero(frame)) {
            zeroRun = false;
            return false;
        }
        if (!zeroRun) {
            zeroRun = true;
            zeroSince = now;
        }
        return now - zeroSince >= timeoutNanos;
    }

    private static boolean allZero(TelemetryFrame frame) {
        return frame.gas() == 0 && frame.brake() == 0 && frame.fuel() == 0
                && frame.gearRaw() == 0 && frame.rpm() == 0 && frame.steeringRaw() == 0
                && frame.speedKmh() == 0;
    }
}
