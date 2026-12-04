package io.github.falconts50.racelogger.infrastructure.analysis;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.CancellationException;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class PrimaryControlsTest {
    @TempDir Path directory;
    private static final String HEADER = "elapsed_ns,packet_id,gas,brake,fuel,gear_raw,rpm,steering_raw,speed_kmh\n";

    @Test
    void joinsRealControlsRatherThanInterpolatingAcrossReleaseOrRecordingGaps() throws Exception {
        var path = directory.resolve("recording.csv");
        Files.writeString(path, HEADER + "10000000,1,0,1,15,2,5000,0.1,80\n"
                + "20000000,2,0,0,15,2,5000,-0.1,79\n"
                + "50000000,3,0,0.5,15,2,5000,0,78\n");
        var index = PrimaryAnalysisRows.index(path, Files.size(path), () -> false);
        try (var controls = index.controls(path, 0, () -> false)) {
            assertThat(controls.nearest(0)[3]).isEqualTo(1);  // Inclusive 10 ms.
            assertThat(controls.nearest(0.015)[3]).isEqualTo(1);   // Tie favours earlier pedal state.
            assertThat(controls.nearest(0.016)[3]).isZero();
            assertThat(controls.nearest(0.030000001)).isNull();
            assertThat(controls.nearest(0.050)[3]).isEqualTo(.5);
            assertThat(controls.nearest(0.061)).isNull();
        }
    }

    @Test
    void canSeekLateInLongRecordingAndCancelSequentialScans() throws Exception {
        var path = directory.resolve("long.csv");
        try (var writer = Files.newBufferedWriter(path)) {
            writer.write(HEADER);
            for (int i = 0; i < 6000; i++) {
                writer.write(i * 3_000_000L + "," + i + ",0,0,15,2,5000,0,80\n");
            }
        }
        var index = PrimaryAnalysisRows.index(path, Files.size(path), () -> false);
        try (var controls = index.controls(path, 16.2, () -> false)) {
            assertThat(controls.nearest(16.201)[0]).isEqualTo(16.2);
        }
        var checks = new AtomicInteger();
        try (var controls = index.controls(path, 0, () -> checks.incrementAndGet() >= 2)) {
            assertThatThrownBy(() -> controls.nearest(17)).isInstanceOf(CancellationException.class);
        }
    }
}
