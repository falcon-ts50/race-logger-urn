package io.github.falconts50.racelogger.web;

import io.github.falconts50.racelogger.application.AutoRecordingService;
import io.github.falconts50.racelogger.application.AutoRecordingStatus;
import io.github.falconts50.racelogger.application.RecordingService;
import io.github.falconts50.racelogger.application.RecordingStatus;
import io.github.falconts50.racelogger.application.RecordingLabelsService;
import io.github.falconts50.racelogger.application.desktop.ApplicationLifecycle;
import io.github.falconts50.racelogger.application.desktop.ApplicationStatus;
import io.github.falconts50.racelogger.domain.SessionMetadata;
import io.github.falconts50.racelogger.infrastructure.persistence.CsvRecordingStore;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.*;

class RecordingControllerTest {
    @TempDir Path directory;

    @Test
    void statusReportsTheRecordingLimitIndependentlyOfMessageText() {
        var service = mock(RecordingService.class);
        var automatic = mock(AutoRecordingService.class);
        var controller = new RecordingController(service, new CsvRecordingStore(directory.toString()),
                automatic, mock(ApplicationLifecycle.class), new RecordingLabelsService());
        var recording = new RecordingStatus(RecordingStatus.State.COMPLETED, UUID.randomUUID().toString(),
                100, 0, 0, 0, 3600.01, "Saved", null, RecordingStatus.idle().diagnostics());
        when(service.liveStatus()).thenReturn(new RecordingService.LiveStatus(recording, 3600, true));
        when(automatic.simulatorName()).thenReturn("");
        when(automatic.status()).thenReturn(new AutoRecordingStatus(false, AutoRecordingStatus.State.PAUSED, "Paused"));

        assertThat(controller.status()).containsEntry("recording", recording)
                .containsEntry("recordingLimitSeconds", 3600L).containsEntry("timeLimitReached", true);
    }

    @Test
    void manualControlsRequireServerSideDebugMode() {
        var service = mock(RecordingService.class);
        var automatic = mock(AutoRecordingService.class);
        var application = mock(ApplicationLifecycle.class);
        var controller = new RecordingController(service, new CsvRecordingStore(directory.toString()), automatic, application, new RecordingLabelsService());
        assertThatThrownBy(controller::start).isInstanceOf(ResponseStatusException.class)
                .satisfies(failure -> assertThat(((ResponseStatusException) failure).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND));
        assertThatThrownBy(controller::stop).isInstanceOf(ResponseStatusException.class);
        verifyNoInteractions(automatic);

        when(application.debugControls()).thenReturn(true);
        when(application.status()).thenReturn(new ApplicationStatus(true, true, false, 10, 120, 1, null, null));
        when(automatic.startManually()).thenReturn(RecordingStatus.idle());
        when(automatic.stopManually()).thenReturn(RecordingStatus.idle());
        assertThat(controller.start().getStatusCode()).isEqualTo(HttpStatus.ACCEPTED);
        assertThat(controller.stop().getStatusCode()).isEqualTo(HttpStatus.ACCEPTED);
        verify(automatic).startManually();
        verify(automatic).stopManually();
    }

    @Test
    void finishRecordingWorksInNormalUiButNotAfterShutdownOrWithoutAnActiveCsv() {
        var service = mock(RecordingService.class);
        var automatic = mock(AutoRecordingService.class);
        var application = mock(ApplicationLifecycle.class);
        var controller = new RecordingController(service, new CsvRecordingStore(directory.toString()),
                automatic, application, new RecordingLabelsService());
        when(application.status()).thenReturn(new ApplicationStatus(true, false, false, 10, 120, 1, null, null));
        var id = UUID.randomUUID();
        when(automatic.finishCurrent(id)).thenThrow(new IllegalStateException("No recording is active"));
        assertThatThrownBy(() -> controller.finish(id)).isInstanceOf(ResponseStatusException.class)
                .satisfies(e -> assertThat(((ResponseStatusException) e).getStatusCode()).isEqualTo(HttpStatus.CONFLICT));

        var stopping = new RecordingStatus(RecordingStatus.State.STOPPING, id.toString(),
                5, 0, 0, 0, 2, "Stopping", null,
                io.github.falconts50.racelogger.application.diagnostics.CaptureDiagnostics.empty());
        // Restubbing a method currently configured to throw needs doReturn, not when().
        doReturn(stopping).when(automatic).finishCurrent(id);
        assertThat(controller.finish(id).getStatusCode()).isEqualTo(HttpStatus.ACCEPTED);
        assertThat(controller.finish(id).getBody()).isEqualTo(stopping);
        verify(automatic, times(3)).finishCurrent(id);

        when(application.status()).thenReturn(new ApplicationStatus(true, false, true, 10, 120, 1, "USER_REQUEST", null));
        assertThatThrownBy(() -> controller.finish(id)).isInstanceOf(ResponseStatusException.class)
                .satisfies(e -> assertThat(((ResponseStatusException) e).getStatusCode())
                        .isEqualTo(HttpStatus.SERVICE_UNAVAILABLE));
        verify(automatic, times(3)).finishCurrent(id);
    }

