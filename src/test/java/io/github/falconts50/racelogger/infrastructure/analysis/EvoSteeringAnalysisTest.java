package io.github.falconts50.racelogger.infrastructure.analysis;

import io.github.falconts50.racelogger.domain.SessionMetadata;
import io.github.falconts50.racelogger.domain.TelemetryFrame;
import io.github.falconts50.racelogger.infrastructure.analysis.AnalysisData.SteeringDegreesPoint;
import io.github.falconts50.racelogger.infrastructure.persistence.RecordingCsvFormat;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tools.jackson.databind.json.JsonMapper;

import java.io.BufferedWriter;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;

class EvoSteeringAnalysisTest {
    @TempDir Path temp;

    @Test
    void preservesSignedAnglesAndOtherChannelsWithoutUsingRallySettings() throws Exception {
        var path = temp.resolve("evo.csv");
        try (var writer = Files.newBufferedWriter(path)) {
            writer.write(RecordingCsvFormat.EVO_STEERING.header());
            writer.newLine();
            sample(writer, 0, 10, 0, 0);
            sample(writer, 50, 11, -.2f, -91);
            sample(writer, 100, 12, -.3f, null);
            sample(writer, 150, 13, Float.NaN, 85);
            sample(writer, 450, 14, .25f, 90);
        }
        var reader = new RallyAnalysisReader();
        var metadata = SessionMetadata.unknown().withSimulatorSteering(new SessionMetadata.SteeringSettings(1080, false));
        var data = reader.overview(path, null, () -> false, metadata);
        assertThat(data.steeringDegrees()).containsExactly(
                new SteeringDegreesPoint(0, 0, 0), new SteeringDegreesPoint(.05, -91, 0),
                new SteeringDegreesPoint(.15, 85, 1), new SteeringDegreesPoint(.45, 90, 2));
        assertThat(data.steeringRangeDegrees()).isNull();
        assertThat(data.steering()).hasSize(4);
        var json = JsonMapper.builder().build().valueToTree(data).get("steeringDegrees").get(1);
        assertThat(json.toString()).isEqualTo("[0.05,-91,0]");
        assertThat(RallyAnalysisReader.historyChannels(path, null, () -> false).nativeWheelSpeeds()).isTrue();
        assertThat(reader.detail(path, null, 0, () -> false).wheels()).hasSize(5);
        assertThat(reader.pedals(path, 0, .45, () -> false).samples()).hasSize(5);
    }

    @Test
    void rejectsFrozenZeroChannelAndNeverBridgesMissingOrCorruptSamples() throws Exception {
        var path = temp.resolve("evo.csv");
        try (var writer = Files.newBufferedWriter(path)) {
            writer.write(RecordingCsvFormat.EVO_STEERING.header());
            writer.newLine();
            sample(writer, 0, 1, 0, 0);
            sample(writer, 50, 2, .5f, 0);
        }
        assertThat(RallyAnalysisReader.read(path, null, () -> false).steeringDegrees()).isEmpty();
        try (var writer = Files.newBufferedWriter(path)) {
            writer.write(RecordingCsvFormat.EVO_STEERING.header());
            writer.newLine();
            sample(writer, 0, 1, .2f, 72);
            sample(writer, 300, 1, .2f, 72);
            sample(writer, 310, 2, .3f, 90);
            sample(writer, 320, 3, 0, 123);
            sample(writer, 330, 4, .4f, 150);
        }
        Files.writeString(path, Files.readString(path).replace(",123\n", ",invalid\n").replace(",123\r\n", ",invalid\r\n"));
        assertThat(RallyAnalysisReader.read(path, null, () -> false).steeringDegrees()).containsExactly(
                new SteeringDegreesPoint(0, 72, 0), new SteeringDegreesPoint(.31, 90, 1),
                new SteeringDegreesPoint(.33, 150, 2));
    }

    @Test
    void keepsEveryHudChangeAndSpanEndInsideOneFormerSamplingInterval() throws Exception {
        var path = temp.resolve("reversal.csv");
        try (var writer = Files.newBufferedWriter(path)) {
            writer.write(RecordingCsvFormat.EVO_STEERING.header());
            writer.newLine();
            sample(writer, 0, 1, -.02f, -7);
            sample(writer, 3, 1, -.01f, -7);
            sample(writer, 12, 2, 0, 0);
            sample(writer, 28, 3, .08f, 22);
            sample(writer, 31, 3, .04f, 22);
            sample(writer, 44, 4, -.02f, -7);
            sample(writer, 47, 4, -.02f, -7);
            sample(writer, 50, 5, -.02f, null);
            sample(writer, 53, 6, -.02f, -7);
            sample(writer, 3_600_000, 7, .1f, 27);
        }
        var index = PrimaryAnalysisRows.index(path, Files.size(path), () -> false);
        assertThat(index.steeringDegrees()).containsExactly(
                new SteeringDegreesPoint(0, -7, 0), new SteeringDegreesPoint(.012, 0, 0),
                new SteeringDegreesPoint(.028, 22, 0), new SteeringDegreesPoint(.044, -7, 0),
                new SteeringDegreesPoint(.047, -7, 0), new SteeringDegreesPoint(.053, -7, 1),
                new SteeringDegreesPoint(3600, 27, 2));
    }

    private static void sample(BufferedWriter writer, int ms, int packet, float input, Integer degrees) throws IOException {
        var hud = new TelemetryFrame.EvoDiagnostics(packet, 2, 0, ms, 0, 0, 0, 1,
                false, false, false, 0, true, 0, 0, 0, 0, 0, 0);
        RecordingCsvFormat.EVO_STEERING.write(writer, ms * 1_000_000L,
                new TelemetryFrame(ms, .5f, 0, 20, 2, 1200, input, 10, null, hud, null, degrees));
    }
}
