package io.github.falconts50.racelogger.infrastructure.simulator.evo;

import io.github.falconts50.racelogger.domain.SessionMetadata;
import io.github.falconts50.racelogger.domain.TelemetryFrame;
import io.github.falconts50.racelogger.infrastructure.persistence.RecordingCsvFormat;
import org.junit.jupiter.api.Test;

import java.io.BufferedWriter;
import java.io.IOException;
import java.io.StringWriter;
import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;

import static org.assertj.core.api.Assertions.assertThat;

class EvoPagesTest {
    private static final ValueLayout.OfInt INT = ValueLayout.JAVA_INT.withOrder(ByteOrder.LITTLE_ENDIAN);
    private static final ValueLayout.OfFloat FLOAT = ValueLayout.JAVA_FLOAT.withOrder(ByteOrder.LITTLE_ENDIAN);

    @Test
    void readsSignedPhysicsChannelsOnlyWhileGraphicsReportsLiveDriving() {
        try (var arena = Arena.ofConfined()) {
            var physics = arena.allocate(EvoPages.PHYSICS_SIZE, 4);
            physics.set(INT, 0, -2);
            physics.set(FLOAT, 4, .25f);
            physics.set(FLOAT, 8, .5f);
            physics.set(FLOAT, 12, 23);
            physics.set(INT, 16, 4);
            physics.set(INT, 20, 6500);
            physics.set(FLOAT, 24, -.5f);
            physics.set(FLOAT, 28, 138);
            physics.set(FLOAT, 104, -10);
            physics.set(FLOAT, 108, 20);
            physics.set(FLOAT, 112, 30);
            physics.set(FLOAT, 116, 40);

            var graphics = arena.allocate(EvoPages.GRAPHICS_SIZE, 4);
            graphics.set(INT, 4, 2);
            var sample = EvoPages.read(physics.asReadOnly(), graphics.asReadOnly());
            assertThat(sample.packetId()).isEqualTo(-2);
            assertThat(sample.gas()).isEqualTo(.25f);
            assertThat(sample.brake()).isEqualTo(.5f);
            assertThat(sample.wheelSpeeds()).isEqualTo(new TelemetryFrame.WheelSpeeds(-10, 20, 30, 40));
            assertThat(sample.evoDiagnostics().status()).isEqualTo(2);
            for (int state : new int[]{0, 1, 3, 99}) {
                graphics.set(INT, 4, state);
                assertThat(EvoPages.read(physics, graphics)).as("graphics status %d", state).isNull();
            }
        }
    }

    @Test
    void keepsSignedHudAngleSeparateFromNormalizedPhysicsAndLeavesUnavailableCsvValuesEmpty() throws IOException {
        var csv = new StringWriter();
        try (var arena = Arena.ofConfined(); var out = new BufferedWriter(csv)) {
            var physics = arena.allocate(EvoPages.PHYSICS_SIZE, 4);
            var graphics = arena.allocate(EvoPages.LEGACY_GRAPHICS_SIZE, 4);
            graphics.set(INT, 4, 2);
            graphics.set(FLOAT, 160, 1.75f);
            int i = 0;
            for (int angle : new int[]{-90, 0, 90, Integer.MIN_VALUE, 1441}) {
                graphics.set(INT, 156, angle);
                physics.set(FLOAT, 24, .25f);
                var frame = EvoPages.read(physics.asReadOnly(), graphics.asReadOnly());
                assertThat(frame.steeringRaw()).isEqualTo(.25f);
                assertThat(frame.evoDiagnostics().currentKm()).isEqualTo(1.75f);
                RecordingCsvFormat.EVO_STEERING.write(out, i++, frame);
            }
        }
        assertThat(RecordingCsvFormat.EVO_STEERING.header())
                .isEqualTo(RecordingCsvFormat.EVO_EXTENDED.header() + ",evo_steer_degrees");
        var rows = csv.toString().lines().map(line -> line.split(",", -1)).toList();
        assertThat(rows).allSatisfy(row -> {
            assertThat(row).hasSize(46);
            assertThat(row[7]).isEqualTo("0.25");
        });
        assertThat(rows).extracting(row -> row[45]).containsExactly("-90", "0", "90", "", "");
    }

