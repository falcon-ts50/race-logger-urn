package io.github.falconts50.racelogger.web;

import io.github.falconts50.racelogger.application.RecordingService;
import io.github.falconts50.racelogger.application.RecordingStatus;
import io.github.falconts50.racelogger.application.AutoRecordingService;
import io.github.falconts50.racelogger.application.AutoRecordingStatus;
import io.github.falconts50.racelogger.application.RecordingLabelsService;
import io.github.falconts50.racelogger.application.desktop.ApplicationLifecycle;
import io.github.falconts50.racelogger.domain.TelemetryFrame;
import io.github.falconts50.racelogger.infrastructure.persistence.CsvRecordingStore;
import io.github.falconts50.racelogger.infrastructure.persistence.RecordingDescriptor;
import lombok.RequiredArgsConstructor;
import org.springframework.core.io.FileSystemResource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@RestController
@RequiredArgsConstructor
@RequestMapping("/api")
public final class RecordingController {
    private final RecordingService service;
    private final CsvRecordingStore store;
    private final AutoRecordingService automatic;
    private final ApplicationLifecycle application;
    private final RecordingLabelsService labels;

    @GetMapping("/status")
    public Map<String, Object> status() {
        var live = service.liveStatus();
        return Map.of("captureSupported", service.supported(), "simulator", automatic.simulatorName(),
                "recording", live.recording(), "autoRecording", automatic.status(),
                "recordingLimitSeconds", live.limitSeconds(), "timeLimitReached", live.timeLimitReached());
    }

    @GetMapping("/telemetry/live")
    public ResponseEntity<TelemetryFrame> live() {
        var current = service.status();
        return current.state() == RecordingStatus.State.RECORDING && current.latest() != null
                ? ResponseEntity.ok(current.latest()) : ResponseEntity.noContent().build();
    }

    @PostMapping("/recording/start")
    public ResponseEntity<RecordingStatus> start() {
        requireDebugControls();
        requireRunning();
        try {
            return ResponseEntity.accepted().body(automatic.startManually());
        } catch (IllegalStateException failure) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, failure.getMessage());
        } catch (UnsupportedOperationException failure) {
            throw new ResponseStatusException(HttpStatus.NOT_IMPLEMENTED, failure.getMessage());
        }
    }

    @PostMapping("/recording/stop")
    public ResponseEntity<RecordingStatus> stop() {
        requireDebugControls();
        requireRunning();
        return ResponseEntity.accepted().body(automatic.stopManually());
    }

    /** Finalize the current CSV without shutting down the local application. */
    @PostMapping("/recordings/{id}/finish")
    public ResponseEntity<RecordingStatus> finish(@PathVariable UUID id) {
        requireRunning();
        try {
            return ResponseEntity.accepted().body(automatic.finishCurrent(id));
        } catch (IllegalStateException failure) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, failure.getMessage());
        }
    }

    @PostMapping("/recording/auto/{enabled}")
    public AutoRecordingStatus automatic(@PathVariable boolean enabled) {
        requireRunning();
        try {
            return automatic.setEnabled(enabled);
        } catch (IllegalStateException failure) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, failure.getMessage());
        } catch (UnsupportedOperationException failure) {
            throw new ResponseStatusException(HttpStatus.NOT_IMPLEMENTED, failure.getMessage());
        }
    }

    @GetMapping("/sessions")
    public List<UUID> sessions() throws IOException {
        return store.list().stream().filter(id -> !service.active(id)).toList();
    }

    @GetMapping("/sessions/details")
    public List<RecordingDescriptor> sessionDetails() throws IOException {
        return store.listDescriptors().stream().filter(file -> !service.active(file.id())).toList();
    }

    @GetMapping("/recording/labels")
    public RecordingLabelsService.Labels labels() { return labels.current(); }

    @PostMapping("/recording/labels")
    public RecordingLabelsService.Labels labels(@RequestBody RecordingLabelsService.Labels requested) {
        requireRunning();
        return labels.update(requested);
    }

    @GetMapping("/sessions/{id}/export")
    public ResponseEntity<FileSystemResource> export(@PathVariable UUID id) {
        if (service.active(id)) throw new ResponseStatusException(HttpStatus.CONFLICT, "Recording is still active");
        var path = store.path(id);
        if (!Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)) throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        return ResponseEntity.ok().contentType(MediaType.parseMediaType("text/csv"))
                .header(HttpHeaders.CONTENT_DISPOSITION, attachment(path.getFileName().toString()))
                .body(new FileSystemResource(path));
    }

    @GetMapping("/sessions/{id}/diagnostics")
    public ResponseEntity<FileSystemResource> diagnostics(@PathVariable UUID id) {
        if (service.active(id)) throw new ResponseStatusException(HttpStatus.CONFLICT, "Recording is still active");
        var path = store.diagnosticsPath(id);
        if (!Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)) throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        return ResponseEntity.ok().contentType(MediaType.APPLICATION_JSON)
                .header(HttpHeaders.CONTENT_DISPOSITION, attachment(path.getFileName().toString()))
                .body(new FileSystemResource(path));
    }

    private String attachment(String fileName) {
        return ContentDisposition.attachment().filename(fileName, StandardCharsets.UTF_8).build().toString();
    }

    private void requireDebugControls() {
        if (!application.debugControls())
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Manual recording controls require debug mode");
    }

    private void requireRunning() {
        if (application.status().shuttingDown())
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Application is shutting down");
    }
}
