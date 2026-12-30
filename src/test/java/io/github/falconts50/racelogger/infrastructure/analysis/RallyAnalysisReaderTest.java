package io.github.falconts50.racelogger.infrastructure.analysis;

import io.github.falconts50.racelogger.application.measurement.ProbeSnapshot;
import io.github.falconts50.racelogger.infrastructure.persistence.RecordingCsvFormat;
import io.github.falconts50.racelogger.infrastructure.simulator.acr.RallyChannelCsv;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Base64;
import java.util.concurrent.CancellationException;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.data.Offset.offset;

class RallyAnalysisReaderTest {
    private static final String HEADER = "elapsed_ns,packet_id,gas,brake,fuel,gear_raw,rpm,steering_raw,speed_kmh\r\n";
    private static final String PROBE_HEADER = "recording_elapsed_ns,reference_packet_id,page,read_start_elapsed_ns,"
            + "read_end_elapsed_ns,candidate_packet_before,candidate_packet_after,packet_stable,byte_count,raw_base64\n";
    @TempDir Path temp;

    @Test
    void keepsSingleFrameNeutralAndIgnoresMissingGearAndClearedPhysics() throws Exception {
        var csv = Files.writeString(temp.resolve("shifts.csv"), HEADER
                + "0,1,0,0,10,0,900,0,0\n"
                + "3000000,2,0,0,10,1,900,0,0\n"
                + "6000000,3,0,0,10,2,900,0,0\n"
                + "9000000,4,0,0,10,2,900,0,0\n"
                + "12000000,5,0,0,10,,900,0,0\n"
                + "15000000,6,0,0,10,3,900,0,0\n"
                + "18000000,7,0,0,0,0,0,0,0\n");
        var changes = RallyAnalysisReader.read(csv, null, () -> false).gearChanges();
        assertThat(changes).hasSize(6);
        assertThat(changes.get(0)).containsExactly(0, 0);
        assertThat(changes.get(1)).containsExactly(.003, 1);
        assertThat(changes.get(2)).containsExactly(.006, 2);
        assertThat(changes.get(3)).containsExactly(.012, -1);
        assertThat(changes.get(4)).containsExactly(.015, 3);
        assertThat(changes.get(5)).containsExactly(.018, -1);
    }

    @Test
    void engineSpeedRetainsSpanEdgesWithoutInterpolatingThroughMissingRpmOrCsvGaps() throws Exception {
        var csv = Files.writeString(temp.resolve("rpm.csv"), HEADER
                + "0,1,0,0,10,2,3100,0,40\n"
                + "3000000,2,0,0,10,2,3110,0,40\n"
                + "6000000,3,0,0,10,2,,0,40\n"
                + "9000000,4,0,0,10,2,invalid,0,40\n"
                + "12000000,5,0,0,10,2,-1,0,40\n"
                + "15000000,6,0,0,10,2,3200,0,41\n"
                + "800000000,7,0,0,10,1,0,0,0\n");
        var data = RallyAnalysisReader.read(csv, null, () -> false);
        assertThat(data.engineRpm()).containsExactly(
                new AnalysisData.EnginePoint(0, 3100, 0),
                new AnalysisData.EnginePoint(.003, 3110, 0),
                new AnalysisData.EnginePoint(.015, 3200, 1),
                new AnalysisData.EnginePoint(.8, 0, 2));
        var json = JsonMapper.builder().build().valueToTree(data).get("engineRpm").get(2);
        assertThat(json.isArray()).isTrue();
        assertThat(json.get(0).asDouble()).isEqualTo(.015);
        assertThat(json.get(1).asInt()).isEqualTo(3200);
        assertThat(json.get(2).asInt()).isEqualTo(1);
    }