    @Test
    void withholdsSteeringForAmbiguousMultiplayerCamera() {
        try (var arena = Arena.ofConfined()) {
            var physics = arena.allocate(EvoPages.PHYSICS_SIZE, 4);
            var page = arena.allocate(EvoPages.GRAPHICS_SIZE, 4);
            page.set(INT, 4, 2);
            page.set(INT, 156, 130);
            page.set(ValueLayout.JAVA_BYTE, 3852, (byte) 2);
            page.set(INT, 24, 45);
            assertThat(EvoPages.read(physics, page).evoSteerDegrees()).isNull();
            page.set(INT, 8, 45);
            assertThat(EvoPages.read(physics, page).evoSteerDegrees()).isEqualTo(130);
            page.set(INT, 20, 1);
            assertThat(EvoPages.read(physics, page).evoSteerDegrees()).isNull();
        }
    }

    @Test
    void readsLapPositionAndAbsFromDocumentedEvoOffsets() {
        try (var arena = Arena.ofConfined()) {
            var physics = arena.allocate(EvoPages.PHYSICS_SIZE, 4);
            var graphics = arena.allocate(EvoPages.GRAPHICS_SIZE, 4);
            physics.set(INT, 0, 100);
            physics.set(FLOAT, 44, -0.75f);
            physics.set(FLOAT, 48, 0.1f);
            physics.set(FLOAT, 52, 1.2f);
            physics.set(FLOAT, 88, 27.1f);
            physics.set(FLOAT, 92, 26.9f);
            physics.set(FLOAT, 152, 86.5f);
            physics.set(FLOAT, 156, 87.5f);
            physics.set(FLOAT, 640, .12f);
            physics.set(FLOAT, 648, .25f);
            graphics.set(INT, 0, 50);
            graphics.set(INT, 4, 2);
            graphics.set(INT, 2384, 7);
            graphics.set(INT, 188, 12345);
            graphics.set(INT, 2396, 98765);
            graphics.set(FLOAT, 160, 1.75f);
            graphics.set(FLOAT, 1244, .45f);
            graphics.set(INT, 1388, 1);
            graphics.set(ValueLayout.JAVA_BYTE, 3119, (byte) 1);
            graphics.set(ValueLayout.JAVA_BYTE, 3120, (byte) 1);
            graphics.set(ValueLayout.JAVA_BYTE, 45, (byte) 1);
            graphics.set(ValueLayout.JAVA_BYTE, 46, (byte) 1);
            graphics.set(ValueLayout.JAVA_BYTE, 1874, (byte) 5);
            graphics.set(ValueLayout.JAVA_BYTE, 3121, (byte) 1);
            graphics.set(FLOAT, 3124, 150f);
            graphics.set(FLOAT, 3132, -60f);
            var info = EvoPages.read(physics, graphics).evoDiagnostics();
            assertThat(info.graphicsPacketId()).isEqualTo(50);
            assertThat(info.completedLaps()).isEqualTo(7);
            assertThat(info.currentLapTimeMs()).isEqualTo(12345);
            assertThat(info.lastLapTimeMs()).isEqualTo(98765);
            assertThat(info.normalizedPosition()).isEqualTo(.45f);
            assertThat(info.inPitLane()).isTrue();
            assertThat(info.inPitBox()).isTrue();
            assertThat(info.absActive()).isTrue();
            assertThat(info.absLevel()).isEqualTo(5);
            assertThat(info.accGx()).isEqualTo(-.75f);
            assertThat(info.accGz()).isEqualTo(1.2f);
            assertThat(info.candidateCarX()).isEqualTo(150f);
            assertThat(info.candidateCarZ()).isEqualTo(-60f);
            var tyres = EvoPages.read(physics, graphics).evoTyres();
            assertThat(tyres.pressurePsi().frontLeft()).isEqualTo(27.1f);
            assertThat(tyres.pressurePsi().frontRight()).isEqualTo(26.9f);
            assertThat(tyres.coreTempC().frontLeft()).isEqualTo(86.5f);
            assertThat(tyres.slipRatio().rearLeft()).isEqualTo(.25f);
            assertThat(tyres.tcActive()).isTrue();
        }
    }

