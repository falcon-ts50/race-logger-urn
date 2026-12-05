package io.github.falconts50.racelogger.application;

import io.github.falconts50.racelogger.domain.TelemetrySource;
import io.github.falconts50.racelogger.domain.TelemetrySourceFactory;
import io.github.falconts50.racelogger.domain.TelemetryUnavailableException;

import java.io.IOException;
import java.time.Duration;

/** One monitor-thread mapping and independent debounce history per simulator. */
final class IdleSimulatorProbe implements AutoCloseable {
    enum Activity { ABSENT, IDLE, DETECTING, CONFIRMED }

    private static final long RETRY_NANOS = Duration.ofSeconds(1).toNanos();
    private static final long STALE_NANOS = Duration.ofSeconds(2).toNanos();
    final TelemetrySourceFactory factory;
    private final long confirmationNanos;
    private SessionStartDetector detector;
    private TelemetrySource source;
    private boolean tried, hasPacket;
    private int lastPacket;
    private long lastAttempt, lastChange;

    IdleSimulatorProbe(TelemetrySourceFactory factory, long confirmationNanos) {
        this.factory = factory;
        this.confirmationNanos = confirmationNanos;
    }

    Activity poll(long now) throws IOException {
        if (source == null) {
            if (tried && now - lastAttempt < RETRY_NANOS) return Activity.ABSENT;
            tried = true;
            lastAttempt = now;
            try {
                source = factory.openProbe();
            } catch (TelemetryUnavailableException absent) {
                return Activity.ABSENT;
            }
            detector = new SessionStartDetector(confirmationNanos);
            hasPacket = false;
            lastChange = now;
        }

        var frame = source.read();
        var sessionState = source.sessionState();
        if (frame != null && (!hasPacket || frame.packetId() != lastPacket)) {
            hasPacket = true;
            lastPacket = frame.packetId();
            lastChange = now;
        }
        if (detector.observe(sessionState == TelemetrySource.SessionState.INACTIVE ? null : frame, now))
            return Activity.CONFIRMED;
        if (now - lastChange >= STALE_NANOS) {
            // A stale reader must release its handle so the game can replace the named mapping.
            close();
        }
        return detector.detecting() ? Activity.DETECTING : Activity.IDLE;
    }

    @Override public void close() throws IOException {
        var owned = source;
        source = null;
        if (owned != null) owned.close();
    }
}
