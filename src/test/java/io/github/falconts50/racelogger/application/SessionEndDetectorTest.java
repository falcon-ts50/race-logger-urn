package io.github.falconts50.racelogger.application;

import io.github.falconts50.racelogger.domain.TelemetryFrame;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class SessionEndDetectorTest {
    private static final long SECOND = 1_000_000_000L;
    private static final TelemetryFrame ZERO = new TelemetryFrame(1, 0, 0, 0, 0, 0, 0, 0);
    private static final TelemetryFrame MOVING = new TelemetryFrame(2, 0, 0, 20, 3, 3000, 0, 80);
    private static final TelemetryFrame STOPPED = new TelemetryFrame(3, 0, 0, 20, 1, 1000, 0, 0);

    @Test
    void requiresPriorActivityAndSustainedAllZeroFrames() {
        var detector = new SessionEndDetector(5 * SECOND);
        assertThat(detector.ended(ZERO, 0)).isFalse();
        assertThat(detector.ended(ZERO, 10 * SECOND)).isFalse();
        assertThat(detector.ended(MOVING, 11 * SECOND)).isFalse();
        assertThat(detector.ended(STOPPED, 12 * SECOND)).isFalse();
        assertThat(detector.ended(ZERO, 13 * SECOND)).isFalse();
        assertThat(detector.ended(STOPPED, 17 * SECOND)).isFalse();
        assertThat(detector.ended(ZERO, 18 * SECOND)).isFalse();
        assertThat(detector.ended(ZERO, 22 * SECOND)).isFalse();
        assertThat(detector.ended(ZERO, 23 * SECOND)).isTrue();
    }

    @Test
    void abortedCountdownEndsEvenWhenTheCarNeverMoved() {
        var detector = new SessionEndDetector(5 * SECOND);
        assertThat(detector.ended(STOPPED, 0)).isFalse();
        assertThat(detector.ended(ZERO, SECOND)).isFalse();
        assertThat(detector.ended(ZERO, 5 * SECOND)).isFalse();
        assertThat(detector.ended(ZERO, 6 * SECOND)).isTrue();
    }

    @Test
    void confirmedProbeActivityArmsEndDetectionBeforeAnyCollectorActivity() {
        var detector = new SessionEndDetector(5 * SECOND, true);
        assertThat(detector.ended(ZERO, 0)).isFalse();
        assertThat(detector.ended(ZERO, 4 * SECOND)).isFalse();
        assertThat(detector.ended(ZERO, 5 * SECOND)).isTrue();
    }

    @Test
    void slowMovingCarWithEngineOffArmsEndDetection() {
        var detector = new SessionEndDetector(5 * SECOND);
        var rolling = new TelemetryFrame(4, 0, 0, 20, 1, 0, 0, 2);
        assertThat(detector.ended(rolling, 0)).isFalse();
        assertThat(detector.ended(ZERO, SECOND)).isFalse();
        assertThat(detector.ended(ZERO, 6 * SECOND)).isTrue();
    }

    @Test
    void invalidActivityDoesNotArmEndDetection() {
        var detector = new SessionEndDetector(5 * SECOND);
        var invalid = new TelemetryFrame(4, 0, 0, 20, 1, 1000, 0, Float.NaN);
        assertThat(detector.ended(invalid, 0)).isFalse();
        assertThat(detector.ended(ZERO, SECOND)).isFalse();
        assertThat(detector.ended(ZERO, 10 * SECOND)).isFalse();
    }

    @Test
    void zeroTimeoutDisablesHeuristic() {
        var detector = new SessionEndDetector(0);
        detector.ended(MOVING, 0);
        detector.ended(ZERO, SECOND);
        assertThat(detector.ended(ZERO, 100 * SECOND)).isFalse();
    }
}
