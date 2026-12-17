package io.github.falconts50.racelogger.domain;

import java.io.IOException;

/** Owned by one collector thread, including open/read/close. */
public interface TelemetrySource extends AutoCloseable {
    enum SessionState {
        UNKNOWN, LIVE, MENU, SUSPENDED, INACTIVE;

        public boolean isSuspended() {
            return this == MENU || this == SUSPENDED;
        }
    }

    /** MENU is a game menu/replay: preserve brief returns, but eventually finalize an idle file.
     * SUSPENDED is an in-session pause: preserve the same file for a longer interval.
     * INACTIVE means the source has definitively ended. UNKNOWN uses the legacy physics detector. */
    default SessionState sessionState() { return SessionState.UNKNOWN; }

    /** Null denotes no consistent live snapshot. */
    TelemetryFrame read() throws IOException;

    /** Optional session labels, read once on the owning thread before capture, outside the polling loop. */
    default SessionMetadata metadata() { return SessionMetadata.unknown(); }

    @Override void close() throws IOException;
}
