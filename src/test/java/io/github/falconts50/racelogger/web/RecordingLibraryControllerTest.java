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
