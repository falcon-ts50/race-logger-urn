package io.github.falconts50.racelogger.infrastructure.analysis;

import io.github.falconts50.racelogger.domain.TelemetryFrame;
import io.github.falconts50.racelogger.infrastructure.persistence.CsvRecordingStore;
import io.github.falconts50.racelogger.infrastructure.persistence.RecordingCsvFormat;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import io.github.falconts50.racelogger.domain.SessionMetadata;
import java.time.Instant;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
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
            assertThat(empty.engineRpm()).isEmpty();
            assertThat(empty.steering()).isEmpty();
            RecordingCsvFormat.EVO.write(writer, 0, new TelemetryFrame(1, 0, 1, 10, 2, 3500, .5f, 72,
                    new TelemetryFrame.WheelSpeeds(0, -10, 20, Float.NaN)));
            RecordingCsvFormat.EVO.write(writer, 10_000_000, new TelemetryFrame(2, .5f, 0, 10, 2, 3500, .5f, 70));
        }

        // Even a sidecar supplied by the caller must not enable the Rally channel decoder.
        var sidecar = directory.resolve("unrelated-rally-sidecar.csv");
        Files.writeString(sidecar, "not an EVO source");
        var analysis = reader.overview(store.path(id), sidecar, () -> false);
        assertThat(analysis.nativeWheelSpeeds()).isTrue();
        assertThat(analysis.engineRpm()).containsExactly(
                new AnalysisData.EnginePoint(0, 3500, 0), new AnalysisData.EnginePoint(.01, 3500, 0));
        assertThat(analysis.gearChanges()).hasSize(1);
        assertThat(analysis.gearChanges().getFirst()).containsExactly(0, 2);
        assertThat(analysis.trajectoryNotice()).isNull();
        assertThat(analysis.trajectory()).isEmpty();
        assertThat(analysis.instruments()).isEmpty();
        // EVO steerAngle is a normalized input command. Historical EVO CSVs already contain it.
        assertThat(analysis.samples().getFirst()).containsExactly(0, 72, 0, 1, 0, .5);
        assertThat(reader.pedals(store.path(id), 0, .01, () -> false).samples().getLast())
                .containsExactly(.01, 70, .5, 0, 0, .5);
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
        assertThat(result.samples().getFirst()[5]).isEqualTo(.1);
        assertThat(result.engineRpm().getFirst().rpm()).isEqualTo(5000);
        assertThat(result.evoProgress().getFirst()).containsExactly(0, .3, 100);
        var wheels = new RallyAnalysisReader().detail(store.path(id), null, 0, () -> false).wheels();
        assertThat(wheels).hasSize(2);
        assertThat(wheels.getFirst().rpm()[0]).isCloseTo(95.493, offset(.001));
    }

    @Test
    void steeringInputOutsideNormalizedRangeIsNotTreatedAsRoadWheelAngle() throws Exception {
        var path = directory.resolve("invalid-steering.csv");
        try (var writer = Files.newBufferedWriter(path)) {
            writer.write(RecordingCsvFormat.EVO.header());
            writer.newLine();
            writer.write("0,1,0,0,10,2,3500,2.5,50,1,1,1,1\n");
            writer.write("10000000,2,0,0,10,2,3500,-0.5,50,1,1,1,1\n");
        }
        var result = new RallyAnalysisReader().overview(path, null, () -> false);
        assertThat(result.samples()).hasSize(2);
        assertThat(result.samples().getFirst()).containsExactly(0, 50, 0, 0, 0);
        assertThat(result.samples().getLast()).containsExactly(.01, 50, 0, 0, 0, -.5);
        assertThat(result.steering()).containsExactly(new AnalysisData.SteeringPoint(.01, -.5, 0));
    }

    @Test
    void extendedEvoReadsTyrePressureCoreTemperatureAndDiscreteDriverAidStates() throws Exception {
        var store = new CsvRecordingStore(directory.toString());
        var id = UUID.randomUUID();
        var wheel = new TelemetryFrame.WheelValues(27f, 27.3f, 26.9f, 27.2f);
        var core = new TelemetryFrame.WheelValues(87f, 88f, 86f, 89f);
        var slip = new TelemetryFrame.WheelValues(.04f, .08f, .12f, .15f);
        try (var writer = store.create(id, Instant.now(), SessionMetadata.fromSimulator("Imola", ""),
                RecordingCsvFormat.EVO_EXTENDED)) {
            for (int i = 0; i < 3; i++) {
                var diag = new TelemetryFrame.EvoDiagnostics(i + 10, 2, 1, i * 100, 80000,
                        .25f + i * .01f, .2f + i * .01f, 1, false, false,
                        i < 2, 5, true, -.4f, 0, -.8f,
                        150 + 3 * i, 0, 100 + 2 * i);
                var tyres = new TelemetryFrame.EvoTyreData(wheel, core, slip, i == 2);
                RecordingCsvFormat.EVO_EXTENDED.write(writer, 100_000_000L * i,
                        new TelemetryFrame(i + 1, .7f, .6f, 30f, 3, 5000, .1f, 100,
                                new TelemetryFrame.WheelSpeeds(10, 11, 12, 13), diag, tyres));
            }
        }
        var rows = Files.readAllLines(store.path(id));
        assertThat(rows).hasSize(4);
        assertThat(rows.getFirst()).isEqualTo(RecordingCsvFormat.EVO_EXTENDED.header());
        assertThat(rows.get(1).split(",", -1)).hasSize(45);
        var reader = new RallyAnalysisReader();
        var data = reader.overview(store.path(id), null, () -> false);
        assertThat(data.instruments()).hasSize(3);
        assertThat(data.engineRpm().getLast()).isEqualTo(new AnalysisData.EnginePoint(.2, 5000, 0));
        assertThat(data.steering().getLast()).isEqualTo(new AnalysisData.SteeringPoint(.2, .1, 0));
        assertThat(data.evoProgress().getFirst()).containsExactly(0, .2, 100);
        assertThat(data.instruments().getFirst().pressureRaw()).containsExactly(27f, 27.3f, 26.9f, 27.2f);
        assertThat(data.instruments().getFirst().temperatureRaw()).containsExactly(87f, 88f, 86f, 89f);
        assertThat(data.evoAids()).hasSize(3);
        assertThat(data.evoAids().getFirst().absActive()).isTrue();
        assertThat(data.evoAids().getFirst().tcActive()).isFalse();
        assertThat(data.evoAids().getLast().tcActive()).isTrue();
        assertThat(data.evoAids().getFirst().maxRawSlipRatio()).isEqualTo(.15f);
        assertThat(reader.detail(store.path(id), null, .1, () -> false).wheels()).hasSize(3);
    }

    @ParameterizedTest
    @EnumSource(value = RecordingCsvFormat.class, names = {"EVO_DIAGNOSTIC", "EVO_EXTENDED", "EVO_STEERING"})
    void leftAndRightTurnsGiveOutwardLoadsOnBothTrajectoryAndInstruments(RecordingCsvFormat format) throws Exception {
        var path = directory.resolve("lateral.csv");
        // Left turn, right turn, straight, missing channel and implausible spike.
        float[] accGx = {1.5f, -1.25f, 0f, Float.NaN, 56.5f};
        try (var writer = Files.newBufferedWriter(path)) {
            writer.write(format.header());
            writer.newLine();
            for (int i = 0; i < accGx.length; i++) {
                var graphics = new TelemetryFrame.EvoDiagnostics(i + 1, 2, 1, i * 100, 80000,
                        1f, .2f + i * .001f, 1, false, false, false, 5, true,
                        accGx[i], 0, -.5f, 10 + i * 3, 0, 20);
                format.write(writer, i * 100_000_000L,
                        new TelemetryFrame(i + 1, 0, .2f, 30, 3, 5000, 0, 108, null, graphics));
            }
        }
        var data = RallyAnalysisReader.read(path, null, () -> false);
        assertThat(data.trajectory()).extracting(AnalysisData.TrackPoint::lateralFeltRight)
                .containsExactly(1.5f, -1.25f, 0f, null, null);
        assertThat(data.instruments()).extracting(AnalysisData.InstrumentPoint::lateralFeltRight)
                .containsExactly(1.5f, -1.25f, 0f, null, null);
        assertThat(data.instruments()).extracting(AnalysisData.InstrumentPoint::longitudinal).containsOnly(-.5f);
    }

    @Test
    void reconstructsFullEvoLapsAndNeverDrawsAcrossTeleport() throws Exception {
        var store = new CsvRecordingStore(directory.toString());
        var id = UUID.randomUUID();
        // Each spatial finish-line wrap precedes the authoritative counter/timer update.
        float[] npos = {.10f, .50f, .98f, .02f, .05f,
                        .50f, .98f, .02f, .05f,
                        .50f, .98f, .02f, .05f, .25f};
        try (var writer = store.create(id, Instant.now(), SessionMetadata.fromSimulator("Imola", ""),
                RecordingCsvFormat.EVO_DIAGNOSTIC)) {
            for (int i = 0; i < npos.length; i++) {
                int count = i >= 12 ? 3 : i >= 8 ? 2 : i >= 4 ? 1 : 0;
                int lastLap = i >= 12 ? 88000 : i >= 8 ? 92000 : i >= 4 ? 90000 : 0;
                int currentLapTime = i == 4 || i == 8 || i == 12 ? 120 : 50_000 + i * 100;
                var diag = new TelemetryFrame.EvoDiagnostics(i + 100, 2, count,
                        currentLapTime, lastLap, i * .002f, npos[i], 1, false, false,
                        i > 0 && i < 4, 5, i != 10, i == 2 ? 2 : -1,
                        0, i == 2 ? -56.5f : -.4f, i == 13 ? 350 : i * 2f + 1, 0, i * 3f + 1);
                RecordingCsvFormat.EVO_DIAGNOSTIC.write(writer, i * 100_000_000L,
                        new TelemetryFrame(i + 1, .4f, .5f, 30, 2, 4600, .1f, 90,
                                new TelemetryFrame.WheelSpeeds(10, 20, 30, 40), diag));
            }
        }
        var reader = new RallyAnalysisReader();
        var result = reader.overview(store.path(id), null, () -> false);
        assertThat(result.nativeWheelSpeeds()).isTrue();
        assertThat(result.trajectory()).hasSizeGreaterThan(7);
        assertThat(result.instruments()).hasSizeGreaterThan(7);
        assertThat(result.laps()).hasSize(4);
        assertThat(result.laps().getFirst().complete()).isFalse();
        assertThat(result.laps().get(1).complete()).isTrue();
        assertThat(result.laps().get(1).lapTimeMs()).isEqualTo(92000);
        assertThat(result.laps().getFirst().endSeconds()).isEqualTo(.3);
        assertThat(result.laps().get(1).endSeconds()).isEqualTo(.7);
        assertThat(result.laps().get(2).endSeconds()).isEqualTo(1.1);
        assertThat(result.laps().get(2).valid()).isFalse();
        assertThat(result.laps().getLast().complete()).isFalse();
        assertThat(result.instruments().get(2).lateralFeltRight()).isEqualTo(2f);
        assertThat(result.instruments().get(2).longitudinal()).isNull(); // Implausible -56.5g.
        var route = result.trajectory();
        assertThat(route.getLast().segment()).isGreaterThan(route.get(route.size() - 2).segment());
        assertThat(route.getLast().distanceMetres())
                .isLessThan(route.get(route.size() - 2).distanceMetres() + 10);
        var detail = reader.detail(store.path(id), null, 0, () -> false);
        assertThat(detail.trajectory()).hasSizeGreaterThan(7);
        assertThat(detail.wheels()).hasSize(14);
    }

    @Test
    void acceptsImolaLapCounterBeforePositionWrapAndCountZeroOutlap() throws Exception {
        var store = new CsvRecordingStore(directory.toString());
        var id = UUID.randomUUID();
        long[] nanos = {0, 50_000_000, 70_000_000, 120_000_000, 170_000_000, 190_000_000,
                240_000_000, 290_000_000, 310_000_000, 430_000_000, 500_000_000};
        float[] npos = {.98f, .9998f, .0002f, .50f, .9998f, .0002f,
                .50f, .9998f, .0002f, .001f, .10f};
        int[] counts = {0, 0, 0, 0, 1, 1, 1, 1, 1, 2, 2};
        int[] timers = {59000, 50, 67, 50000, 50, 67, 100000, 120000, 120010, 50, 6000};
        int[] lastTimes = {0, 0, 0, 0, 80000, 80000, 80000, 80000, 80000, 76000, 76000};
        try (var writer = store.create(id, Instant.now(), SessionMetadata.fromSimulator("Imola", ""),
                RecordingCsvFormat.EVO_DIAGNOSTIC)) {
            for (int i = 0; i < nanos.length; i++) {
                var graphics = new TelemetryFrame.EvoDiagnostics(
                        100 + i, 2, counts[i], timers[i], lastTimes[i], 1f,
                        npos[i], 1, false, false, false, 5, true,
                        0, 0, 0, 20f + i, 0, 50f + i);
                RecordingCsvFormat.EVO_DIAGNOSTIC.write(writer, nanos[i],
                        new TelemetryFrame(10 + i, .6f, .2f, 20f, 3, 5000,
                                .1f, 220f, new TelemetryFrame.WheelSpeeds(10, 11, 12, 13), graphics));
            }
        }
        var result = new RallyAnalysisReader().overview(store.path(id), null, () -> false);
        assertThat(result.laps()).hasSize(4);
        var outlap = result.laps().getFirst();
        assertThat(outlap.complete()).isFalse();
        assertThat(outlap.lapTimeMs()).isNull();
        assertThat(outlap.endSeconds()).isCloseTo(.07, offset(.000001));

        var beforeWrapCount = result.laps().get(1);
        assertThat(beforeWrapCount.complete()).isTrue();
        assertThat(beforeWrapCount.lapTimeMs()).isEqualTo(80000);
        assertThat(beforeWrapCount.startSeconds()).isCloseTo(.07, offset(.000001));
        assertThat(beforeWrapCount.endSeconds()).isCloseTo(.19, offset(.000001));

        var afterWrapCount = result.laps().get(2);
        assertThat(afterWrapCount.complete()).isTrue();
        assertThat(afterWrapCount.lapTimeMs()).isEqualTo(76000);
        // Counter became 2 at 0.43 s but crossing was at 0.31 s.
        assertThat(afterWrapCount.endSeconds()).isCloseTo(.31, offset(.000001));
        assertThat(result.laps().getLast().complete()).isFalse();
    }

    @ParameterizedTest
    @EnumSource(value = RecordingCsvFormat.class, names = {"EVO_DIAGNOSTIC", "EVO_EXTENDED"})
    void lateOutlapClockResetPreservesTheFirstTimedLap(RecordingCsvFormat format) throws Exception {
        // Join an active session. The invalid out-lap ends at 120 ms, but its clock
        // briefly goes negative 198 ms later. The counter stays at zero until the next finish.
        var laps = readLaps(format,
                new LapTick(0, .95f, 60_000, false, true),
                new LapTick(100, .999f, 60_100, false, false),
                new LapTick(120, .001f, 60_120, false, false),
                new LapTick(318, .003f, -23, true, false),
                new LapTick(335, .004f, 34, true, false),
                new LapTick(500, .50f, 52_000, true, false),
                new LapTick(700, .75f, 80_000, true, false),
                new LapTick(900, .999f, 111_700, true, false),
                new LapTick(920, .001f, 111_720, true, false),
                new LapTick(1120, .004f, 82, true, false, 1, 111_753));

        assertThat(laps).containsExactly(
                new AnalysisData.EvoLap(1, 0, .120, null, false, false, true),
                new AnalysisData.EvoLap(2, .120, .920, 111_753, true, true, false),
                new AnalysisData.EvoLap(3, .920, 1.120, null, false, false, false));
    }

    @Test
    void clockAloneRequiresAnUninterruptedFirstCrossingWithinTheConfirmationWindow() throws Exception {
        var approach = new LapTick(0, .999f, 50_000, false, false);
        var crossing = new LapTick(20, .001f, 50_020, false, false);
        var reset = new LapTick(150, .005f, 20, true, false);
        var format = RecordingCsvFormat.EVO_EXTENDED;
        assertThat(readLaps(format, approach, crossing,
                new LapTick(100, .004f, 50_100, false, true), reset)).hasSize(1);
        assertThat(readLaps(format, approach, crossing,
                new LapTick(400, .004f, 20, true, false))).hasSize(1); // graphics gap
        assertThat(readLaps(format, approach, crossing,
                new LapTick(220, .004f, 50_220, false, false),
                new LapTick(420, .006f, 50_420, false, false),
                new LapTick(620, .008f, 50_620, false, false),
                new LapTick(780, .010f, 20, true, false))).hasSize(1); // reset after 760 ms
        assertThat(readLaps(format,
                new LapTick(0, .999f, 50_000, true, false, 3, 90_000),
                new LapTick(20, .001f, 50_020, true, false, 3, 90_000),
                new LapTick(150, .005f, 20, true, false, 3, 90_000))).hasSize(1);
    }

    @Test
    void aRestartInTheSameFileRearmsTheInitialCrossing() throws Exception {
        var laps = readLaps(RecordingCsvFormat.EVO_EXTENDED,
                new LapTick(0, .999f, 90_000, true, false, 12, 90_000),
                new LapTick(20, .001f, 20, true, false, 13, 90_000),
                new LapTick(100, .013f, 0, false, true),
                new LapTick(300, .999f, 65_000, false, false),
                new LapTick(320, .001f, 65_020, false, false),
                new LapTick(500, .004f, 50, true, false),
                new LapTick(700, .999f, 108_700, true, false),
                new LapTick(720, .001f, 108_720, true, false),
                new LapTick(900, .004f, 82, true, false, 1, 108_870));
        assertThat(laps).hasSize(4);
        assertThat(laps.get(1).complete()).isFalse();
        assertThat(laps.get(2)).isEqualTo(new AnalysisData.EvoLap(3, .320, .720, 108_870, true, true, false));
    }

    @Test
    void aSpectatorFinishInTheBoxCannotStartALapEvenWhenTheCounterAdvances() throws Exception {
        var path = directory.resolve("garage.csv");
        var format = RecordingCsvFormat.EVO_EXTENDED;
        try (var writer = Files.newBufferedWriter(path)) {
            writer.write(format.header());
            writer.newLine();
            for (int i = 0; i < 6; i++) {
                var graphics = new TelemetryFrame.EvoDiagnostics(i, 2, 11 + i / 2, i % 2 == 0 ? 10 : 90_000,
                        90_000, 0, i % 2 == 0 ? .001f : .999f, 4, true, true, false, 5, true,
                        0, 0, 0, 100 + i, 0, 10);
                format.write(writer, i * 100_000_000L,
                        new TelemetryFrame(i, 0, 0, 30, 1, 800, 0, .001f, null, graphics));
            }
        }
        var data = RallyAnalysisReader.read(path, null, () -> false);
        assertThat(data.laps()).containsExactly(new AnalysisData.EvoLap(1, 0, .5, null, false, false, true));
        assertThat(data.evoProgress()).isEmpty();
        assertThat(data.trajectory()).isEmpty();
        assertThat(data.instruments()).hasSize(6);
    }

    private record LapTick(int ms, float pos, int clock, boolean valid, boolean pit, int count, int last) {
        LapTick(int ms, float pos, int clock, boolean valid, boolean pit) {
            this(ms, pos, clock, valid, pit, 0, 0);
        }
    }

    private List<AnalysisData.EvoLap> readLaps(RecordingCsvFormat format, LapTick... ticks) throws Exception {
        var path = directory.resolve("laps.csv");
        try (var writer = Files.newBufferedWriter(path)) {
            writer.write(format.header());
            writer.newLine();
            for (var tick : ticks) {
                var graphics = new TelemetryFrame.EvoDiagnostics(tick.ms(), 2, tick.count(),
                        tick.clock(), tick.last(), 0, tick.pos(), 1, false, tick.pit(),
                        false, 5, tick.valid(), 0, 0, 0, 10 + tick.ms() * .05f, 0, 20);
                format.write(writer, tick.ms() * 1_000_000L,
                        new TelemetryFrame(tick.ms(), .5f, 0, 30, 5, 6000, 0, 180, null, graphics));
            }
        }
        return RallyAnalysisReader.read(path, null, () -> false).laps();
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
