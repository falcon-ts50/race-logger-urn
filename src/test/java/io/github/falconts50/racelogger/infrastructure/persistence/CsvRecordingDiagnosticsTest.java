package io.github.falconts50.racelogger.infrastructure.persistence;

import io.github.falconts50.racelogger.application.RecordingStatus;
import io.github.falconts50.racelogger.application.diagnostics.CaptureDiagnostics;
import io.github.falconts50.racelogger.application.diagnostics.SessionDiagnostics;
import io.github.falconts50.racelogger.configuration.CaptureSettings;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class CsvRecordingDiagnosticsTest {
    @TempDir Path temp;

    @Test
    void persistsVersionedDiagnosticsAndReadsThemFromANewStoreInstance() throws Exception {
        var store = new CsvRecordingStore(temp.toString());
        UUID id = UUID.randomUUID();
        var expected = diagnostics(id);
        try (var ignored = store.create(id)) { }
        store.saveDiagnostics(id, expected);

        assertThat(new CsvRecordingStore(temp.toString()).readDiagnostics(id)).isEqualTo(expected);
        assertThat(Files.readString(store.diagnosticsPath(id)))
                .contains("2026-12-03T12:00:00Z", "MANUAL_STOP");
        assertThat(store.list()).containsExactly(id);
        try (var paths = Files.list(temp)) {
            assertThat(paths.map(p -> p.getFileName().toString()).toList())
                    .containsExactlyInAnyOrder(store.descriptor(id).fileName(),
                            store.descriptor(id).diagnosticsFileName(), ".sessions");
        }
    }

    @Test
    void readsLegacyUuidCsvAndVersionOneSidecarAfterRestart() throws Exception {
        var store = new CsvRecordingStore(temp.toString());
        UUID id = UUID.randomUUID();
        Files.writeString(temp.resolve(id + ".csv"), "legacy telemetry");
        var expected = diagnostics(id);
        store.saveDiagnostics(id, expected);

        // A genuine schema-v1 file predates the recordingFile property altogether.
        var mapper = JsonMapper.builder().build();
        var legacyJson = (ObjectNode) mapper.readTree(Files.readString(store.diagnosticsPath(id)));
        legacyJson.remove("recordingFile");
        Files.writeString(store.diagnosticsPath(id), mapper.writeValueAsString(legacyJson));
        assertThat(Files.readString(store.diagnosticsPath(id))).doesNotContain("recordingFile");

        var restarted = new CsvRecordingStore(temp.toString());
        assertThat(restarted.readDiagnostics(id)).isEqualTo(expected);
        assertThat(restarted.descriptor(id).legacy()).isTrue();
        assertThat(restarted.diagnosticsPath(id)).isEqualTo(temp.resolve(id + "-diagnostics.json"));
        assertThat(Files.readString(restarted.path(id))).isEqualTo("legacy telemetry");
    }

    @Test
    void failedAtomicPublicationLeavesNoTemporaryOrPartialJsonFile() throws Exception {
        var store = new CsvRecordingStore(temp.toString());
        UUID id = UUID.randomUUID();
        Files.createDirectory(store.diagnosticsPath(id));
        assertThatThrownBy(() -> store.saveDiagnostics(id, diagnostics(id))).isInstanceOf(IOException.class);
        assertThat(Files.isDirectory(store.diagnosticsPath(id))).isTrue();
        try (var paths = Files.list(temp)) {
            assertThat(paths.map(p -> p.getFileName().toString()).toList())
                    .containsExactly(id + "-diagnostics.json");
        }
    }

    private static SessionDiagnostics diagnostics(UUID id) {
        var recording = new RecordingStatus(RecordingStatus.State.COMPLETED, id.toString(), 10, 2, 0, 1,
                .5, "Recording stopped", null, CaptureDiagnostics.empty());
        Instant start = Instant.parse("2026-12-03T12:00:00Z");
        return new SessionDiagnostics(1, id.toString(), SessionDiagnostics.Trigger.MANUAL, start,
                start.plusMillis(10), start.plusSeconds(1), SessionDiagnostics.TerminationReason.MANUAL_STOP,
                new CaptureSettings(CaptureSettings.TimerMode.AUTO, 500, 8192, 5), recording);
    }
}
