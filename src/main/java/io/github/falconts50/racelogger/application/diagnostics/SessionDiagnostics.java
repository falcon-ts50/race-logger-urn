package io.github.falconts50.racelogger.application.diagnostics;

import io.github.falconts50.racelogger.application.RecordingStatus;
import io.github.falconts50.racelogger.configuration.CaptureSettings;
import io.github.falconts50.racelogger.infrastructure.persistence.RecordingDescriptor;

import java.time.Instant;

/** Versioned, immutable sidecar for one closed CSV. Timestamps are serialized as UTC ISO-8601. */
public record SessionDiagnostics(int schemaVersion, String recordingId, Trigger trigger,
                                 Instant requestedAt, Instant startedAt, Instant endedAt,
                                 TerminationReason terminationReason, CaptureSettings settings,
                                 RecordingStatus recording, RecordingDescriptor recordingFile) {
    /** Compatibility constructor for schema-v1 diagnostics and fixtures without a file descriptor. */
    public SessionDiagnostics(int schemaVersion, String recordingId, Trigger trigger, Instant requestedAt,
                              Instant startedAt, Instant endedAt, TerminationReason terminationReason,
                              CaptureSettings settings, RecordingStatus recording) {
        this(schemaVersion, recordingId, trigger, requestedAt, startedAt, endedAt, terminationReason,
                settings, recording, null);
    }

    public enum Trigger { MANUAL, AUTOMATIC }

    public enum TerminationReason {
        MANUAL_STOP, SESSION_ENDED, STALE_SOURCE, SOURCE_UNAVAILABLE, TIME_LIMIT,
        CAPTURE_FAILED, APPLICATION_SHUTDOWN, DIAGNOSTICS_FAILED
    }
}
