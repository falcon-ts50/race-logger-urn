package io.github.falconts50.racelogger.infrastructure.persistence;

import io.github.falconts50.racelogger.application.RecordingStatus;
import io.github.falconts50.racelogger.application.diagnostics.SessionDiagnostics;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.*;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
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

    @Test
    void roundTripIncludesOnlySelectedRunAndFinalizedProbeAndSurvivesRestart() throws Exception {
        var source = library("sender").resolve(null);
        var store = source.recordings();
        var id = UUID.randomUUID();
        try (var writer = store.create(id)) {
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
        var probe = Files.writeString(source.directory().resolve(stem + "-probe.csv"), "channel data");
        Files.writeString(source.directory().resolve(stem + "-probe.json"), """
                {"schemaVersion":1,"recordingId":"%s","primaryFileName":"%s",
                 "recordingStartedAt":"%s","endedAt":"%s",
                 "status":{"recordingId":"%s","fileName":"%s","written":1,"state":"COMPLETED"}}
                """.formatted(id, primary, now, now, id, probe.getFileName()));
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
        assertThat(entry.recording()).isEqualTo(store.descriptor(id));
        var copy = restarted.resolve(entry.source());
        assertThat(Files.mismatch(copy.recordings().path(id), store.path(id))).isEqualTo(-1L);
        assertThat(Files.mismatch(copy.probes().finalizedCsv(id, now), probe)).isEqualTo(-1L);
        Files.writeString(probe, "changed");
        var different = share(source, id);
        assertThatThrownBy(() -> receiver.save(new ByteArrayInputStream(different), () -> false))
                .isInstanceOf(RecordingArchive.Conflict.class);
        assertThat(Files.readString(copy.probes().finalizedCsv(id, now))).isEqualTo("channel data");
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
        target.archives().save(new ByteArrayInputStream(share(source, id)), () -> false);
        var entry = target.history().recordings().getFirst();
        assertThat(entry.recording().legacy()).isTrue();
        assertThat(entry.recording().id()).isEqualTo(id);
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
