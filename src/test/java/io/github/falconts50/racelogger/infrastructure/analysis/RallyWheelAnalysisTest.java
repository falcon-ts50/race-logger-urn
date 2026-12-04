package io.github.falconts50.racelogger.infrastructure.analysis;

import io.github.falconts50.racelogger.application.measurement.ProbeSnapshot;
import io.github.falconts50.racelogger.infrastructure.simulator.acr.RallyChannelCsv;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.data.Offset.offset;

class RallyWheelAnalysisTest {
    @TempDir Path folder;

    @Test
    void compactAndRawPhysicsMatchAcrossBlockBoundaryWithoutPosition() throws Exception {
        var primary = folder.resolve("run.csv");
        var raw = folder.resolve("run-probe.csv");
        var compact = folder.resolve("run-channels.csv");
        try (var main = Files.newBufferedWriter(primary); var probe = Files.newBufferedWriter(raw);
             var selected = Files.newBufferedWriter(compact)) {
            main.write("elapsed_ns,packet_id,gas,brake,fuel,gear_raw,rpm,steering_raw,speed_kmh\n");
            probe.write("recording_elapsed_ns,reference_packet_id,page,read_start_elapsed_ns,read_end_elapsed_ns,"
                    + "candidate_packet_before,candidate_packet_after,packet_stable,byte_count,raw_base64\n");
            selected.write(RallyChannelCsv.HEADER + "\n");
            for (int tick = 0; tick < 560; tick++) {
                long ns = tick * 20_000_000L;
                boolean braking = tick >= 498 && tick <= 505; // 9.96–10.10 s.
                var bytes = ByteBuffer.allocate(800).order(ByteOrder.LITTLE_ENDIAN);
                bytes.putInt(0, tick);
                bytes.putFloat(8, braking ? 1 : 0);
                bytes.putFloat(28, 72);
                bytes.putFloat(576, 20);
                for (int i = 0; i < 4; i++) bytes.putFloat(104 + i * 4, braking && i == 2 ? -5 : 60);
                main.write(ns + "," + tick + ",0," + (braking ? 1 : 0) + ",10,3,4000,0,72\n");
                probe.write(ns + "," + tick + ",physics," + ns + "," + ns + "," + tick + "," + tick
                        + ",true,800," + Base64.getEncoder().encodeToString(bytes.array()) + "\n");
                RallyChannelCsv.write(selected, 0, new ProbeSnapshot("physics", ns, ns, tick, tick, true, bytes.array()));
                selected.newLine();
            }
        }
        var reader = new RallyAnalysisReader();
        for (Path source : List.of(compact, raw)) {
            assertThat(reader.overview(primary, source, () -> false).trajectory()).isEmpty();
            for (double cursor : new double[]{9.96, 10.0, 10.1}) {
                var point = reader.detail(primary, source, cursor, () -> false).wheels().stream()
                        .filter(p -> Math.abs(p.seconds() - cursor) < 1e-7).findFirst().orElseThrow();
                assertThat(point.rpm()[2]).isCloseTo(-47.746, offset(.001));
                assertThat(point.candidates()).containsExactly(false, false, true, false);
            }
            var released = reader.detail(primary, source, 10.12, () -> false).wheels().stream()
                    .filter(p -> Math.abs(p.seconds() - 10.12) < 1e-7).findFirst().orElseThrow();
            assertThat(released.candidates()).isNull();
        }
        assertThat(reader.detail(primary, null, 10, () -> false).wheels()).isEmpty();
    }

    @Test
    void sparseCalibrationStillShowsSignedRpmAndIndividualMissingWheels() {
        var calibrator = new RallyWheelAnalysis.Calibrator();
        for (int i = 0; i < 24; i++) calibrator.accept(frame(i, 0, 0, 50, 50, 50, 50));
        var measurement = frame(25, 1, 0, 0, -10, Float.NaN, 50);
        var point = RallyWheelAnalysis.assess(List.of(measurement), calibrator.finish()).getFirst();
        assertThat(point.candidates()).isNull();
        assertThat(point.rpm()[0]).isZero();
        assertThat(point.rpm()[1]).isNegative();
        assertThat(point.rpm()[2]).isNull();

        var absent = new RallyWheelAnalysis.Calibrator();
        var zeroFrame = frame(0, 0, 0, 0, 0, 0, 0);
        absent.accept(zeroFrame);
        assertThat(RallyWheelAnalysis.assess(List.of(zeroFrame), absent.finish()).getFirst().rpm())
                .containsOnlyNulls();
    }

    @Test
    void gapsResetsTurnsAndLightBrakingBreakEvidence() {
        var frames = new ArrayList<RallyWheelAnalysis.Frame>();
        frames.add(frame(0, 1, 0, 0,50,50,50));
        frames.add(frame(2, 1, 0, 0,50,50,50));
        frames.add(RallyWheelAnalysis.Frame.unavailable(.06));
        for (int i : new int[]{4,5,6,10,11}) frames.add(frame(i, 1, 0, 0,50,50,50));
        frames.add(frame(12, 1, .25, 0,50,50,50));
        frames.add(frame(13, .2, 0, 0,50,50,50));
        for (int i = 14; i <= 16; i++) frames.add(frame(i, 1, 0, 0,50,50,50));
        var reset = frame(17, 1, 0, 0,50,50,50);
        frames.add(new RallyWheelAnalysis.Frame(reset.time(), 0, reset.omega(), 0, 20, 0, 1, 0));
        frames.add(frame(18, 1, 0, 0,50,50,50));
        var calibration = new RallyWheelAnalysis.Calibration(new boolean[]{true,true,true,true},
                new double[]{.4,.4,.4,.4});
        var points = RallyWheelAnalysis.assess(frames, calibration);
        for (var point : points) {
            if (point.seconds() == .06 || point.seconds() == .24 || point.seconds() == .26)
                assertThat(point.candidates()).isNull();
            else assertThat(point.candidates()).containsExactly(false,false,false,false);
        }
    }

    private static RallyWheelAnalysis.Frame frame(int tick, double brake, double steer, float... omega) {
        return new RallyWheelAnalysis.Frame(tick / 50.0, tick, omega, 0, 20, 0, brake, steer);
    }
}