    @Test
    void shutdownBlocksNewRecordingCommands() {
        var automatic = mock(AutoRecordingService.class);
        var application = mock(ApplicationLifecycle.class);
        when(application.status()).thenReturn(new ApplicationStatus(true, false, true, 10, 120, 1, "USER_REQUEST", null));
        var controller = new RecordingController(mock(RecordingService.class), new CsvRecordingStore(directory.toString()),
                automatic, application, new RecordingLabelsService());
        assertThatThrownBy(() -> controller.automatic(true)).isInstanceOf(ResponseStatusException.class)
                .satisfies(failure -> assertThat(((ResponseStatusException) failure).getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE));
        verifyNoInteractions(automatic);
    }

    @Test
    void persistedDiagnosticsAreDownloadableOnlyAfterFinalization() throws Exception {
        var service = mock(RecordingService.class);
        var store = new CsvRecordingStore(directory.toString());
        var controller = new RecordingController(service, store, mock(AutoRecordingService.class), mock(ApplicationLifecycle.class), new RecordingLabelsService());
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

    @Test
    void restartedHistoryAndDownloadsKeepReadableUnicodeNamesAndHideActiveFiles() throws Exception {
        var clock = Clock.fixed(Instant.parse("2026-12-03T12:00:00Z"), ZoneOffset.UTC);
        var store = new CsvRecordingStore(directory.toString(), clock);
        UUID id = UUID.randomUUID();
        try (var ignored = store.create(id, clock.instant(), SessionMetadata.fromSimulator("Турини", "Lancia 037"))) { }
        Files.writeString(store.diagnosticsPath(id), "{\"schemaVersion\":2}");

        var restarted = new CsvRecordingStore(directory.toString(), clock);
        var service = mock(RecordingService.class);
        var controller = new RecordingController(service, restarted, mock(AutoRecordingService.class),
                mock(ApplicationLifecycle.class), new RecordingLabelsService());
        var descriptor = restarted.descriptor(id);
        assertThat(descriptor.fileName()).isEqualTo("2026-12-03_001_Турини_Lancia-037.csv");
        assertThat(controller.sessionDetails()).containsExactly(descriptor);
        assertThat(controller.sessions()).containsExactly(id);

        var csv = controller.export(id);
        assertThat(csv.getHeaders().getContentDisposition().getFilename()).isEqualTo(descriptor.fileName());
        assertThat(csv.getHeaders().getFirst("Content-Disposition")).contains("filename*=UTF-8''");
        assertThat(csv.getBody().getFile().toPath()).isEqualTo(restarted.path(id));
        var json = controller.diagnostics(id);
        assertThat(json.getHeaders().getContentDisposition().getFilename()).isEqualTo(descriptor.diagnosticsFileName());
        assertThat(json.getHeaders().getFirst("Content-Disposition")).contains("filename*=UTF-8''");
        assertThat(json.getBody().getFile().toPath()).isEqualTo(restarted.diagnosticsPath(id));

        when(service.active(id)).thenReturn(true);
        assertThat(controller.sessionDetails()).isEmpty();
        assertThat(controller.sessions()).isEmpty();
        assertThatThrownBy(() -> controller.export(id)).isInstanceOf(ResponseStatusException.class)
                .satisfies(failure -> assertThat(((ResponseStatusException) failure).getStatusCode()).isEqualTo(HttpStatus.CONFLICT));
        assertThatThrownBy(() -> controller.diagnostics(id)).isInstanceOf(ResponseStatusException.class)
                .satisfies(failure -> assertThat(((ResponseStatusException) failure).getStatusCode()).isEqualTo(HttpStatus.CONFLICT));
    }
}
