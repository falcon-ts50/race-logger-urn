package io.github.falconts50.racelogger.web;

import io.github.falconts50.racelogger.application.RecordingService;
import io.github.falconts50.racelogger.infrastructure.persistence.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class RecordingLibraryControllerTest {
    @TempDir Path home;

    @Test
    void deletionRequiresAnIdleRecorderAndTheExactPreviewThenPreservesDailyNumbering() throws Exception {
        var store = new CsvRecordingStore(home.toString());
        var library = new RecordingLibrary(store, new ProbeRecordingStore(store), home.toString(), home.toString());
        var recorder = mock(RecordingService.class);
        when(recorder.analysisCancellation()).thenReturn(() -> false);
        var controller = new RecordingLibraryController(library, recorder);
        var source = library.resolve(null).id();
        var id = UUID.randomUUID();
        try (var writer = store.create(id)) { writer.write("0,1,0,0,10,2,900,0,0\n"); }
        var original = store.path(id);
        var first = store.descriptor(id);
        var downloads = Files.createDirectories(home.resolve("Downloads"));
        var unrelatedZip = Files.writeString(downloads.resolve("unrelated.zip"), "unrelated");
        assertThat(controller.deletion(source, id, "unrelated.zip").download()).isNull();
        var stem = first.fileName().replaceFirst("[.]csv$", "");
        var other = Files.writeString(home.resolve(stem + "-channels.csv"), "unrelated");
        var preview = controller.deletion(source, id, null);
        assertThat(preview.files()).contains(first.fileName()).doesNotContain(other.getFileName().toString());
        when(recorder.active(id)).thenReturn(true);
        assertThatThrownBy(() -> controller.delete(source, id, preview.version(), null, null))
                .isInstanceOfSatisfying(ResponseStatusException.class, e -> assertThat(e.getStatusCode()).isEqualTo(HttpStatus.LOCKED));
        when(recorder.active(id)).thenReturn(false);
        Files.writeString(original, "1000,2,0,0,10,2,900,0,0\n", java.nio.file.StandardOpenOption.APPEND);
        assertThatThrownBy(() -> controller.delete(source, id, preview.version(), null, null))
                .isInstanceOfSatisfying(ResponseStatusException.class, e -> assertThat(e.getStatusCode()).isEqualTo(HttpStatus.CONFLICT));
        assertThat(original).exists();
        controller.delete(source, id, controller.deletion(source, id, null).version(), null, null);
        assertThat(original).doesNotExist();
        assertThat(unrelatedZip).exists();
        assertThat(other).exists();
        assertThat(controller.sessions().recordings()).isEmpty();
        var restarted = new CsvRecordingStore(home.toString());
        var next = UUID.randomUUID();
        try (var ignored = restarted.create(next, first.createdAt(), first.metadata())) {
            assertThat(restarted.descriptor(next).sequence()).isGreaterThan(first.sequence());
        }
    }

    @Test
    void legacyDeletionIsScopedToTheSelectedSourceAndRejectsUnrelatedCsv() throws Exception {
        var store = new CsvRecordingStore(home.toString());
        var library = new RecordingLibrary(store, new ProbeRecordingStore(store), home.toString(), home.toString());
        var recorder = mock(RecordingService.class);
        when(recorder.analysisCancellation()).thenReturn(() -> false);
        var controller = new RecordingLibraryController(library, recorder);
        var id = UUID.randomUUID();
        String csv = RecordingCsvFormat.RALLY.header() + "\n0,1,0,0,10,2,900,0,0\n";
        var first = Files.writeString(home.resolve(id + ".csv"), csv);
        var external = Files.createDirectory(home.resolve("external"));
        var second = Files.writeString(external.resolve(id + ".csv"), csv);
        var source = library.open(external.toString()).id();
        var preview = controller.deletion(source, id, null);
        assertThat(preview.files()).containsExactly(id + ".csv");
        controller.delete(source, id, preview.version(), null, null);
        assertThat(first).exists();
        assertThat(second).doesNotExist();
        Files.writeString(second, "unrelated");
        assertThatThrownBy(() -> controller.delete(source, id, preview.version(), null, null))
                .isInstanceOfSatisfying(ResponseStatusException.class, e -> assertThat(e.getStatusCode()).isEqualTo(HttpStatus.CONFLICT));
        assertThat(second).exists();
    }

    @Test
    void sourceQualifiedDownloadsCannotConfuseCopiedUuidsAndActiveFilesStayHidden() throws Exception {
        var store = new CsvRecordingStore(home.resolve("current").toString());
        var library = new RecordingLibrary(store, new ProbeRecordingStore(store), home.resolve("current").toString(), home.toString());
        var recorder = mock(RecordingService.class);
        when(recorder.analysisCancellation()).thenReturn(() -> false);
        var controller = new RecordingLibraryController(library, recorder);
        var id = UUID.randomUUID();
        var first = Files.createDirectories(home.resolve("first"));
        var second = Files.createDirectories(home.resolve("second"));
        Files.writeString(first.resolve(id + ".csv"), "first");
        Files.writeString(second.resolve(id + ".csv"), "second");
        var a = controller.open(new RecordingLibraryController.Folder(first.toString())).get("source");
        var b = controller.open(new RecordingLibraryController.Folder(second.toString())).get("source");
        assertThat(controller.sessions().recordings()).hasSize(2);
        assertThat(controller.download(a, id, "export").getBody().getContentAsString(java.nio.charset.StandardCharsets.UTF_8)).isEqualTo("first");
        assertThat(controller.download(b, id, "export").getBody().getContentAsString(java.nio.charset.StandardCharsets.UTF_8)).isEqualTo("second");
        assertThatThrownBy(() -> controller.download(a, id, "diagnostics"))
                .isInstanceOfSatisfying(ResponseStatusException.class, e -> assertThat(e.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND));
        when(recorder.active(id)).thenReturn(true);
        assertThat(controller.sessions().recordings()).isEmpty();
        assertThatThrownBy(() -> controller.download(a, id, "export"))
                .isInstanceOfSatisfying(ResponseStatusException.class, e -> assertThat(e.getStatusCode()).isEqualTo(HttpStatus.CONFLICT));
        when(recorder.analysisCancellation()).thenReturn(() -> true);
        assertThatThrownBy(() -> controller.open(new RecordingLibraryController.Folder(first.toString())))
                .isInstanceOfSatisfying(ResponseStatusException.class, e -> assertThat(e.getStatusCode()).isEqualTo(HttpStatus.CONFLICT));
    }
}
