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
        assertThat(detector.ended(idling(4), 17 * SECOND + 100_000_000L)).isFalse();
        assertThat(detector.ended(idling(5), 17 * SECOND + 300_000_000L)).isFalse();
        assertThat(detector.ended(ZERO, 18 * SECOND)).isFalse();
        assertThat(detector.ended(ZERO, 22 * SECOND)).isFalse();
        assertThat(detector.ended(ZERO, 23 * SECOND)).isTrue();
    }

    @Test
    void sixFrameNonzeroGlitchNearTheDeadlineDoesNotRestartTheZeroTimeout() {
        var detector = new SessionEndDetector(5 * SECOND, 300_000_000L, true);
        assertThat(detector.ended(ZERO, 0)).isFalse();
        assertThat(detector.ended(ZERO, 4_940_000_000L)).isFalse();
        for (int i = 0; i < 6; i++) {
            assertThat(detector.ended(idling(10 + i), 4_950_000_000L + i * 3_000_000L)).isFalse();
        }
        assertThat(detector.ended(ZERO, 4_968_000_000L)).isFalse();
        assertThat(detector.ended(ZERO, 5 * SECOND)).isTrue();
    }

    @Test
    void freshResumptionAcrossTheDeadlinePreventsEndingAndResetsAfterConfirmation() {
        var detector = new SessionEndDetector(5 * SECOND, 300_000_000L, true);
        detector.ended(ZERO, 0);
        for (int i = 0; i < 5; i++) {
            assertThat(detector.ended(idling(10 + i), 4_950_000_000L + i * 100_000_000L)).isFalse();
        }
        assertThat(detector.ended(ZERO, 5_400_000_000L)).isFalse();
        assertThat(detector.ended(ZERO, 10_399_000_000L)).isFalse();
        assertThat(detector.ended(ZERO, 10_400_000_000L)).isTrue();
    }

    @Test
    void repeatedNonzeroPacketCannotConfirmResumption() {
        var detector = new SessionEndDetector(5 * SECOND, 300_000_000L, true);
        detector.ended(ZERO, 0);
        for (int i = 0; i < 8; i++) {
            assertThat(detector.ended(idling(10), 4_950_000_000L + i * 100_000_000L)).isFalse();
        }
        assertThat(detector.ended(ZERO, 5_800_000_000L)).isTrue();
    }

    @Test
    void separatedNonzeroObservationsDoNotConfirmContinuousResumption() {
        var detector = new SessionEndDetector(5 * SECOND, 300_000_000L, true);
        detector.ended(ZERO, 0);
        assertThat(detector.ended(idling(10), 4_950_000_000L)).isFalse();
        assertThat(detector.ended(idling(11), 5_350_000_000L)).isFalse();
        assertThat(detector.ended(idling(12), 5_750_000_000L)).isFalse();
        assertThat(detector.ended(ZERO, 5_800_000_000L)).isTrue();
    }

    @Test
    void configuredLongerConfirmationDoesNotTreatAHalfSecondBurstAsResumption() {
        var detector = new SessionEndDetector(5 * SECOND, SECOND, true);
        detector.ended(ZERO, 0);
        for (int i = 0; i <= 5; i++) {
            assertThat(detector.ended(idling(10 + i), 4_950_000_000L + i * 100_000_000L)).isFalse();
        }
        assertThat(detector.ended(ZERO, 5_500_000_000L)).isTrue();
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
        var detector = new SessionEndDetector(0, 300_000_000L, true);
        detector.ended(MOVING, 0);
        detector.ended(ZERO, SECOND);
        assertThat(detector.ended(ZERO, 100 * SECOND)).isFalse();
    }

    private static TelemetryFrame idling(int id) {
        return new TelemetryFrame(id, 0, 0, 20, 1, 1000, 0, 0);
    }
}