    @Test
    void steeringUsesNativeSamplesOnShortRunsAndSeparatesGapsIndependentlyOfRpm() throws Exception {
        var csv = Files.writeString(temp.resolve("steering.csv"), HEADER
                + "0,1,0,0,10,2,3100,-1,40\n"
                + "3000000,2,0,0,10,2,,-0.72123,40\n"
                + "6000000,3,0,0,10,2,3100,,40\n"
                + "9000000,4,0,0,10,2,3100,NaN,40\n"
                + "12000000,5,0,0,10,2,3100,1.1,40\n"
                + "15000000,6,0,0,10,2,3200,0,41\n"
                + "800000000,7,0,0,10,1,0,1,0\n");
        var data = RallyAnalysisReader.read(csv, null, () -> false);
        assertThat(data.steering()).containsExactly(
                new AnalysisData.SteeringPoint(0, -1, 0),
                new AnalysisData.SteeringPoint(.003, -.72123, 0),
                new AnalysisData.SteeringPoint(.015, 0, 1),
                new AnalysisData.SteeringPoint(.8, 1, 2));
        var json = JsonMapper.builder().build().valueToTree(data).get("steering").get(1);
        assertThat(json.isArray()).isTrue();
        assertThat(json.get(0).asDouble()).isEqualTo(.003);
        assertThat(json.get(1).asDouble()).isEqualTo(-.72123);
        assertThat(json.get(2).asInt()).isZero();
    }

    @Test
    void longRunsKeepBriefSteeringCorrectionsAndBoundLinearInterpolationError() throws Exception {
        var path = temp.resolve("rapid.csv");
        double[] input = {0, 0, .04, .08, .1197, .16, -.12, -.06, 0, .0002, 0, 0};
        try (var writer = Files.newBufferedWriter(path)) {
            writer.write(HEADER);
            for (int i = 0; i < input.length; i++) {
                writer.write((i * 3_000_000L) + ",1,0,0,10,2,3100," + input[i] + ",40\n");
            }
            writer.write("36000000,1,0,0,10,2,3100,,40\n");
            writer.write("39000000,1,0,0,10,2,3100,.4,40\n");
            writer.write("3600000000000,1,0,0,10,2,3100,0,40\n");
        }
        var points = PrimaryAnalysisRows.index(path, Files.size(path), () -> false).steering();
        assertThat(points).hasSizeLessThan(input.length + 2).contains(
                new AnalysisData.SteeringPoint(.015, .16, 0), new AnalysisData.SteeringPoint(.018, -.12, 0),
                new AnalysisData.SteeringPoint(.033, 0, 0), new AnalysisData.SteeringPoint(.039, .4, 1),
                new AnalysisData.SteeringPoint(3600, 0, 2));
        int right = 1;
        for (int i = 0; i < input.length; i++) {
            double time = i * 3 / 1000.0;
            while (points.get(right).seconds() < time) right++;
            var a = points.get(right - 1);
            var b = points.get(right);
            double fraction = (time - a.seconds()) / (b.seconds() - a.seconds());
            assertThat(a.input() + fraction * (b.input() - a.input())).isCloseTo(input[i], offset(.001));
        }
    }

    @Test
    void noisyInputStaysBoundedAndQuietTimeRestoresDetailForLateReversals() throws Exception {
        var path = temp.resolve("noise.csv");
        try (var writer = Files.newBufferedWriter(path)) {
            writer.write(HEADER);
            for (int i = 0; i < 250_000; i++) {
                writer.write((i * 3_000_000L) + ",1,0,0,10,2,3100," + (i % 2) + ",40\n");
            }
            writer.write("3599994000000,1,0,0,10,2,3100,0,40\n");
            writer.write("3599997000000,1,0,0,10,2,3100,-.8,40\n");
            writer.write("3600000000000,1,0,0,10,2,3100,0,40\n");
        }
        var points = PrimaryAnalysisRows.index(path, Files.size(path), () -> false).steering();
        assertThat(points).hasSizeLessThan(200_000).endsWith(
                new AnalysisData.SteeringPoint(3599.994, 0, 1),
                new AnalysisData.SteeringPoint(3599.997, -.8, 1),
                new AnalysisData.SteeringPoint(3600, 0, 1));
    }

