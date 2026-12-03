package io.github.falconts50.racelogger.web;

import io.github.falconts50.racelogger.application.AutoRecordingService;
import io.github.falconts50.racelogger.application.RecordingService;
import io.github.falconts50.racelogger.application.RecordingStatus;
import io.github.falconts50.racelogger.application.desktop.ApplicationLifecycle;
import io.github.falconts50.racelogger.application.desktop.ApplicationStatus;
import io.github.falconts50.racelogger.infrastructure.persistence.CsvRecordingStore;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.*;

class RecordingControllerTest {
    @TempDir Path directory;

    @Test
    void manualControlsRequireServerSideDebugMode() {
        var service = mock(RecordingService.class);
        var automatic = mock(AutoRecordingService.class);
        var application = mock(ApplicationLifecycle.class);
        var controller = new RecordingController(service, new CsvRecordingStore(directory.toString()), automatic, application);
        assertThatThrownBy(controller::start).isInstanceOf(ResponseStatusException.class)
                .satisfies(failure -> assertThat(((ResponseStatusException) failure).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND));
        assertThatThrownBy(controller::stop).isInstanceOf(ResponseStatusException.class);
        verifyNoInteractions(automatic);

        when(application.debugControls()).thenReturn(true);
        when(application.status()).thenReturn(new ApplicationStatus(true, true, false, 10, 120, 1, null));
        when(automatic.startManually()).thenReturn(RecordingStatus.idle());
        when(automatic.stopManually()).thenReturn(RecordingStatus.idle());
        assertThat(controller.start().getStatusCode()).isEqualTo(HttpStatus.ACCEPTED);
        assertThat(controller.stop().getStatusCode()).isEqualTo(HttpStatus.ACCEPTED);
        verify(automatic).startManually();
        verify(automatic).stopManually();
    }

    @Test
    void shutdownBlocksNewRecordingCommands() {
        var automatic = mock(AutoRecordingService.class);
        var application = mock(ApplicationLifecycle.class);
        when(application.status()).thenReturn(new ApplicationStatus(true, false, true, 10, 120, 1, "USER_REQUEST"));
        var controller = new RecordingController(mock(RecordingService.class), new CsvRecordingStore(directory.toString()),
                automatic, application);
        assertThatThrownBy(() -> controller.automatic(true)).isInstanceOf(ResponseStatusException.class)
                .satisfies(failure -> assertThat(((ResponseStatusException) failure).getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE));
        verifyNoInteractions(automatic);
    }

    @Test
    void persistedDiagnosticsAreDownloadableOnlyAfterFinalization() throws Exception {
        var service = mock(RecordingService.class);
        var store = new CsvRecordingStore(directory.toString());
        var controller = new RecordingController(service, store, mock(AutoRecordingService.class), mock(ApplicationLifecycle.class));
        var id = UUID.randomUUID();
        assertThatThrownBy(() -> controller.diagnostics(id)).isInstanceOf(ResponseStatusException.class)
                .satisfies(failure -> assertThat(((ResponseStatusException) failure).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND));
        Files.writeString(store.diagnosticsPath(id), "{\"schemaVersion\":1}");
        when(service.active(id)).thenReturn(true);
        assertThatThrownBy(() -> controller.diagnostics(id)).isInstanceOf(ResponseStatusException.class)
                .satisfies(failure -> assertThat(((ResponseStatusException) failure).getStatusCode()).isEqualTo(HttpStatus.CONFLICT));
        when(service.active(id)).thenReturn(false);
        var result = controller.diagnostics(id);
        assertThat(result.getHeaders().getContentType().toString()).isEqualTo("application/json");
        assertThat(result.getHeaders().getContentDisposition().getFilename()).isEqualTo(id + "-diagnostics.json");
        assertThat(result.getBody().getFile().toPath()).isEqualTo(store.diagnosticsPath(id));
    }
}
