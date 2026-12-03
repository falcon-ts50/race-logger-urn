package io.github.falconts50.racelogger.application.diagnostics;

import io.github.falconts50.racelogger.application.RecordingStatus;
import io.github.falconts50.racelogger.configuration.CaptureSettings;

import java.time.Instant;

/** Versioned, immutable sidecar for one closed CSV. Timestamps are serialized as UTC ISO-8601. */
public record SessionDiagnostics(int schemaVersion, String recordingId, Trigger trigger,
                                 Instant requestedAt, Instant startedAt, Instant endedAt,
                                 TerminationReason terminationReason, CaptureSettings settings,
                                 RecordingStatus recording) {
    public enum Trigger { MANUAL, AUTOMATIC }

    public enum TerminationReason {
        MANUAL_STOP, SESSION_ENDED, STALE_SOURCE, SOURCE_UNAVAILABLE, TIME_LIMIT,
        CAPTURE_FAILED, APPLICATION_SHUTDOWN, DIAGNOSTICS_FAILED
    }
}