    @Test
    void historyRecognizesPositionsInABoundedPrefixWithoutReadingTheFullChannelCapture() throws Exception {
        var probe = temp.resolve("probe.csv");
        var main = primary();
        Files.writeString(probe, PROBE_HEADER + position(1_000_000, Float.NaN, 4));
        assertThat(RallyAnalysisReader.historyChannels(main, probe, () -> false).hasTrajectory()).isFalse();
        Files.writeString(probe, PROBE_HEADER + position(1_000_000, 3, 4));
        assertThat(RallyAnalysisReader.historyChannels(main, probe, () -> false).hasTrajectory()).isTrue();
        var evo = Files.writeString(temp.resolve("evo.csv"),
                RecordingCsvFormat.EVO.header());
        assertThat(RallyAnalysisReader.historyChannels(evo, probe, () -> false)).isEqualTo(new RallyAnalysisReader.HistoryChannels(false, true));
        String initialPhysics = physics(1_000_000, false, 0, 0).repeat(100);
        Files.writeString(probe, PROBE_HEADER + initialPhysics + position(3_000_000, 3, 4));
        assertThat(RallyAnalysisReader.historyChannels(main, probe, () -> false).hasTrajectory()).isNull();
        assertThat(RallyAnalysisReader.read(primary(), probe, () -> false).trajectory()).hasSize(1);
        assertThatThrownBy(() -> RallyAnalysisReader.historyChannels(main, probe, () -> true))
                .isInstanceOf(CancellationException.class);
    }

    @Test
    void compactStandardCapturePreservesReadTimesAndCutsAcrossWriterDrops() throws Exception {
        var compact = temp.resolve("standard-channels.csv");
        var physics = ByteBuffer.allocate(800).order(ByteOrder.LITTLE_ENDIAN);
        var graphics = ByteBuffer.allocate(1588).order(ByteOrder.LITTLE_ENDIAN);
        physics.putFloat(28, 36);
        physics.putFloat(52, .75f);
        physics.putFloat(568, 3);
        physics.putFloat(576, 9);
        physics.putFloat(88, 28.5f);
        physics.putFloat(152, 298.15f);
        long origin = 7_000_000_000_000L;
        // Keep exercising channels well beyond the diagnostic profile's usual five-minute limit.
        long start = origin + 310_000_000_000L;
        try (var output = Files.newBufferedWriter(compact)) {
            output.write(RallyChannelCsv.HEADER);
            output.newLine();
            for (int i = 0; i < 3; i++) {
                long now = start + i * 20_000_000L;
                graphics.putFloat(256, i * .2f);
                var instruments = new ProbeSnapshot("physics", now, now + 2000L, i, i, true, physics.array());
                var position = new ProbeSnapshot("graphics", now + 4000L, now + 6000L, i, i, true, graphics.array());
                for (var page : java.util.List.of(instruments, position)) {
                    if (i == 2) {
                        RallyChannelCsv.writeGap(output, origin, page);
                        output.newLine();
                    }
                    RallyChannelCsv.write(output, origin, page);
                    output.newLine();
                }
            }
        }
        var file = primary();
        assertThat(RallyAnalysisReader.historyChannels(file, compact, () -> false).hasTrajectory()).isTrue();
        var reader = new RallyAnalysisReader();
        var overview = reader.overview(file, compact, () -> false);
        assertThat(overview.trajectory()).hasSize(3);
        assertThat(overview.trajectory()).extracting(AnalysisData.TrackPoint::segment).containsExactly(0, 0, 1);
        assertThat(overview.trajectory().getFirst().seconds()).isCloseTo(310.000005, offset(1e-10));
        assertThat(overview.trajectory().getLast().distanceMetres()).isCloseTo(.2, offset(1e-7));
        assertThat(overview.instruments()).extracting(AnalysisData.InstrumentPoint::segment).containsExactly(0, 0, 1);
        var point = overview.instruments().getFirst();
        assertThat(point.seconds()).isCloseTo(310.000001, offset(1e-10));
        assertThat(point.pressureRaw()).containsExactly(28.5f, null, null, null);
        assertThat(point.temperatureRaw()).containsExactly(298.15f, null, null, null);
        assertThat(point.bodySlipDegrees()).isCloseTo(18.435f, offset(.001f));
        assertThat(reader.detail(file, compact, 310.03, () -> false).trajectory()).isEqualTo(overview.trajectory());

        Files.writeString(compact, RallyChannelCsv.HEADER + "\n0,1,graphics,1,true,broken\n");
        var damaged = reader.overview(file, compact, () -> false);
        assertThat(damaged.samples()).hasSize(2);
        assertThat(damaged.trajectoryNotice()).isNotBlank();
        assertThat(damaged.trajectory()).isEmpty();
        assertThat(reader.detail(file, compact, 310, () -> false).trajectory()).isEmpty();
    }

