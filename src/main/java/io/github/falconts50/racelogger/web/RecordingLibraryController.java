package io.github.falconts50.racelogger.web;

import io.github.falconts50.racelogger.application.RecordingService;
import io.github.falconts50.racelogger.infrastructure.persistence.RecordingLibrary;
import io.github.falconts50.racelogger.infrastructure.persistence.RecordingArchive;
import io.github.falconts50.racelogger.infrastructure.persistence.RecordingDeletion;
import java.util.concurrent.CancellationException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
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

    @GetMapping("/{source}/sessions/{id}/deletion")
    public RecordingDeletion.Preview deletion(@PathVariable String source, @PathVariable UUID id,
                                              @RequestParam(required = false) String downloadName) {
        return removal(source, id, null, downloadName, null);
    }

    @DeleteMapping("/{source}/sessions/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@PathVariable String source, @PathVariable UUID id, @RequestParam UUID version,
                       @RequestParam(required = false) String downloadName,
                       @RequestParam(required = false) UUID downloadVersion) {
        if (version == null) throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        removal(source, id, version, downloadName, downloadVersion);
    }

    private RecordingDeletion.Preview removal(String source, UUID id, UUID version, String downloadName,
                                              UUID downloadVersion) {
        if (recorder.active(id)) throw new ResponseStatusException(HttpStatus.LOCKED);
        var busy = recorder.analysisCancellation();
        try {
            if (version == null) return RecordingDeletion.preview(library, source, id, busy, downloadName);
            RecordingDeletion.delete(library, source, id, busy, version, downloadName, downloadVersion);
            return null;
        } catch (CancellationException active) {
            throw new ResponseStatusException(HttpStatus.LOCKED);
        } catch (NoSuchFileException missing) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        } catch (RecordingDeletion.Changed changed) {
            throw new ResponseStatusException(HttpStatus.CONFLICT);
        } catch (IOException | SecurityException failure) {
            throw new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR, "Could not remove recording files");
        }
    }

    @GetMapping("/{source}/sessions/{id}/share")
    public void share(@PathVariable String source, @PathVariable UUID id, HttpServletResponse response) throws IOException {
        if (recorder.active(id)) throw new ResponseStatusException(HttpStatus.CONFLICT);
        RecordingArchive.Export archive;
        try {
            archive = RecordingArchive.prepare(library.resolve(source), id);
        } catch (RecordingArchive.TooLarge large) {
            throw new ResponseStatusException(HttpStatus.valueOf(413), "Recording too large");
        } catch (IOException missing) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Completed recording not found");
        }
        response.setContentType("application/zip");
        response.setHeader(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment()
                .filename(archive.name(), StandardCharsets.UTF_8).build().toString());
        archive.write(response.getOutputStream());
    }

    @PostMapping(value = "/shared", consumes = "application/zip")
    public Map<String, Object> receive(HttpServletRequest request) {
        try {
            var imported = library.archives().save(request.getInputStream(), recorder.analysisCancellation());
            var source = library.open(imported.directory().toString());
            return Map.of("source", source.id(), "id", imported.id(), "duplicate", imported.duplicate());
        } catch (RecordingArchive.Busy busy) {
            throw new ResponseStatusException(HttpStatus.LOCKED);
        } catch (RecordingArchive.Conflict conflict) {
            throw new ResponseStatusException(HttpStatus.CONFLICT);
        } catch (RecordingArchive.TooLarge large) {
            throw new ResponseStatusException(HttpStatus.valueOf(413));
        } catch (IOException | SecurityException invalid) {
            throw new ResponseStatusException(HttpStatus.valueOf(422));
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
