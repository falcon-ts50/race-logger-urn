package io.github.falconts50.racelogger.application;

import io.github.falconts50.racelogger.application.diagnostics.CaptureDiagnostics;
import io.github.falconts50.racelogger.domain.TelemetryFrame;

public record RecordingStatus(State state, String recordingId, long samples,
                              long estimatedGaps, long discontinuities, long unstableReads,
                              double elapsedSeconds, String message, TelemetryFrame latest,
                              CaptureDiagnostics diagnostics) {
    public enum State { IDLE, STARTING, RECORDING, STOPPING, COMPLETED, FAILED }
    public static RecordingStatus idle() {
        return new RecordingStatus(State.IDLE, null, 0, 0, 0, 0, 0, "Ready", null,
                CaptureDiagnostics.empty());
    }
}
