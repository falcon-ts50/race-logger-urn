package io.github.falconts50.racelogger.web;

import io.github.falconts50.racelogger.application.RecordingService;
import io.github.falconts50.racelogger.infrastructure.persistence.RecordingLibrary;
import lombok.RequiredArgsConstructor;
import org.springframework.core.io.FileSystemResource;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.NoSuchFileException;
import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/api/library")
@RequiredArgsConstructor
public final class RecordingLibraryController {
    private final RecordingLibrary library;
    private final RecordingService recorder;

    @GetMapping("/sessions")
    public RecordingLibrary.History sessions() {
        var history = library.history();
        return new RecordingLibrary.History(history.recordings().stream()
                .filter(e -> !recorder.active(e.recording().id())).toList(), history.warnings());
    }

    public record Folder(String path) { }

    @PostMapping("/folders")
    public Map<String, String> open(@RequestBody Folder folder) {
        var cancelled = recorder.analysisCancellation();
        if (cancelled.getAsBoolean()) throw new ResponseStatusException(HttpStatus.CONFLICT, "Wait until recording has finished");
        try {
            var source = library.open(folder.path());
            return Map.of("source", source.id(), "directory", source.directory().toString());
        } catch (IllegalArgumentException invalid) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, invalid.getMessage());
        } catch (IOException | SecurityException missing) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Folder could not be opened");
        }
    }

    @GetMapping("/{source}/sessions/{id}/{kind:export|diagnostics}")
    public ResponseEntity<FileSystemResource> download(@PathVariable String source, @PathVariable UUID id,
                                                      @PathVariable String kind) {
        if (recorder.active(id)) throw new ResponseStatusException(HttpStatus.CONFLICT, "Recording is still active");
        try {
            var store = library.resolve(source).recordings();
            store.descriptor(id);
            var path = "export".equals(kind) ? store.path(id) : store.diagnosticsPath(id);
            if (!Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)) throw new NoSuchFileException(path.toString());
            return ResponseEntity.ok().contentType("export".equals(kind)
                            ? MediaType.parseMediaType("text/csv") : MediaType.APPLICATION_JSON)
                    .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment()
                            .filename(path.getFileName().toString(), StandardCharsets.UTF_8).build().toString())
                    .body(new FileSystemResource(path));
        } catch (IOException missing) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Recording file not found");
        }
    }
}
