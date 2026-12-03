package io.github.falconts50.racelogger.application;

import io.github.falconts50.racelogger.domain.TelemetryFrame;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class SessionStartDetectorTest {
    private static final long MILLIS = 1_000_000L;
    private static final long CONFIRMATION = 300 * MILLIS;

    @Test
    void startsForStationaryEngineOnlyAfterSustainedFreshPackets() {
        var detector = new SessionStartDetector(CONFIRMATION);
        assertThat(detector.detecting()).isFalse();
        assertThat(detector.observe(idling(10), 0)).isFalse();
        assertThat(detector.detecting()).isTrue();
        assertThat(detector.observe(idling(11), 100 * MILLIS)).isFalse();
        assertThat(detector.observe(idling(12), 200 * MILLIS)).isFalse();
        assertThat(detector.observe(idling(13), 300 * MILLIS)).isTrue();
    }

    @Test
    void requiresMultipleObservationsEvenWhenConfirmationTimeHasPassed() {
        var detector = new SessionStartDetector(CONFIRMATION);
        assertThat(detector.observe(idling(1), 0)).isFalse();
        assertThat(detector.observe(idling(2), 400 * MILLIS)).isFalse();
        assertThat(detector.observe(idling(3), 500 * MILLIS)).isTrue();
    }

    @Test
    void startsForMovingCarWithEngineOff() {
        var detector = new SessionStartDetector(CONFIRMATION);
        assertThat(detector.observe(moving(1), 0)).isFalse();
        assertThat(detector.observe(moving(2), 100 * MILLIS)).isFalse();
        assertThat(detector.observe(moving(3), 200 * MILLIS)).isFalse();
        assertThat(detector.observe(moving(4), 300 * MILLIS)).isTrue();
    }

    @Test
    void frozenActiveFrameDoesNotStartOrRetainConfirmation() {
        var detector = new SessionStartDetector(CONFIRMATION);
        assertThat(detector.observe(idling(1), 0)).isFalse();
        assertThat(detector.observe(idling(2), 100 * MILLIS)).isFalse();
        assertThat(detector.observe(idling(2), 500 * MILLIS)).isFalse();
        assertThat(detector.detecting()).isFalse();
        assertThat(detector.observe(idling(2), 1_000 * MILLIS)).isFalse();
        assertThat(detector.observe(idling(2), 2_000 * MILLIS)).isFalse();
        assertThat(detector.observe(idling(3), 2_100 * MILLIS)).isFalse();
        assertThat(detector.observe(idling(4), 2_200 * MILLIS)).isFalse();
        assertThat(detector.observe(idling(5), 2_300 * MILLIS)).isFalse();
        assertThat(detector.observe(idling(6), 2_400 * MILLIS)).isTrue();
    }

    @Test
    void advancingMenuFramesDoNotStart() {
        var detector = new SessionStartDetector(CONFIRMATION);
        // Fuel and inputs alone are not evidence of an active session.
        assertThat(detector.observe(inactive(1), 0)).isFalse();
        assertThat(detector.observe(inactive(2), 500 * MILLIS)).isFalse();
        assertThat(detector.observe(inactive(3), 1_000 * MILLIS)).isFalse();
        assertThat(detector.detecting()).isFalse();
    }

    @Test
    void inactiveOrInconsistentFrameRestartsConfirmation() {
        var detector = new SessionStartDetector(CONFIRMATION);
        detector.observe(idling(1), 0);
        detector.observe(idling(2), 100 * MILLIS);
        assertThat(detector.observe(inactive(3), 300 * MILLIS)).isFalse();
        assertThat(detector.detecting()).isFalse();
        assertThat(detector.observe(idling(4), 400 * MILLIS)).isFalse();
        detector.observe(idling(5), 500 * MILLIS);
        assertThat(detector.observe(null, 700 * MILLIS)).isFalse();
        assertThat(detector.detecting()).isFalse();
        assertThat(detector.observe(idling(6), 800 * MILLIS)).isFalse();
        assertThat(detector.observe(idling(7), 900 * MILLIS)).isFalse();
        assertThat(detector.observe(idling(8), 1_000 * MILLIS)).isFalse();
        assertThat(detector.observe(idling(9), 1_100 * MILLIS)).isTrue();
    }

    @Test
    void nonFiniteChannelsCannotStartEvenWithPositiveRpm() {
        var invalidFrames = List.of(
                new TelemetryFrame(3, Float.NaN, 0, 20, 1, 1000, 0, 0),
                new TelemetryFrame(3, 0, Float.POSITIVE_INFINITY, 20, 1, 1000, 0, 0),
                new TelemetryFrame(3, 0, 0, Float.NaN, 1, 1000, 0, 0),
                new TelemetryFrame(3, 0, 0, 20, 1, 1000, Float.NEGATIVE_INFINITY, 0),
                new TelemetryFrame(3, 0, 0, 20, 1, 1000, 0, Float.NaN),
                new TelemetryFrame(3, 0, 0, 20, 1, 1000, 0, Float.POSITIVE_INFINITY));
        for (var invalid : invalidFrames) {
            var detector = new SessionStartDetector(CONFIRMATION);
            detector.observe(idling(1), 0);
            detector.observe(idling(2), 100 * MILLIS);
            assertThat(detector.observe(invalid, 300 * MILLIS)).as("invalid frame %s", invalid).isFalse();
            assertThat(detector.detecting()).isFalse();
        }
    }

    @Test
    void acceptsUnsignedPacketWrap() {
        var detector = new SessionStartDetector(CONFIRMATION);
        assertThat(detector.observe(idling(-2), 0)).isFalse();
        assertThat(detector.observe(idling(-1), 100 * MILLIS)).isFalse();
        assertThat(detector.observe(idling(0), 200 * MILLIS)).isFalse();
        assertThat(detector.observe(idling(1), 300 * MILLIS)).isTrue();
    }

    @Test
    void packetResetAndLargeForwardJumpCannotCompleteAnOldCandidate() {
        for (int changedId : new int[] {1, 30_000}) {
            var detector = new SessionStartDetector(CONFIRMATION);
            detector.observe(idling(10_000), 0);
            detector.observe(idling(10_001), 100 * MILLIS);
            assertThat(detector.observe(idling(changedId), 300 * MILLIS)).isFalse();
            assertThat(detector.detecting()).isFalse();
            assertThat(detector.observe(idling(changedId + 1), 400 * MILLIS)).isFalse();
            assertThat(detector.observe(idling(changedId + 2), 500 * MILLIS)).isFalse();
            assertThat(detector.observe(idling(changedId + 3), 600 * MILLIS)).isFalse();
            assertThat(detector.observe(idling(changedId + 4), 700 * MILLIS)).isTrue();
        }
    }

    private static TelemetryFrame idling(int id) {
        return new TelemetryFrame(id, 0, 0, 20, 1, 1000, 0, 0);
    }

    private static TelemetryFrame moving(int id) {
        return new TelemetryFrame(id, 0, 0, 20, 1, 0, 0, 2);
    }

    private static TelemetryFrame inactive(int id) {
        return new TelemetryFrame(id, 0.4f, 0.7f, 20, 1, 0, 0.2f, 0);
    }
}