    @Test
    void boundsPrimaryOutputAndPreservesShortPedalPeaksAndTimeGaps() throws Exception {
        var primary = temp.resolve("primary.csv");
        var input = new StringBuilder(HEADER);
        for (int i = 0; i < 30_000; i++) {
            long time = i * 1_000_000L + (i >= 20_000 ? 1_000_000_000L : 0);
            input.append(time).append(",1,0,").append(i == 7501 ? 1 : 0).append(",0,1,1400,").append(i == 7510 ? -.93 : 0).append(",18\r\n");
        }
        Files.writeString(primary, input);
        var data = RallyAnalysisReader.read(primary, null, () -> false);
        assertThat(data.samples()).hasSizeLessThanOrEqualTo(10 * RallyAnalysisReader.CHART_BUCKETS);
        assertThat(data.samples()).anyMatch(p -> p[0] == 7.501 && p[3] == 1.0);
        assertThat(data.samples()).anyMatch(p -> p[0] == 7.51 && p[5] == -.93);
        assertThat(data.samples().getFirst()).containsExactly(0, 18, 0, 0, 0, 0);
        assertThat(data.samples().getLast()).containsExactly(30.999, 18, 0, 0, 1, 0);
        assertThat(data.steering()).hasSize(30_000);
        assertThat(data.steering().get(7510).input()).isEqualTo(-.93);
        assertThat(data.engineRpm()).hasSizeLessThanOrEqualTo(302);
        assertThat(data.engineRpm().getLast()).isEqualTo(new AnalysisData.EnginePoint(30.999, 1400, 1));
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
        assertThat(json.size()).isEqualTo(13);
        assertThat(json.get(10).isNull()).isTrue();
        assertThat(json.get(11).isNull()).isTrue();
        assertThat(json.get(12).asDouble()).isCloseTo(.2, offset(.00001));
        assertThat(json.get(3).isNull()).isTrue();
        assertThat(json.get(4).asInt()).isEqualTo(1);
    }

    @Test
    void decodesFreshCarAxesTiresAndBodySlipIndependentlyOfWheelspin() throws Exception {
        var page = ByteBuffer.allocate(800).order(ByteOrder.LITTLE_ENDIAN);
        page.putFloat(28, 36);
        page.putFloat(32, 9);    // world travel differs from the nose on this reverse slide
        page.putFloat(40, 3);
        page.putFloat(44, -.7f); // right corner, felt left
        page.putFloat(52, .3f);  // forward acceleration, felt rearward
        page.putFloat(208, (float) (Math.PI / 2)); // nose points down the negative raw X axis
        page.putFloat(568, 3);
        page.putFloat(576, -9); // reverse at the same angle of body slip
        for (int i = 0; i < 4; i++) {
            page.putFloat(88 + 4 * i, 26 + i);
            page.putFloat(152 + 4 * i, 298 + i);
            page.putFloat(640 + 4 * i, 75); // wheel slip ratio isn't body slip
        }
        page.putFloat(92, Float.NaN);
        page.putFloat(160, 0);
        var probe = temp.resolve("channels.csv");
        var rows = new StringBuilder(PROBE_HEADER);
        rows.append(snapshot(1_000_000, "physics", true, page.array()));
        rows.append(position(2_000_000, 5, 7));
        page.putFloat(568, 0.1f);
        page.putFloat(576, 0.2f);
        rows.append(snapshot(21_000_000, "physics", true, page.array()));
        rows.append(position(22_000_000, 5, 7));
        Files.writeString(probe, rows);

        var data = RallyAnalysisReader.read(primary(), probe, () -> false);
        var track = data.trajectory().getFirst();
        var instruments = data.instruments().getFirst();
        assertThat(track.instrumentSegment()).isEqualTo(instruments.segment());
        assertThat(track.forwardX()).isEqualTo(-1f);
        assertThat(track.worldVx()).isEqualTo(9f);
        assertThat(track.worldVz()).isEqualTo(3f);
        var trackJson = JsonMapper.builder().build().valueToTree(track);
        assertThat(trackJson.get(10).asDouble()).isEqualTo(9);
        assertThat(trackJson.get(11).asDouble()).isEqualTo(3);
        assertThat(track.forwardZ()).isCloseTo(0f, offset(1e-6f));
        assertThat(track.lateralFeltRight()).isEqualTo(-.7f);
        assertThat(track.longitudinal()).isEqualTo(.3f);
        assertThat(track.bodySlipDegrees()).isCloseTo(18.435f, offset(.001f));
        assertThat(instruments.bodySlipDegrees()).isEqualTo(track.bodySlipDegrees());
        assertThat(instruments.pressureRaw()).containsExactly(26f, null, 28f, 29f);
        assertThat(instruments.temperatureRaw()).containsExactly(298f, 299f, null, 301f);
        assertThat(data.instruments().getLast().bodySlipDegrees()).isNull();
        var json = JsonMapper.builder().build().valueToTree(instruments);
        assertThat(json.isArray()).isTrue();
        assertThat(json.get(3).asDouble()).isCloseTo(-.7, offset(1e-5));
        assertThat(json.get(5).get(1).isNull()).isTrue();
    }

