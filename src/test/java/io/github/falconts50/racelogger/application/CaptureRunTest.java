package io.github.falconts50.racelogger.application;

import io.github.falconts50.racelogger.configuration.CaptureSettings;
import io.github.falconts50.racelogger.domain.TelemetryFrame;
import org.junit.jupiter.api.Test;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class CaptureRunTest {
    @Test
    void accountsForWrapDuplicatesGapsAndDiscontinuitiesSeparately() {
        var run = new CaptureRun(new CaptureSettings(CaptureSettings.TimerMode.JAVA_PARK, 500, 8, 0));
        run.begin(1000);
        assertThat(run.accept(frame(-1), 1100)).isTrue();
        assertThat(run.accept(frame(0), 1200)).isTrue();
        assertThat(run.accept(frame(0), 1300)).isFalse();
        assertThat(run.accept(null, 1400)).isFalse();
        assertThat(run.accept(frame(3), 1500)).isTrue();
        assertThat(run.accept(frame(1), 1600)).isTrue();
        run.end(2000);
        var status = run.snapshot(RecordingStatus.State.COMPLETED, UUID.randomUUID(), "", null, 3000);
        assertThat(status.estimatedGaps()).isEqualTo(2);
        assertThat(status.discontinuities()).isEqualTo(1);
        assertThat(status.unstableReads()).isEqualTo(1);
        assertThat(status.diagnostics().capturedSamples()).isEqualTo(4);
        assertThat(status.diagnostics().sampleIntervalTiming().count()).isEqualTo(3);
        assertThat(status.elapsedSeconds()).isEqualTo(0.000001);
    }

    @Test
    void countsOnlySustainedLiveZeroRunsWithoutChangingSamplesOrCountingMenuTime() {
        var run = new CaptureRun(new CaptureSettings(CaptureSettings.TimerMode.JAVA_PARK, 500, 8, 0));
        run.begin(100);
        for (int i = 0; i <= 6; i++) run.accept(zero(i), 100 + i * 100_000_000L);
        assertThat(run.accept(zero(6), 700_000_100L)).isFalse();
        run.resume(5_000_000_100L);
        for (int i = 0; i <= 5; i++) run.accept(zero(i + 7), 5_000_000_100L + i * 100_000_000L);
        var status = run.snapshot(RecordingStatus.State.COMPLETED, UUID.randomUUID(), "", null, 6_000_000_100L);
        var quality = status.diagnostics().zeroPhysics();
        assertThat(quality.frames()).isEqualTo(13);
        assertThat(quality.sustainedRuns()).isEqualTo(2);
        assertThat(quality.longestStartNanos()).isZero();
        assertThat(quality.longestDurationNanos()).isEqualTo(600_000_000L);
        assertThat(status.diagnostics().capturedSamples()).isEqualTo(13);
        assertThat(status.diagnostics().queueDrops()).isZero();
    }

    @Test
    void packetGapsStallsAndStationaryEngineDoNotCreateFalseWarnings() {
        var run = new CaptureRun(new CaptureSettings(CaptureSettings.TimerMode.JAVA_PARK, 500, 8, 0));
        run.begin(0);
        run.accept(frame(0), 0);
        assertThat(run.snapshot(RecordingStatus.State.RECORDING, null, "", null, 0)
                .diagnostics().zeroPhysics()).isNull();
        for (int i = 1; i < 13; i++) {
            var f = zero(i > 3 ? i + 1 : i);
            if (i == 7) f = new TelemetryFrame(f.packetId(), 0, 0, 0, 0, 900, 0, 0, null, f.evoDiagnostics());
            run.accept(f, i * 100_000_000L + (i >= 10 ? 1_000_000_000L : 0));
        }
        var quality = run.snapshot(RecordingStatus.State.RECORDING, null, "", null, 3_000_000_000L)
                .diagnostics().zeroPhysics();
        assertThat(quality.frames()).isEqualTo(11);
        assertThat(quality.sustainedRuns()).isZero();
        assertThat(quality.longestDurationNanos()).isEqualTo(200_000_000L);
    }

    private TelemetryFrame zero(int id) {
        var evo = new TelemetryFrame.EvoDiagnostics(id, 2, 0, 0, 0, 0, 0, 0, false, false,
                false, 0, false, 0, 0, 0, 0, 0, 0);
        return new TelemetryFrame(id, 0, 0, 0, 0, 0, 0, 0, null, evo);
    }

    private TelemetryFrame frame(int id) {
        return new TelemetryFrame(id, 0, 0, 20, 1, 1000, 0, 5);
    }
}
