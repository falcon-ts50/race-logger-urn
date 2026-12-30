package io.github.falconts50.racelogger.infrastructure.persistence;

import io.github.falconts50.racelogger.domain.SessionMetadata;
import io.github.falconts50.racelogger.domain.TelemetryFrame;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class CsvRecordingNamesTest {
    private static final Instant START = Instant.parse("2026-12-03T12:00:00Z");
    private static final Clock CLOCK = Clock.fixed(START, ZoneId.of("Europe/Moscow"));
    @TempDir Path temp;

    @Test
    void createsReadableNamesAndUsesOneDailyCounterAcrossDifferentLabels() throws Exception {
        var store = store();
        UUID first = UUID.randomUUID();
        var metadata = SessionMetadata.unknown().withOverrides("Свердловск / Север", "Lancia 037");
        try (var writer = store.create(first, START, metadata)) {
            RecordingCsvFormat.RALLY.write(writer, 123, new TelemetryFrame(7, .5f, 0, 20, 2, 3000, 0, 80));
        }
        UUID second = UUID.randomUUID();
        try (var ignored = store.create(second)) { }

        var descriptor = store.descriptor(first);
        assertThat(descriptor.fileName()).isEqualTo("2026-12-03_001_Свердловск-Север_Lancia-037.csv");
        assertThat(descriptor.diagnosticsFileName()).isEqualTo("2026-12-03_001_Свердловск-Север_Lancia-037-diagnostics.json");
        assertThat(descriptor.createdAt()).isEqualTo(START);
        assertThat(descriptor.metadata()).isEqualTo(metadata);
        assertThat(descriptor.legacy()).isFalse();
        assertThat(store.descriptor(second).fileName()).isEqualTo("2026-12-03_002_unknown-track_unknown-car.csv");
        var rows = Files.readAllLines(store.path(first));
        assertThat(rows).hasSize(2);
        assertThat(rows.get(1)).startsWith("123,7,");
        assertThat(Files.readString(temp.resolve(".sessions/2026-12-03_001.json"))).contains(first.toString());
    }

    @Test
    void nicknameIsEscapedOnlyInFileNamesAndSurvivesRestart() throws Exception {
        var store = store();
        UUID id = UUID.randomUUID();
        var metadata = SessionMetadata.fromSimulator("Imola", "Porsche").withNickname("../Пилот\\7:*?");
        try (var ignored = store.create(id, START, metadata)) { }

        var restarted = store();
        var descriptor = restarted.descriptor(id);
        assertThat(descriptor.metadata()).isEqualTo(metadata);
        assertThat(descriptor.fileName()).isEqualTo("2026-12-03_001_Пилот-7_Imola_Porsche.csv");
        assertThat(descriptor.diagnosticsFileName()).isEqualTo("2026-12-03_001_Пилот-7_Imola_Porsche-diagnostics.json");
        assertThat(restarted.path(id).getParent()).isEqualTo(temp);
        assertThat(RecordingFileNames.csv(descriptor.recordingDate(), 2, metadata.withNickname("ＣＯＮ")))
                .isEqualTo("2026-12-03_002_label-CON_Imola_Porsche.csv");
        assertThat(RecordingFileNames.csv(descriptor.recordingDate(), 3, metadata.withNickname("../")))
                .isEqualTo("2026-12-03_003_Imola_Porsche.csv");
    }

    @Test
    void nicknameLeavesRoomForUnicodeLabelsAndTheLongestSidecarSuffix() {
        var metadata = SessionMetadata.fromSimulator("Т".repeat(128), "車".repeat(128)).withNickname("名".repeat(32));
        var csv = RecordingFileNames.csv(LocalDate.parse("2026-12-03"), Integer.MAX_VALUE, metadata);
        assertThat(csv).startsWith("2026-12-03_2147483647_" + "名".repeat(32) + "_Т").endsWith("車.csv");
        assertThat(RecordingFileNames.diagnostics(csv).getBytes(StandardCharsets.UTF_8).length).isLessThan(255);
        var driver = metadata.withNickname("名".repeat(32) + " " + "姓".repeat(32));
        var namedCsv = RecordingFileNames.csv(LocalDate.parse("2026-12-03"), Integer.MAX_VALUE, driver);
        assertThat(namedCsv).contains("名-姓").endsWith("車.csv");
        assertThat(RecordingFileNames.diagnostics(namedCsv).getBytes(StandardCharsets.UTF_8).length).isLessThan(255);
    }

    @Test
    void choosesDateAtRequestTimeInConfiguredClockZoneAndRestartsCounterAtMidnight() throws Exception {
        var store = store();
        UUID before = UUID.randomUUID();
        UUID after = UUID.randomUUID();
        Instant beforeMidnight = Instant.parse("2026-12-03T20:59:59Z");
        Instant afterMidnight = beforeMidnight.plusSeconds(1);
        try (var ignored = store.create(before, beforeMidnight, SessionMetadata.unknown())) { }
        try (var ignored = store.create(after, afterMidnight, SessionMetadata.unknown())) { }

        assertThat(store.descriptor(before).recordingDate()).isEqualTo(LocalDate.parse("2026-12-03"));
        assertThat(store.descriptor(after).recordingDate()).isEqualTo(LocalDate.parse("2026-12-04"));
        assertThat(store.descriptor(after).createdAt()).isEqualTo(afterMidnight);
        assertThat(store.descriptor(before).sequence()).isEqualTo(1);
        assertThat(store.descriptor(after).sequence()).isEqualTo(1);
        assertThat(store.list()).containsExactly(after, before);
    }

    @Test
    void restoresCsvByStableIdentityAfterRestartEvenWithoutFinalDiagnostics() throws Exception {
        var firstStore = store();
        UUID id = UUID.randomUUID();
        try (var writer = firstStore.create(id)) { writer.write("saved telemetry"); }
        var expected = firstStore.descriptor(id);
        var restarted = new CsvRecordingStore(temp.toString(), Clock.fixed(START.plusSeconds(86_400), ZoneId.of("UTC")));

        assertThat(restarted.path(id)).isEqualTo(firstStore.path(id));
        assertThat(restarted.descriptor(id)).isEqualTo(expected);
        assertThat(restarted.listDescriptors()).containsExactly(expected);
        assertThat(restarted.exists(id)).isTrue();
        assertThat(Files.readString(restarted.path(id))).endsWith("saved telemetry");
        assertThat(restarted.diagnosticsPath(id)).doesNotExist();
        UUID next = UUID.randomUUID();
        try (var ignored = restarted.create(next, START, SessionMetadata.unknown())) { }
        assertThat(restarted.descriptor(next).sequence()).isEqualTo(2);
    }

    @Test
    void leavesLegacyCsvAndSidecarNamesAndContentsUnchanged() throws Exception {
        UUID withSidecar = UUID.randomUUID();
        UUID withoutSidecar = UUID.randomUUID();
        Files.writeString(temp.resolve(withSidecar + ".csv"), "old csv");
        Files.writeString(temp.resolve(withSidecar + "-diagnostics.json"), "old diagnostics");
        Files.writeString(temp.resolve(withoutSidecar + ".csv"), "older csv");
        var store = store();

        assertThat(store.list()).containsExactlyInAnyOrder(withSidecar, withoutSidecar);
        assertThat(store.descriptor(withSidecar).legacy()).isTrue();
        assertThat(store.descriptor(withoutSidecar).fileName()).isEqualTo(withoutSidecar + ".csv");
        assertThat(Files.readString(store.path(withSidecar))).isEqualTo("old csv");
        assertThat(Files.readString(store.diagnosticsPath(withSidecar))).isEqualTo("old diagnostics");
        assertThatThrownBy(() -> store.create(withSidecar)).isInstanceOf(FileAlreadyExistsException.class);
        assertThat(Files.readString(store.path(withSidecar))).isEqualTo("old csv");
    }

    @Test
    void skipsCopiedFilesAndCrashReservationsWithoutClaimingTheirContents() throws Exception {
        Path reservations = Files.createDirectory(temp.resolve(".sessions"));
        Files.createFile(reservations.resolve("2026-12-03_006.json"));
        Files.writeString(reservations.resolve("2026-12-03_009.json"), "{unfinished");
        Path copiedCsv = temp.resolve("2026-12-03_004_unknown-track_unknown-car.csv");
        Path copiedDiagnostics = temp.resolve("2026-12-03_011_unknown-track_unknown-car-diagnostics.json");
        Files.writeString(copiedCsv, "copied telemetry");
        Files.writeString(copiedDiagnostics, "copied diagnostics");
        var store = store();
        UUID id = UUID.randomUUID();
        try (var ignored = store.create(id)) { }

        assertThat(store.descriptor(id).sequence()).isEqualTo(12);
        assertThat(store.list()).containsExactly(id);
        assertThat(Files.readString(copiedCsv)).isEqualTo("copied telemetry");
        assertThat(Files.readString(copiedDiagnostics)).isEqualTo("copied diagnostics");
        assertThat(store.path(id)).isNotEqualTo(copiedCsv);
        assertThat(store.diagnosticsPath(id)).isNotEqualTo(copiedDiagnostics);
        assertThat(Files.size(reservations.resolve("2026-12-03_006.json"))).isZero();
    }

    @Test
    void retriesAnIncompleteReservationWhenAnotherProcessFinishesPublishingIt() throws Exception {
        var creator = store();
        UUID id = UUID.randomUUID();
        try (var ignored = creator.create(id)) { }
        Path manifest = temp.resolve(".sessions/2026-12-03_001.json");
        String completeManifest = Files.readString(manifest);
        Files.writeString(manifest, "");
        var observer = store();
        assertThat(observer.list()).isEmpty();

        Files.writeString(manifest, completeManifest);
        assertThat(observer.list()).containsExactly(id);
        assertThat(observer.descriptor(id)).isEqualTo(creator.descriptor(id));
    }

    @Test
    void rejectsManifestPathTraversalAndKeepsItsSequenceReserved() throws Exception {
        Path directory = temp.resolve("recordings");
        var creator = new CsvRecordingStore(directory.toString(), CLOCK);
        UUID rejectedId = UUID.randomUUID();
        try (var ignored = creator.create(rejectedId)) { }
        var original = creator.descriptor(rejectedId);
        Path manifest = directory.resolve(".sessions/2026-12-03_001.json");
        Files.writeString(manifest, Files.readString(manifest).replace('"' + original.fileName() + '"', "\"../outside.csv\""));
        Path outside = Files.writeString(temp.resolve("outside.csv"), "unrelated file");
        var restarted = new CsvRecordingStore(directory.toString(), CLOCK);

        assertThat(restarted.list()).isEmpty();
        assertThat(restarted.exists(rejectedId)).isFalse();
        assertThatThrownBy(() -> restarted.descriptor(rejectedId)).isInstanceOf(NoSuchFileException.class);
        assertThat(restarted.path(rejectedId)).isNotEqualTo(outside);
        UUID next = UUID.randomUUID();
        try (var ignored = restarted.create(next)) { }
        assertThat(restarted.descriptor(next).sequence()).isEqualTo(2);
        assertThat(Files.readString(outside)).isEqualTo("unrelated file");
        assertThat(directory.resolve(original.fileName())).exists();
    }

    @Test
    void independentStoreInstancesAllocateDistinctNumbersEvenWithDifferentLabels() throws Exception {
        var gate = new CyclicBarrier(4);
        List<Future<RecordingDescriptor>> results = new ArrayList<>();
        List<RecordingDescriptor> recordings = new ArrayList<>();
        try (var executor = Executors.newFixedThreadPool(4)) {
            for (int i = 0; i < 4; i++) {
                int track = i;
                results.add(executor.submit(() -> {
                    var independent = store();
                    UUID id = UUID.randomUUID();
                    gate.await(10, TimeUnit.SECONDS);
                    try (var ignored = independent.create(id, START, SessionMetadata.unknown().withOverrides("Track " + track, "Car"))) { }
                    return independent.descriptor(id);
                }));
            }
            for (var result : results) recordings.add(result.get(20, TimeUnit.SECONDS));
        }

        assertThat(recordings).extracting(RecordingDescriptor::sequence).containsExactlyInAnyOrder(1, 2, 3, 4);
        assertThat(recordings).extracting(RecordingDescriptor::fileName).doesNotHaveDuplicates();
        assertThat(store().listDescriptors()).containsExactlyInAnyOrderElementsOf(recordings);
    }

    @Test
    void normalizesUnicodeAndWindowsReservedNamesAndRemovesPathSyntax() throws Exception {
        var store = store();
        UUID id = UUID.randomUUID();
        var metadata = SessionMetadata.unknown().withOverrides("ＣＯＮ", "../Тест\\Лада: 2108*?\"<>|. ");
        try (var ignored = store.create(id, START, metadata)) { }

        assertThat(store.descriptor(id).fileName()).isEqualTo("2026-12-03_001_label-CON_Тест-Лада-2108.csv");
        assertThat(store.path(id).getParent()).isEqualTo(temp);
        assertThat(store.path(id)).isRegularFile();
        assertThat(store.descriptor(id).metadata()).isEqualTo(metadata);
    }

    @Test
    void boundsVeryLongUnicodeLabelsWithoutBreakingCodePointsOrFilesystemLimits() throws Exception {
        var store = store();
        UUID id = UUID.randomUUID();
        String supplementaryLetter = new String(Character.toChars(0x10400));
        var metadata = SessionMetadata.unknown().withOverrides("A".repeat(128), supplementaryLetter.repeat(64));
        try (var ignored = store.create(id, START, metadata)) { }

        assertThat(store.descriptor(id).fileName()).isEqualTo("2026-12-03_001_" + "A".repeat(48) + "_" + supplementaryLetter.repeat(24) + ".csv");
        assertThat(store.descriptor(id).diagnosticsFileName().getBytes(StandardCharsets.UTF_8).length).isLessThan(255);
        assertThat(store.path(id)).isRegularFile();
    }

    @Test
    void expandsBeyondThreeDigitsAndSortsEqualTimestampsByNumericSequenceNewestFirst() throws Exception {
        Files.createDirectories(temp.resolve(".sessions"));
        Files.createFile(temp.resolve(".sessions/2026-12-03_998.json"));
        var store = store();
        UUID first = UUID.randomUUID();
        UUID second = UUID.randomUUID();
        try (var ignored = store.create(first)) { }
        try (var ignored = store.create(second)) { }

        assertThat(store.descriptor(first).sequence()).isEqualTo(999);
        assertThat(store.descriptor(second).fileName()).startsWith("2026-12-03_1000_");
        assertThat(store.list()).containsExactly(second, first);
        assertThatThrownBy(() -> store.create(first)).isInstanceOf(FileAlreadyExistsException.class);
    }

    private CsvRecordingStore store() { return new CsvRecordingStore(temp.toString(), CLOCK); }
}