    @Test
    void retainsBothLateralExtremesAndAShortBodySlideInsideOneDisplayBucket() throws Exception {
        var file = temp.resolve("long.csv");
        Files.writeString(file, HEADER + "0,1,0,0,0,1,1400,0,36\n2100000000000,2,0,1,0,1,1400,0,36");
        var rows = new StringBuilder(PROBE_HEADER);
        var page = ByteBuffer.allocate(800).order(ByteOrder.LITTLE_ENDIAN);
        page.putFloat(28, 36);
        page.putFloat(576, 10);
        for (int i = 0; i < 40; i++) {
            long time = 1_000_000L + i * 20_000_000L;
            page.putFloat(44, i == 10 ? -.8f : i == 20 ? .8f : 0);
            page.putFloat(568, i == 25 ? 10 : 0);
            rows.append(snapshot(time, "physics", true, page.array()));
            rows.append(position(time + 1_000_000, 0, .2f * i));
        }
        var data = RallyAnalysisReader.read(file, Files.writeString(temp.resolve("probe.csv"), rows), () -> false);
        assertThat(data.trajectory()).hasSizeLessThanOrEqualTo(7);
        assertThat(data.trajectory()).extracting(AnalysisData.TrackPoint::lateralFeltRight).contains(-.8f, .8f);
        assertThat(data.trajectory()).extracting(AnalysisData.TrackPoint::bodySlipDegrees).contains(45f);
        assertThat(data.instruments()).extracting(AnalysisData.InstrumentPoint::bodySlipDegrees).contains(45f);
    }

    @Test
    void indexedDetailRecoversNativePositionsAndExactDistanceThroughReverseHoldsAndResets() throws Exception {
        var primary = temp.resolve("extended.csv");
        Files.writeString(primary, HEADER + "0,0,0,0,0,1,1000,0,9\n4000000000000,1,0,0,0,1,1000,0,9");
        var probe = temp.resolve("probe.csv");
        var expectedDistances = new ArrayList<Double>();
        float z = 0;
        double distance = 0;
        // Unrelated early pages force the detail reader to resume at a nonzero file offset.
        try (var out = Files.newBufferedWriter(probe)) {
            out.write(PROBE_HEADER);
            for (int i = 0; i < 2250; i++) {
                long time = 1_000_000L + i * 100_000_000L;
                out.write(physics(time, true, 9, .3f));
                boolean reset = i == 500 || i == 1920;
                boolean stationary = i >= 1870 && i < 1880;
                float step = i == 0 || stationary ? 0 : (i < 1870 ? .25f : -.25f);
                z += reset ? 100 : step;
                if (!reset) distance += Math.abs(step);
                expectedDistances.add(distance);
                out.write(position(time + 1_000_000L, 11, z));
            }
        }
        var reader = new RallyAnalysisReader();
        var overviewChecks = new AtomicInteger();
        var overview = reader.overview(primary, probe, () -> { overviewChecks.incrementAndGet(); return false; });
        assertThat(overview.trajectory().getLast().distanceMetres()).isEqualTo(distance);
        var detailChecks = new AtomicInteger();
        var detail = reader.detail(primary, probe, 195, () -> { detailChecks.incrementAndGet(); return false; });
        assertThat(detail.fromSeconds()).isEqualTo(190);
        assertThat(detail.toSeconds()).isEqualTo(200);
        assertThat(detail.trajectory()).hasSize(300); // context 180..210 s, including two sides of the reset
        assertThat(detailChecks.get()).isLessThan(overviewChecks.get() / 2);
        assertThat(overview.trajectory().stream().filter(p -> p.seconds() >= 180 && p.seconds() < 210).count())
                .isLessThan(detail.trajectory().size());
        for (var point : detail.trajectory()) {
            int i = (int) Math.floor(point.seconds() * 10);
            assertThat(point.distanceMetres()).isEqualTo(expectedDistances.get(i));
            assertThat(point.segment()).isEqualTo(i >= 1920 ? 2 : 1);
            assertThat(point.instrumentSegment()).isEqualTo(i); // 100 ms exceeds the physics continuity window
            assertThat(point.longitudinal()).isEqualTo(.3f);
        }
    }