    @Test
    void followsBothWordsOfThePlayerIdEvenWhenSlotsMove() {
        try (var arena = Arena.ofConfined()) {
            var physics = arena.allocate(EvoPages.PHYSICS_SIZE, 4);
            var page = arena.allocate(EvoPages.GRAPHICS_SIZE, 4);
            page.set(INT, 4, 2);
            page.set(ValueLayout.JAVA_BYTE, 3852, (byte) 2);
            page.set(INT, 8, 41);
            page.set(INT, 20, 42);
            page.set(INT, 24, 41);
            page.set(INT, 36, 42);
            page.set(INT, 3940, 41); // Same first word, different driver.
            page.set(FLOAT, 3124, -999);
            page.set(INT, 3940 + 59 * 16, 41);
            page.set(INT, 3940 + 59 * 16 + 12, 42);
            page.set(FLOAT, 3124 + 59 * 12, 150);
            page.set(FLOAT, 3128 + 59 * 12, 20);
            page.set(FLOAT, 3132 + 59 * 12, -60);
            var info = EvoPages.read(physics, page.asReadOnly()).evoDiagnostics();
            assertThat(info.candidateCarX()).isEqualTo(150);
            assertThat(info.candidateCarY()).isEqualTo(20);
            assertThat(info.candidateCarZ()).isEqualTo(-60);
            page.set(INT, 3940 + 12, 42); // Duplicate during a slot update.
            assertThat(EvoPages.read(physics, page).evoDiagnostics().candidateCarX()).isZero();
            page.set(INT, 3940 + 59 * 16 + 12, 0);
            assertThat(EvoPages.read(physics, page).evoDiagnostics().candidateCarX()).isEqualTo(-999);
            page.set(INT, 3940 + 12, 0);
            assertThat(EvoPages.read(physics, page).evoDiagnostics().candidateCarX()).isZero();
        }
    }

    @Test
    void legacyCoordinatesAreUsedOnlyForAnUnambiguousSingleCar() {
        try (var arena = Arena.ofConfined()) {
            var physics = arena.allocate(EvoPages.PHYSICS_SIZE, 4);
            var page = arena.allocate(3944, 4);
            page.set(INT, 4, 2);
            page.set(FLOAT, 3124, 120);
            page.set(FLOAT, 1244, .45f);
            assertThat(EvoPages.read(physics, page).evoDiagnostics().candidateCarX()).isEqualTo(120);
            page.set(ValueLayout.JAVA_BYTE, 3852, (byte) 2);
            var unknown = EvoPages.read(physics, page).evoDiagnostics();
            assertThat(unknown.candidateCarX()).isZero();
            assertThat(unknown.normalizedPosition()).isEqualTo(.45f);
            page.set(ValueLayout.JAVA_BYTE, 3852, (byte) 0);
            page.set(FLOAT, 3124 + 12, 72);
            assertThat(EvoPages.read(physics, page).evoDiagnostics().candidateCarX()).isZero();
        }
    }

    @Test
    void observingAnotherCarDoesNotRecordItsLapsAsThePlayers() {
        try (var arena = Arena.ofConfined()) {
            var physics = arena.allocate(EvoPages.PHYSICS_SIZE, 4);
            var page = arena.allocate(EvoPages.GRAPHICS_SIZE, 4);
            physics.set(INT, 20, 2200);
            page.set(INT, 4, 2);
            page.set(INT, 8, 10);
            page.set(INT, 24, 11);
            page.set(INT, 2384, 9);
            page.set(INT, 188, 1200);
            page.set(INT, 2396, 92000);
            page.set(FLOAT, 1244, .01f);
            page.set(FLOAT, 3124, 221);
            var frame = EvoPages.read(physics, page);
            assertThat(frame.rpm()).isEqualTo(2200);
            var info = frame.evoDiagnostics();
            assertThat(info.normalizedPosition()).isEqualTo(-1);
            assertThat(info.completedLaps()).isZero();
            assertThat(info.currentLapTimeMs()).isZero();
            assertThat(info.lastLapTimeMs()).isZero();
            assertThat(info.candidateCarX()).isZero();
        }
    }

    @Test
    void readsCarFromGraphicsAndTrackFromStaticWithoutTakingMalformedLabels() {
        try (var arena = Arena.ofConfined()) {
            var staticPage = arena.allocate(EvoPages.STATIC_SIZE);
            var graphics = arena.allocate(EvoPages.GRAPHICS_SIZE);
            var track = "Imola".getBytes(StandardCharsets.UTF_8);
            var car = "Porsche 911 Rennsport".getBytes(StandardCharsets.UTF_8);
            MemorySegment.copy(track, 0, staticPage, ValueLayout.JAVA_BYTE, 136, track.length);
            MemorySegment.copy(car, 0, graphics, ValueLayout.JAVA_BYTE, 3086, car.length);
            graphics.set(INT, 4, 2);
            assertThat(EvoPages.metadata(staticPage, graphics))
                    .isEqualTo(SessionMetadata.fromSimulator("Imola", "Porsche 911 Rennsport"));
            graphics.set(INT, 4, 3); // Never attribute stale graphics labels outside LIVE.
            assertThat(EvoPages.metadata(staticPage, graphics))
                    .isEqualTo(SessionMetadata.fromSimulator("Imola", ""));
            graphics.set(INT, 4, 2);
            graphics.set(ValueLayout.JAVA_BYTE, 3086, (byte)0xff);
            assertThat(EvoPages.metadata(staticPage, graphics).car()).isEmpty();
        }
    }

