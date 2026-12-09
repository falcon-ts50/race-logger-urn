package io.github.falconts50.racelogger.infrastructure.analysis;

import io.github.falconts50.racelogger.domain.TelemetryFrame;
import io.github.falconts50.racelogger.infrastructure.persistence.CsvRecordingStore;
import io.github.falconts50.racelogger.infrastructure.persistence.RecordingCsvFormat;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import io.github.falconts50.racelogger.domain.SessionMetadata;
import java.time.Instant;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.data.Offset.offset;

class EvoRecordingAnalysisTest {
    @TempDir Path directory;

    @Test
    void schemaIsDurableBeforeFirstFrameAndRoundTripsNativeWheelSpeeds() throws Exception {
        var store = new CsvRecordingStore(directory.toString());
        var id = UUID.randomUUID();
        var reader = new RallyAnalysisReader();
        try (var writer = store.create(id, Instant.now(), SessionMetadata.unknown(), RecordingCsvFormat.EVO)) {
            assertThat(Files.readAllLines(store.path(id))).containsExactly(RecordingCsvFormat.EVO.header());
            var empty = reader.overview(store.path(id), null, () -> false);
            assertThat(empty.nativeWheelSpeeds()).isTrue();
            assertThat(empty.samples()).isEmpty();
            RecordingCsvFormat.EVO.write(writer, 0, new TelemetryFrame(1, 0, 1, 10, 2, 3500, .5f, 72,
                    new TelemetryFrame.WheelSpeeds(0, -10, 20, Float.NaN)));
            RecordingCsvFormat.EVO.write(writer, 10_000_000, new TelemetryFrame(2, .5f, 0, 10, 2, 3500, .5f, 70));
        }

        // Even a sidecar supplied by the caller must not enable the Rally channel decoder.
        var sidecar = directory.resolve("unrelated-rally-sidecar.csv");
        Files.writeString(sidecar, "not an EVO source");
        var analysis = reader.overview(store.path(id), sidecar, () -> false);
        assertThat(analysis.nativeWheelSpeeds()).isTrue();
        assertThat(analysis.trajectoryNotice()).isNull();
        assertThat(analysis.trajectory()).isEmpty();
        assertThat(analysis.instruments()).isEmpty();
        // No normalized steering column for EVO, even at raw inputs in the range [-1, 1].
        assertThat(analysis.samples().getFirst()).containsExactly(0, 72, 0, 1, 0);
        assertThat(reader.pedals(store.path(id), 0, .01, () -> false).samples().getLast())
                .containsExactly(.01, 70, .5, 0, 0);
        var wheels = reader.detail(store.path(id), sidecar, 0, () -> false).wheels();
        assertThat(wheels).hasSize(2);
        var first = wheels.getFirst();
        assertThat(first.candidates()).isNull();
        assertThat(first.rpm()[0]).isZero();
        assertThat(first.rpm()[1]).isCloseTo(-95.493, offset(.001));
        assertThat(first.rpm()[2]).isCloseTo(190.986, offset(.001));
        assertThat(first.rpm()[3]).isNull();
        assertThat(wheels.getLast().rpm()).containsOnlyNulls();
    }

    @Test
    void diagnosticEvoProfileRoundTripsWithoutBreakingExistingWheelReader() throws Exception {
        var store = new CsvRecordingStore(directory.toString());
        var id = UUID.randomUUID();
        var extra = new TelemetryFrame.EvoDiagnostics(
                25, 2, 4, 10000, 90000, 1.1f, .3f, 4, false, false, true, 5,
                true, -.5f, 0, 1.25f, 150, 0, -50);
        try (var writer = store.create(id, Instant.now(), SessionMetadata.unknown(), RecordingCsvFormat.EVO_DIAGNOSTIC)) {
            RecordingCsvFormat.EVO_DIAGNOSTIC.write(writer, 0, new TelemetryFrame(10, .3f, .7f, 15, 3,
                    5000, .1f, 100, new TelemetryFrame.WheelSpeeds(10, 20, 30, 40), extra));
            RecordingCsvFormat.EVO_DIAGNOSTIC.write(writer, 10_000_000, new TelemetryFrame(11, 0, 0, 15, 3, 5000, .1f, 98));
        }
        var rows = Files.readAllLines(store.path(id));
        assertThat(rows.getFirst().split(",")).hasSize(32);
        assertThat(rows.get(1).split(",", -1)).hasSize(32);
        assertThat(rows.get(2).split(",", -1)).hasSize(32);
        assertThat(RallyAnalysisReader.historyChannels(store.path(id), null, () -> false).nativeWheelSpeeds()).isTrue();
        var result = new RallyAnalysisReader().overview(store.path(id), null, () -> false);
        assertThat(result.nativeWheelSpeeds()).isTrue();
        assertThat(result.samples()).hasSize(2);
        var wheels = new RallyAnalysisReader().detail(store.path(id), null, 0, () -> false).wheels();
        assertThat(wheels).hasSize(2);
        assertThat(wheels.getFirst().rpm()[0]).isCloseTo(95.493, offset(.001));
    }

    @Test
    void denseLateWindowStaysBoundedAndDoesNotUseAnOverviewBucketAsAReading() throws Exception {
        var path = directory.resolve("long.csv");
        try (var out = Files.newBufferedWriter(path)) {
            out.write(RecordingCsvFormat.EVO.header());
            out.newLine();
            for (int i = 0; i <= 30_150; i++) {
                out.write(i * 1_000_000L + "," + i + ",1,0,20,2,2000,0,50," + i + ",0,0,0");
                out.newLine();
            }
        }
        var window = new RallyAnalysisReader().detail(path, null, 25, () -> false);
        assertThat(window.wheels()).isNotEmpty().hasSizeLessThanOrEqualTo(8192);
        assertThat(window.fromSeconds()).isEqualTo(20);
        assertThat(window.toSeconds()).isEqualTo(30);
        assertThat(window.wheels().getFirst().seconds()).isCloseTo(19.97, offset(.002));
        assertThat(window.wheels().getLast().seconds()).isCloseTo(30.03, offset(.002));
        for (var wheel : window.wheels())
            assertThat(wheel.rpm()[0]).isCloseTo(wheel.seconds() * 1000 * 60 / (2 * Math.PI), offset(1e-6));
    }
}
