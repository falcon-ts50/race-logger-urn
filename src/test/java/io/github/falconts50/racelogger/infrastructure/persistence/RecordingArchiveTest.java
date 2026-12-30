package io.github.falconts50.racelogger.infrastructure.persistence;

import io.github.falconts50.racelogger.application.RecordingStatus;
import io.github.falconts50.racelogger.domain.SessionMetadata;
import io.github.falconts50.racelogger.application.diagnostics.SessionDiagnostics;
import io.github.falconts50.racelogger.application.measurement.ProbePage;
import io.github.falconts50.racelogger.application.measurement.ProbeRecorder;
import io.github.falconts50.racelogger.infrastructure.simulator.acr.RallyChannelCsv;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.junit.jupiter.api.io.TempDir;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.assertj.core.api.Assertions.*;

class RecordingArchiveTest {
    @TempDir Path home;

    private RecordingLibrary library(String name) {
        var path = home.resolve(name).toString();
        var store = new CsvRecordingStore(path);
        return new RecordingLibrary(store, new ProbeRecordingStore(store), path, home.toString());
    }

    private byte[] share(RecordingLibrary.Source source, UUID id) throws IOException {
        var out = new ByteArrayOutputStream();
        RecordingArchive.prepare(source, id).write(out);
        return out.toByteArray();
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "Пилот 7"})
    void sharesOptionalDriverNameWithoutRenamingOlderArchives(String nickname) throws Exception {
        var source = library("sender").resolve(null);
        var store = source.recordings();
        var id = UUID.randomUUID();
        var now = Instant.now();
        var metadata = SessionMetadata.fromSimulator("Imola", "Porsche").withNickname(nickname);
        try (var writer = store.create(id, now, metadata)) {
            writer.write("0,1,0,0,10,2,900,0,0\n");
        }
        var status = new RecordingStatus(RecordingStatus.State.COMPLETED, id.toString(), 1, 0, 0, 0,
                1, "Done", null, null);
        store.saveDiagnostics(id, new SessionDiagnostics(2, id.toString(), null, now, now, now,
                null, null, status, store.descriptor(id)));
        var archive = RecordingArchive.prepare(source, id);
        var json = new String(archive.metadata(), StandardCharsets.UTF_8);
        if (nickname.isEmpty()) {
            assertThat(json).doesNotContain("\"nickname\"");
            assertThat(archive.name()).endsWith("_001_Imola_Porsche.zip");
        } else {
            assertThat(json).contains("\"nickname\"");
            assertThat(archive.name()).endsWith("_001_Пилот-7_Imola_Porsche.zip");
        }

        var target = library("recipient");
        var bytes = share(source, id);
        target.archives().save(new ByteArrayInputStream(bytes), () -> false);
        var entry = target.history().recordings().getFirst();
        assertThat(entry.recording()).isEqualTo(store.descriptor(id));
        assertThat(target.resolve(entry.source()).recordings().readDiagnostics(id).recordingFile().metadata())
                .isEqualTo(metadata);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void roundTripIncludesOnlySelectedRunAndFinalizedProbeAndSurvivesRestart(boolean compact) throws Exception {
        var source = library("sender").resolve(null);
        var store = source.recordings();
        var id = UUID.randomUUID();
        var settings = new SessionMetadata.SteeringSettings(900, true);
        String driver = "И".repeat(32) + " " + "Ф".repeat(32);
        var metadata = SessionMetadata.unknown().withSimulatorSteering(settings).withNickname(driver);
        try (var writer = store.create(id, Instant.now(), metadata)) {
            writer.write("0,1,0,0,10,2,900,0,0\n");
        }
        try (var other = store.create(UUID.randomUUID())) { other.write("unrelated"); }
        assertThatThrownBy(() -> share(source, id)).isInstanceOf(IOException.class);
        var now = Instant.parse("2026-12-20T12:00:00Z");
        var status = new RecordingStatus(RecordingStatus.State.COMPLETED, id.toString(), 1, 0, 0, 0,
                1, "Done", null, null);
        store.saveDiagnostics(id, new SessionDiagnostics(2, id.toString(), null, now, now, now,
                null, null, status, store.descriptor(id)));
        var primary = store.descriptor(id).fileName();
        var stem = primary.substring(0, primary.length() - 4);
        String suffix = compact ? "-channels" : "-probe";
        var probe = Files.writeString(source.directory().resolve(stem + suffix + ".csv"), "channel data");
        var output = new ProbeRecordingStore.Output(primary, probe, source.directory().resolve(stem + suffix + ".json"), null);
        var channelStatus = new ProbeRecorder.Status(id.toString(), "COMPLETED", 1, 1, 0, 0, 1,
                "Done", probe.getFileName().toString());
        var pages = List.of(new ProbePage("graphics", "graphics", 128, true, null));
        source.probes().finish(output, compact
                ? new ProbeRecorder.CompactReport(1, RallyChannelCsv.SIMULATOR, RallyChannelCsv.LAYOUT, "test",
                        id.toString(), primary, now, now, 10, 512, pages, channelStatus)
                : new ProbeRecorder.Report(1, id.toString(), primary, now, now, null, 512, pages, channelStatus));
        assertThat(source.probes().finalizedCsv(id, now)).isEqualTo(probe);
        byte[] bytes = share(source, id);
        var receiver = library("recipient").archives();
        var imported = receiver.save(new ByteArrayInputStream(bytes), () -> false);
        assertThat(imported.duplicate()).isFalse();
        assertThat(receiver.save(new ByteArrayInputStream(bytes), () -> false).duplicate()).isTrue();
        var restarted = library("recipient");
        var entries = restarted.history().recordings();
        assertThat(entries).hasSize(1);
        var entry = entries.getFirst();
        assertThat(entry.analysisAvailable()).isTrue();
        assertThat(entry.imported()).isTrue();
        assertThat(entry.recording()).isEqualTo(store.descriptor(id));
        assertThat(entry.recording().metadata().simulatorSteering()).isEqualTo(settings);
        assertThat(entry.recording().metadata().nickname()).isEqualTo(driver);
        var copy = restarted.resolve(entry.source());
        assertThat(Files.mismatch(copy.recordings().path(id), store.path(id))).isEqualTo(-1L);
        assertThat(Files.mismatch(copy.probes().finalizedCsv(id, now), probe)).isEqualTo(-1L);
        Files.writeString(probe, "changed");
        var different = share(source, id);
        assertThatThrownBy(() -> receiver.save(new ByteArrayInputStream(different), () -> false))
                .isInstanceOf(RecordingArchive.Conflict.class);
        assertThat(Files.readString(copy.probes().finalizedCsv(id, now))).isEqualTo("channel data");

        var downloads = Files.createDirectories(home.resolve("Downloads"));
        String name = "Заезд (1).zip";
        Path zip = Files.write(downloads.resolve(name), bytes);
        var outside = Files.write(home.resolve("other.zip"), bytes);
        assertThat(RecordingDeletion.preview(restarted, copy.id(), id, () -> false, "../other.zip").download()).isNull();
        assertThat(RecordingDeletion.preview(restarted, copy.id(), id, () -> false, outside.toString()).download()).isNull();
        assertThat(RecordingDeletion.preview(restarted, copy.id(), id, () -> false, "missing.zip").download()).isNull();
        Path alternate = Files.write(downloads.resolve("different.zip"), different);
        assertThat(RecordingDeletion.preview(restarted, copy.id(), id, () -> false, "different.zip").download()).isNull();
        var preview = RecordingDeletion.preview(restarted, copy.id(), id, () -> false, name);
        assertThat(preview.download().path()).isEqualTo(zip.toString());
        assertThat(preview.files()).contains(primary, stem + "-diagnostics.json", stem + suffix + ".csv", stem + suffix + ".json");
        RecordingDeletion.delete(restarted, copy.id(), id, () -> false, preview.version());
        assertThat(restarted.history().recordings()).isEmpty();
        assertThat(imported.directory()).doesNotExist();
        assertThat(zip).exists();
        assertThat(store.path(id)).exists();
        assertThat(probe).exists();
        assertThat(restarted.archives().save(new ByteArrayInputStream(bytes), () -> false).duplicate()).isFalse();
        assertThat(restarted.history().recordings()).hasSize(1);
        var next = RecordingDeletion.preview(restarted, copy.id(), id, () -> false, name);
        Files.write(zip, different);
        assertThatThrownBy(() -> RecordingDeletion.delete(restarted, copy.id(), id, () -> false, next.version(),
                name, next.download().version())).isInstanceOf(RecordingDeletion.Changed.class);
        assertThat(restarted.history().recordings()).hasSize(1);
        assertThat(Files.readAllBytes(zip)).isEqualTo(different);
        Files.write(zip, bytes);
        var verified = RecordingDeletion.preview(restarted, copy.id(), id, () -> false, name);
        RecordingDeletion.delete(restarted, copy.id(), id, () -> false, verified.version(), name, verified.download().version());
        assertThat(zip).doesNotExist();
        assertThat(alternate).exists();
        assertThat(outside).exists();
        assertThat(restarted.history().recordings()).isEmpty();
        assertThat(store.path(id)).exists();
        assertThat(probe).exists();
    }

    @Test
    void legacyUuidCsvKeepsItsIdentityWithoutAReservation() throws Exception {
        var source = library("legacy").resolve(null);
        var id = UUID.randomUUID();
        var store = source.recordings();
        Files.createDirectories(source.directory());
        Files.writeString(store.path(id), RecordingCsvFormat.RALLY.header() + "\n0,1,0,0,10,2,900,0,0\n");
        var now = Instant.now();
        var status = new RecordingStatus(RecordingStatus.State.COMPLETED, id.toString(), 1, 0, 0, 0,
                1, "Done", null, null);
        store.saveDiagnostics(id, new SessionDiagnostics(1, id.toString(), null, now, now, now, null, null, status));
        var target = library("recipient");
        var bytes = share(source, id);
        target.archives().save(new ByteArrayInputStream(bytes), () -> false);
        var downloads = Files.createDirectories(home.resolve("Downloads"));
        var zip = Files.write(downloads.resolve("legacy.zip"), bytes);
        var entry = target.history().recordings().getFirst();
        assertThat(entry.recording().legacy()).isTrue();
        assertThat(entry.recording().metadata().nickname()).isEmpty();
        assertThat(entry.recording().id()).isEqualTo(id);
        var preview = RecordingDeletion.preview(target, entry.source(), id, () -> false, "legacy.zip");
        assertThat(preview.download().path()).isEqualTo(zip.toString());
        assertThat(entry.analysisAvailable()).isTrue();
    }

    @Test
    void rejectsUnrecognizedPathsAndBusyImportsWithoutPublishingFiles() throws Exception {
        var receiver = library("recipient");
        var out = new ByteArrayOutputStream();
        try (var zip = new ZipOutputStream(out)) {
            for (var name : new String[]{"recording.json", "telemetry.csv", "../outside"}) {
                zip.putNextEntry(new ZipEntry(name));
                zip.closeEntry();
            }
        }
        var input = new ByteArrayInputStream(out.toByteArray());
        assertThatThrownBy(() -> receiver.archives().save(input, () -> true)).isInstanceOf(RecordingArchive.Busy.class);
        assertThatThrownBy(() -> receiver.archives().save(input, () -> false)).isInstanceOf(IOException.class);
        assertThat(receiver.history().recordings()).isEmpty();
        assertThat(home.resolve("recipient/shared")).isEmptyDirectory();
    }
}
