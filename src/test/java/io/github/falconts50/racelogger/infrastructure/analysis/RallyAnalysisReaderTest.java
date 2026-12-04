package io.github.falconts50.racelogger.infrastructure.analysis;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Base64;
import java.util.concurrent.CancellationException;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class RallyAnalysisReaderTest {
    private static final String HEADER = "elapsed_ns,packet_id,gas,brake,fuel,gear_raw,rpm,steering_raw,speed_kmh\r\n";
    private static final String PROBE_HEADER = "recording_elapsed_ns,reference_packet_id,page,read_start_elapsed_ns,"
            + "read_end_elapsed_ns,candidate_packet_before,candidate_packet_after,packet_stable,byte_count,raw_base64\n";
    @TempDir Path temp;

    @Test
    void boundsPrimaryOutputAndPreservesShortPedalPeaksAndTimeGaps() throws Exception {
        var primary = temp.resolve("primary.csv");
        var input = new StringBuilder(HEADER);
        for (int i = 0; i < 30_000; i++) {
            long time = i * 1_000_000L + (i >= 20_000 ? 1_000_000_000L : 0);
            input.append(time).append(",1,0,").append(i == 7501 ? 1 : 0).append(",0,1,1400,0,18\r\n");
        }
        Files.writeString(primary, input);
        var data = RallyAnalysisReader.read(primary, null, () -> false);
        assertThat(data.samples()).hasSizeLessThanOrEqualTo(8192);
        assertThat(data.samples()).anyMatch(p -> p[0] == 7.501 && p[3] == 1.0);
        assertThat(data.samples().getFirst()).containsExactly(0, 18, 0, 0, 0);
        assertThat(data.samples().getLast()).containsExactly(30.999, 18, 0, 0, 1);
        assertThat(data.durationSeconds()).isEqualTo(30.999);
        assertThat(data.trajectory()).isEmpty();
    }

    @Test
    void splitsOnlyImplausibleDisplacementAndAlignsOnMonotonicPageReadTimes() throws Exception {
        var primary = primary();
        var probe = temp.resolve("probe.csv");
        var input = new StringBuilder(PROBE_HEADER);
        input.append(physics(1_000_000, true, 36, 0.6f));
        input.append(position(2_000_000, 123f, 456f));
        input.append(physics(21_000_000, true, 36, -0.8f));
        input.append(position(22_000_000, 123.2f, 456f));
        input.append(physics(41_000_000, false, 36, 99f));
        input.append(position(42_000_000, 126.6f, 456.2f));
        input.append(physics(61_000_000, true, 36, 0.1f));
        input.append(position(62_000_000, 126.8f, 456.2f));
        input.append(position(172_000_000, 127f, 456.2f)); // physics is too old to supply colour
        Files.writeString(probe, input);

        var data = RallyAnalysisReader.read(primary, probe, () -> false);
        var points = data.trajectory();
        assertThat(points).hasSize(5);
        assertThat(points.getFirst().x()).isZero();
        assertThat(points.getFirst().z()).isZero();
        assertThat(points.getFirst().seconds()).isEqualTo(0.002001);
        assertThat(points.get(1).longitudinal()).isNegative();
        assertThat(points).extracting(AnalysisData.TrackPoint::segment).containsExactly(0, 0, 1, 1, 1);
        assertThat(points.get(2).longitudinal()).isNull();
        assertThat(points.getLast().longitudinal()).isNull();
        var json = JsonMapper.builder().build().valueToTree(points.get(2));
        assertThat(json.isArray()).isTrue();
        assertThat(json.size()).isEqualTo(5);
        assertThat(json.get(3).isNull()).isTrue();
        assertThat(json.get(4).asInt()).isEqualTo(1);
    }

    @Test
    void keepsPrimaryGraphsWhenOptionalProbeIsUnsupportedOrOversized() throws Exception {
        var primary = primary();
        var probe = temp.resolve("probe.csv");
        Files.writeString(probe, PROBE_HEADER + "a".repeat(12_000));
        var data = RallyAnalysisReader.read(primary, probe, () -> false);
        assertThat(data.samples()).hasSize(2);
        assertThat(data.trajectory()).isEmpty();
        assertThat(data.trajectoryNotice()).isNotBlank();
    }

    @Test
    void handlesHeaderOnlyRecordingsAndRejectsUnorderedTime() throws Exception {
        var primary = temp.resolve("old.csv");
        Files.writeString(primary, HEADER);
        assertThat(RallyAnalysisReader.read(primary, null, () -> false).samples()).isEmpty();
        Files.writeString(primary, HEADER + "1,1,0,0,0,1,900,0,18\n0,1,0,0,0,1,900,0,18");
        assertThatThrownBy(() -> RallyAnalysisReader.read(primary, null, () -> false)).isInstanceOf(IOException.class);
    }

    @Test
    void captureStartingDuringOptionalProbeCancelsTheWholeResponse() throws Exception {
        var primary = primary();
        var probe = temp.resolve("probe.csv");
        Files.writeString(probe, PROBE_HEADER + position(1_000_000, 1, 2).repeat(200));
        var checks = new AtomicInteger();
        assertThatThrownBy(() -> RallyAnalysisReader.read(primary, probe, () -> checks.incrementAndGet() == 5))
                .isInstanceOf(CancellationException.class);
    }

    private Path primary() throws IOException {
        return Files.writeString(temp.resolve("primary.csv"), HEADER
                + "0,1,0,0,0,1,1900,0,36\n200000000,2,0,1,0,1,1400,0,36");
    }

    private static String physics(long time, boolean stable, float speed, float longitudinal) {
        var buffer = ByteBuffer.allocate(800).order(ByteOrder.LITTLE_ENDIAN);
        buffer.putFloat(28, speed);
        buffer.putFloat(52, longitudinal);
        return snapshot(time, "physics", stable, buffer.array());
    }

    private static String position(long time, float x, float z) {
        var buffer = ByteBuffer.allocate(1588).order(ByteOrder.LITTLE_ENDIAN);
        buffer.putFloat(256, x);
        buffer.putFloat(264, z);
        return snapshot(time, "graphics", true, buffer.array());
    }

    private static String snapshot(long time, String page, boolean stable, byte[] bytes) {
        return "0,," + page + "," + time + "," + (time + 2000)
                + ",0,0," + stable + "," + bytes.length + "," + Base64.getEncoder().encodeToString(bytes) + "\n";
    }
}
