package io.github.falconts50.racelogger.web;

import io.github.falconts50.racelogger.application.RecordingService;
import io.github.falconts50.racelogger.infrastructure.mobile.MobileArchiveStore;
import io.github.falconts50.racelogger.infrastructure.mobile.MobileSession;
import io.github.falconts50.racelogger.infrastructure.persistence.RecordingLibrary;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.core.io.FileSystemResource;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.JsonNode;

import java.io.IOException;
import java.nio.file.NoSuchFileException;
import java.util.UUID;
import java.util.concurrent.CancellationException;

@RestController
@RequestMapping("/api/library/mobile")
@RequiredArgsConstructor
public final class MobileArchiveController {
    private final RecordingLibrary library;
    private final RecordingService recorder;

    @PostMapping(consumes = "application/zip")
    public MobileArchiveStore.ImportResult upload(HttpServletRequest request) throws IOException {
        if (request.getContentLengthLong() > 64L * 1024 * 1024) throw new MobileArchiveStore.TooLarge();
        return library.mobile().save(request.getInputStream(), recorder.analysisCancellation());
    }

    @GetMapping("/sessions/{id}/analysis")
    public MobileSession analysis(@PathVariable UUID id) throws IOException {
        return library.mobile().load(id, recorder.analysisCancellation());
    }

    @GetMapping("/sessions/{id}/diagnostics")
    public JsonNode diagnostics(@PathVariable UUID id) throws IOException {
        return analysis(id).diagnostics();
    }

    @GetMapping("/sessions/{id}/export")
    public ResponseEntity<FileSystemResource> export(@PathVariable UUID id) throws IOException {
        return ResponseEntity.ok().contentType(MediaType.parseMediaType("application/zip"))
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment()
                        .filename("urn-mobile-" + id + ".zip").build().toString())
                .body(new FileSystemResource(library.mobile().file(id)));
    }

    @ExceptionHandler({IOException.class, CancellationException.class})
    ResponseEntity<Void> failure(Exception error) {
        return ResponseEntity.status(switch (error) {
            case MobileArchiveStore.TooLarge e -> 413;
            case MobileArchiveStore.Conflict e -> 409;
            case MobileArchiveStore.Invalid e -> 422;
            case NoSuchFileException e -> 404;
            case CancellationException e -> 423;
            default -> 500;
        }).build();
    }
}