    @Test
    void detailBoundsExternallyGeneratedRatesAndRetainsBothEnds() throws Exception {
        var primary = primary();
        var probe = temp.resolve("dense-probe.csv");
        try (var out = Files.newBufferedWriter(probe)) {
            out.write(PROBE_HEADER);
            out.write(physics(1, true, 0, .1f));
            for (int i = 1; i <= 8300; i++) out.write(position(i * 1000L, 1, 2));
        }
        var reader = new RallyAnalysisReader();
        var result = reader.detail(primary, probe, 0, () -> false).trajectory();
        assertThat(result.size()).isBetween(2, 8192);
        assertThat(result.getFirst().seconds()).isCloseTo(.000002, offset(1e-12));
        assertThat(result.getLast().seconds()).isCloseTo(.008301, offset(1e-12));
        assertThat(result).allMatch(point -> point.segment() == 0 && point.distanceMetres() == 0);
    }

    @Test
    void coldOrChangedDetailRebuildsAndNoProbeNeedsNoTrack() throws Exception {
        var primary = primary();
        var probe = temp.resolve("detail.csv");
        Files.writeString(probe, PROBE_HEADER + physics(1, true, 36, .2f) + position(1001, 9, 0));
        var reader = new RallyAnalysisReader();
        assertThat(reader.detail(primary, probe, 0, () -> false).trajectory()).hasSize(1);
        Files.writeString(probe, position(20_000_000, 9, .25f), java.nio.file.StandardOpenOption.APPEND);
        assertThat(reader.detail(primary, probe, 0, () -> false).trajectory()).hasSize(2)
                .last().extracting(AnalysisData.TrackPoint::distanceMetres).isEqualTo(.25);
        assertThat(reader.detail(primary, null, 0, () -> false).trajectory()).isEmpty();
        var checks = new AtomicInteger();
        assertThatThrownBy(() -> reader.detail(primary, probe, 0, () -> checks.incrementAndGet() == 2))
                .isInstanceOf(CancellationException.class);
    }

    @Test
    void physicsWithoutPositionsStillSuppliesInstrumentsAndSplitsUnusableIntervals() throws Exception {
        var empty = ByteBuffer.allocate(800).order(ByteOrder.LITTLE_ENDIAN);
        empty.putInt(0, 123456);
        var probe = temp.resolve("probe.csv");
        Files.writeString(probe, PROBE_HEADER
                + physics(1_000_000, true, 10, .5f)
                + snapshot(21_000_000, "physics", true, empty.array())
                + physics(41_000_000, true, 10, -.5f)
                + physics(61_000_000, false, 10, 99f)
                + physics(81_000_000, true, 10, .5f)
                + physics(181_000_000, true, 10, -.5f));
        var data = RallyAnalysisReader.read(primary(), probe, () -> false);
        assertThat(data.trajectory()).isEmpty();
        assertThat(data.instruments()).extracting(AnalysisData.InstrumentPoint::segment).containsExactly(0, 1, 2, 3);
        assertThat(data.instruments().getFirst().pressureRaw()).isNull();
        assertThat(data.instruments().getFirst().temperatureRaw()).isNull();
    }

