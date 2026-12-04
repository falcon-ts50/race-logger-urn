package io.github.falconts50.racelogger.web;

import io.github.falconts50.racelogger.application.RecordingService;
import io.github.falconts50.racelogger.infrastructure.analysis.AnalysisData;
import io.github.falconts50.racelogger.infrastructure.analysis.RallyAnalysisReader;
import io.github.falconts50.racelogger.infrastructure.persistence.RecordingLibrary;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.nio.file.NoSuchFileException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CancellationException;
import java.util.function.BooleanSupplier;

@RestController
@RequestMapping("/api")
@RequiredArgsConstructor
public final class AnalysisController {
    private final RecordingService recorder;
    private final RecordingLibrary library;
    // Separate from the recorder lock: two browser tabs share one disk reader, capture never waits.
    private final Object analysisReadLock = new Object();

    public record Session(UUID id, String fileName, Instant startedAt, String source, String directory) { }

    @GetMapping("/analysis/sessions")
    public List<Session> sessions() throws IOException {
        var cancelled = recorder.analysisCancellation();
        requireIdle(cancelled);
        var result = new ArrayList<Session>();
        final RecordingLibrary.History history;
        try { history = library.history(cancelled); }
        catch (CancellationException interrupted) { throw busy(); }
        for (var entry : history.recordings()) {
            requireIdle(cancelled);
            if (entry.analysisAvailable()) {
                var descriptor = entry.recording();
                result.add(new Session(descriptor.id(), descriptor.fileName(), entry.startedAt(),
                        entry.source(), entry.directory()));
            }
        }
        result.sort(Comparator.comparing(Session::startedAt).reversed().thenComparing(Session::fileName));
        requireIdle(cancelled);
        return result;
    }

    @GetMapping("/sessions/{id}/analysis")
    public AnalysisData analysis(@PathVariable UUID id, @RequestParam(required = false) String source) {
        var cancelled = recorder.analysisCancellation();
        requireIdle(cancelled);
        synchronized (analysisReadLock) {
            requireIdle(cancelled);
            try {
                var selected = library.resolve(source);
                var recordings = selected.recordings();
                var probes = selected.probes();
                recordings.descriptor(id); // Resolve named and legacy UUID files after a restart.
                var startedAt = recordings.completedStart(id)
                        .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "No completed recording"));
                var probe = probes.finalizedCsv(id, startedAt);
                requireIdle(cancelled);
                var data = RallyAnalysisReader.read(recordings.path(id), probe, cancelled);
                requireIdle(cancelled);
                return data;
            } catch (NoSuchFileException missing) {
                throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Recording file not found", missing);
            } catch (CancellationException interrupted) {
                throw busy();
            } catch (IOException invalid) {
                throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_CONTENT, "Cannot read this recording", invalid);
            }
        }
    }

    private static void requireIdle(BooleanSupplier cancelled) {
        if (cancelled.getAsBoolean()) throw busy();
    }

    private static ResponseStatusException busy() {
        return new ResponseStatusException(HttpStatus.CONFLICT, "Analysis is paused during capture or shutdown");
    }
}
