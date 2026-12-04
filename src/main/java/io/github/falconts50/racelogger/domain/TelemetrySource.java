package io.github.falconts50.racelogger.domain;

import java.io.IOException;

/** Owned by one collector thread, including open/read/close. */
public interface TelemetrySource extends AutoCloseable {
    enum SessionState { UNKNOWN, LIVE, INACTIVE }

    /** Explicit simulator status when available. UNKNOWN uses the legacy physics-based session detector. */
    default SessionState sessionState() { return SessionState.UNKNOWN; }

    /** Null denotes no consistent live snapshot. */
    TelemetryFrame read() throws IOException;

    /** Optional session labels, read once on the owning thread before capture, outside the polling loop. */
    default SessionMetadata metadata() { return SessionMetadata.unknown(); }

    @Override void close() throws IOException;
}