    @Test
    void joinsLivePlayerNameWithoutBorrowingSpectatorOrStaleHudLabels() {
        try (var arena = Arena.ofConfined()) {
            var page = arena.allocate(EvoPages.GRAPHICS_SIZE, 4);
            page.set(INT, 4, 2);
            page.setString(3020, "  Гонщик ");
            page.setString(3053, " Семь ");
            page.setString(3086, "Porsche");
            assertThat(EvoPages.metadata(null, page).nickname()).isEmpty();
            page.set(ValueLayout.JAVA_BYTE, 3852, (byte) 1);
            assertThat(EvoPages.metadata(null, page).nickname()).isEqualTo("Гонщик Семь");
            page.set(ValueLayout.JAVA_BYTE, 3852, (byte) 2);
            assertThat(EvoPages.metadata(null, page).nickname()).isEmpty();
            page.set(INT, 8, 41);
            page.set(INT, 24, 41);
            page.set(INT, 36, 7);
            assertThat(EvoPages.metadata(null, page).nickname()).isEmpty();
            page.set(INT, 20, 7);
            assertThat(EvoPages.metadata(null, page))
                    .isEqualTo(SessionMetadata.fromSimulator("", "Porsche").withNickname("Гонщик Семь"));
            page.set(INT, 8, 0);
            page.set(INT, 24, 0); // Matching high halves alone form a nonzero player UID.
            page.setString(3020, "");
            assertThat(EvoPages.metadata(null, page).nickname()).isEqualTo("Семь");
            page.setString(3020, "a".repeat(32));
            page.setString(3053, "b".repeat(32));
            assertThat(EvoPages.metadata(null, page).nickname()).isEqualTo("a".repeat(32) + " " + "b".repeat(32));
            page.set(INT, 4, 1);
            assertThat(EvoPages.metadata(null, page).nickname()).isEmpty();
        }
    }

    @Test
    void readsOnlyConsistentAxleLabelsForLivePlayer() {
        try (var arena = Arena.ofConfined()) {
            var page = arena.allocate(EvoPages.GRAPHICS_SIZE, 4);
            page.set(INT, 4, 2);
            page.setString(256, "Front model");
            page.setString(801, "Rear model");
            assertThat(EvoPages.metadata(null, page).tyres())
                    .isEqualTo(new SessionMetadata.TyreLabels("", "Front model", "Rear model"));
            page.setString(512, "Other");
            assertThat(EvoPages.metadata(null, page).tyres().front()).isEmpty();
            page.set(INT, 8, 1);
            assertThat(EvoPages.metadata(null, page).tyres()).isNull();
            page.set(INT, 8, 0);
            page.set(INT, 4, 3);
            assertThat(EvoPages.metadata(null, page).tyres()).isNull();
        }
    }

    @Test
    void acceptsTerminatedUtf8TrackAndRejectsIncompleteAndMalformedLabels() {
        byte[] bytes = new byte[169];
        byte[] track = "Nürburgring".getBytes(StandardCharsets.UTF_8);
        System.arraycopy(track, 0, bytes, 136, track.length);
        assertThat(EvoPages.metadata(MemorySegment.ofArray(bytes)))
                .isEqualTo(SessionMetadata.fromSimulator("Nürburgring", ""));
        assertThat(EvoPages.metadata(MemorySegment.ofArray(bytes).asSlice(0, 168)))
                .isEqualTo(SessionMetadata.unknown());
        Arrays.fill(bytes, 136, 169, (byte)'x');
        assertThat(EvoPages.metadata(MemorySegment.ofArray(bytes))).isEqualTo(SessionMetadata.unknown());
        bytes[137] = 0;
        bytes[136] = (byte) 0xff;
        assertThat(EvoPages.metadata(MemorySegment.ofArray(bytes))).isEqualTo(SessionMetadata.unknown());
    }
}