    @Test
    void csvOnlyRecordingsExposeSteeringWhenAvailable() throws Exception {
        var file = temp.resolve("old.csv");
        Files.writeString(file, HEADER + "0,1,0,0,0,1,1400,-0.45,18\n200000000,2,0,1,0,1,1400,NaN,18");
        var data = RallyAnalysisReader.read(file, null, () -> false);
        assertThat(data.samples().getFirst()).containsExactly(0, 18, 0, 0, 0, -.45);
        assertThat(data.samples().getLast()).containsExactly(.2, 18, 0, 1, 0);
        assertThat(data.instruments()).isEmpty();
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

    @Test
    void pedalDetailSeeksToOriginalSamplesWithTheirNeighborsAndGlobalSegments() throws Exception {
        var csv = temp.resolve("pedals.csv");
        try (var out = Files.newBufferedWriter(csv)) {
            out.write(HEADER);
            for (int i = 0; i < 45_000; i++) {
                long time = i * 1_000_000L + (i >= 30_000 ? 2_000_000_000L : 0);
                double brake = (i % 300) / 300.0;
                out.write(time + ",1,0.6," + brake + ",0,0,0,0,35\n");
            }
        }
        var reader = new RallyAnalysisReader();
        var overviewChecks = new AtomicInteger();
        var overview = reader.overview(csv, null, () -> { overviewChecks.incrementAndGet(); return false; });
        var seekChecks = new AtomicInteger();
        var detail = reader.pedals(csv, 39.9985, 40.0085, () -> { seekChecks.incrementAndGet(); return false; });
        assertThat(detail.fromSeconds()).isEqualTo(39.9985);
        assertThat(detail.toSeconds()).isEqualTo(40.0085);
        assertThat(detail.reduced()).isFalse();
        assertThat(detail.samples()).hasSize(12);
        for (int i = 0; i < 12; i++) {
            int n = 37998 + i;
            assertThat(detail.samples().get(i)).containsExactly((n + 2000) / 1000.0, 35, .6, n % 300 / 300.0, 1, 0);
        }
        assertThat(overview.samples().stream().filter(p -> p[0] >= 39.998 && p[0] <= 40.009).count()).isLessThan(12);
        assertThat(seekChecks.get()).isLessThan(overviewChecks.get() / 5);
        // A window inside a primary outage returns the two real observations in distinct segments.
        var gap = reader.pedals(csv, 30.5, 31.5, () -> false).samples();
        assertThat(gap).hasSize(2);
        assertThat(gap.getFirst()[0]).isEqualTo(29.999);
        assertThat(gap.getFirst()[4]).isZero();
        assertThat(gap.getLast()[0]).isEqualTo(32.0);
        assertThat(gap.getLast()[4]).isEqualTo(1);
        var checks = new AtomicInteger();
        assertThatThrownBy(() -> reader.pedals(csv, 14, 28, () -> checks.incrementAndGet() == 3))
                .isInstanceOf(CancellationException.class);
    }

    @Test
    void longPedalWindowsKeepExtremaAndRejectStaleIndexesWithoutASidecar() throws Exception {
        var csv = temp.resolve("stationary.csv");
        try (var out = Files.newBufferedWriter(csv)) {
            out.write(HEADER);
            for (int i = 0; i < 30_000; i++) {
                out.write(i * 1_000_000L + ",1," + (i == 9527 ? .9 : 0) + "," + (i == 12271 ? .8 : 0) + ",0,1,0,,0\n");
            }
        }
        var reader = new RallyAnalysisReader();
        var detail = reader.pedals(csv, 2.001, 24.999, () -> false);
        assertThat(detail.reduced()).isTrue();
        assertThat(detail.samples()).hasSizeLessThanOrEqualTo(10 * RallyAnalysisReader.CHART_BUCKETS + 2);
        assertThat(detail.samples()).anyMatch(row -> row[0] == 9.527 && row[2] == .9);
        assertThat(detail.samples()).anyMatch(row -> row[0] == 12.271 && row[3] == .8);
        assertThat(detail.samples().getFirst()[0]).isEqualTo(2);
        assertThat(detail.samples().getLast()[0]).isEqualTo(25);
        assertThat(reader.pedals(csv, 27, 27, () -> false).samples()).hasSize(3);

        var checks = new AtomicInteger();
        assertThat(reader.pedals(csv, 0, 31, () -> { checks.incrementAndGet(); return false; }).reduced()).isTrue();
        assertThat(checks.get()).isLessThan(4); // whole-recording overview already holds this envelope
        Files.writeString(csv, "31000000000,2,.5,.3,0,1,0,,45", java.nio.file.StandardOpenOption.APPEND);
        var updated = reader.pedals(csv, 31, 31, () -> false).samples();
        assertThat(updated.getLast()).containsExactly(31, 45, .5, .3, 1);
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
