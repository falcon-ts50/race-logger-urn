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

    private TelemetryFrame frame(int id) {
        return new TelemetryFrame(id, 0, 0, 20, 1, 1000, 0, 5);
    }
}
