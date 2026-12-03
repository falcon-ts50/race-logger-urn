package io.github.falconts50.racelogger.application;

import io.github.falconts50.racelogger.domain.TelemetryFrame;

/** Experimental fallback until the simulator's graphics/session status is decoded. */
final class SessionEndDetector {
    private final long timeoutNanos;
    private final long resumeConfirmationNanos;
    private boolean hasBeenActive;
    private boolean zeroRun;
    private long zeroSince;
    private int resumeObservations;
    private int lastResumePacket;
    private long resumeSince;
    private long lastResumeAt;

    SessionEndDetector(long timeoutNanos) {
        this(timeoutNanos, false);
    }

    SessionEndDetector(long timeoutNanos, boolean confirmedActivity) {
        this(timeoutNanos, 300_000_000L, confirmedActivity);
    }

    SessionEndDetector(long timeoutNanos, long resumeConfirmationNanos, boolean confirmedActivity) {
        if (timeoutNanos < 0 || resumeConfirmationNanos <= 0)
            throw new IllegalArgumentException("Nonnegative end timeout and positive resume confirmation required");
        this.timeoutNanos = timeoutNanos;
        this.resumeConfirmationNanos = resumeConfirmationNanos;
        this.hasBeenActive = confirmedActivity;
    }

    boolean ended(TelemetryFrame frame, long now) {
        if (timeoutNanos == 0) return false;
        if (SessionActivity.isActive(frame)) hasBeenActive = true;
        if (!hasBeenActive) return false;
        if (frame == null || !finite(frame)) {
            resumeObservations = 0;
            return false;
        }
        if (!allZero(frame)) {
            if (zeroRun) confirmResumption(frame.packetId(), now);
            // Never end on a nonzero sample while a real resumption may be in progress.
            return false;
        }
        resumeObservations = 0;
        if (!zeroRun) {
            zeroRun = true;
            zeroSince = now;
        }
        return now - zeroSince >= timeoutNanos;
    }

    private void confirmResumption(int packetId, long now) {
        long delta = Integer.toUnsignedLong(packetId - lastResumePacket);
        if (resumeObservations != 0 && (delta == 0 || delta > 10_000
                || now - lastResumeAt > resumeConfirmationNanos)) {
            resumeObservations = 0;
        }
        if (resumeObservations++ == 0) resumeSince = now;
        lastResumePacket = packetId;
        lastResumeAt = now;
        if (resumeObservations >= 3 && now - resumeSince >= resumeConfirmationNanos) {
            zeroRun = false;
            resumeObservations = 0;
        }
    }

    private static boolean finite(TelemetryFrame frame) {
        return Float.isFinite(frame.gas()) && Float.isFinite(frame.brake()) && Float.isFinite(frame.fuel())
                && Float.isFinite(frame.steeringRaw()) && Float.isFinite(frame.speedKmh());
    }

    private static boolean allZero(TelemetryFrame frame) {
        return frame.gas() == 0 && frame.brake() == 0 && frame.fuel() == 0
                && frame.gearRaw() == 0 && frame.rpm() == 0 && frame.steeringRaw() == 0
                && frame.speedKmh() == 0;
    }
}
