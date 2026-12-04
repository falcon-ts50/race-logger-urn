package io.github.falconts50.racelogger.web;

import com.fasterxml.jackson.annotation.JsonUnwrapped;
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
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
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
    private final RallyAnalysisReader reader = new RallyAnalysisReader();

    public record Session(UUID id, String fileName, Instant startedAt, String source, String directory,
                          String track, String car, Double durationSeconds, Boolean hasTrajectory, boolean nativeWheelSpeeds) { }

    public record HistoryEntry(@JsonUnwrapped Session session, boolean analysisAvailable, boolean diagnosticsAvailable,
                               String diagnosticsFileName, boolean legacy) { }
    public record History(List<HistoryEntry> recordings, List<String> warnings) { }

    @GetMapping("/analysis/sessions")
    public List<Session> sessions() {
        return history().recordings().stream().filter(HistoryEntry::analysisAvailable).map(HistoryEntry::session).toList();
    }

    @GetMapping("/analysis/history")
    public History history() {
        var cancelled = recorder.analysisCancellation();
        requireIdle(cancelled);
        var entries = new ArrayList<HistoryEntry>();
        List<String> warnings;
        try {
            warnings = library.visitRecordings(cancelled, (source, descriptor, completed) -> {
                var id = descriptor.id();
                var labels = descriptor.metadata();
                var startedAt = descriptor.createdAt();
                Double duration = null;
                var channels = new RallyAnalysisReader.HistoryChannels(null, false);
                if (completed != null) {
                    startedAt = completed.startedAt();
                    var probe = source.probes().finalizedGraphicsCsv(id, startedAt);
                    channels = RallyAnalysisReader.historyChannels(source.recordings().path(id), probe, cancelled);
                    double elapsed = completed.recording().elapsedSeconds();
                    if (Double.isFinite(elapsed) && elapsed > 0) duration = elapsed;
                }
                var session = new Session(id, descriptor.fileName(), startedAt, source.id(), source.directory().toString(),
                        labels.track(), labels.car(), duration, channels.hasTrajectory(), channels.nativeWheelSpeeds());
                boolean hasDiagnostics = completed != null || Files.isRegularFile(source.recordings().diagnosticsPath(id),
                        LinkOption.NOFOLLOW_LINKS);
                entries.add(new HistoryEntry(session, completed != null, hasDiagnostics,
                        descriptor.diagnosticsFileName(), descriptor.legacy()));
            });
        } catch (CancellationException interrupted) { throw busy(); }
        var byStart = Comparator.comparing(Session::startedAt).reversed().thenComparing(Session::fileName)
                .thenComparing(Session::source).thenComparing(Session::id);
        entries.sort(Comparator.comparing(HistoryEntry::session, byStart));
        requireIdle(cancelled);
        return new History(entries, warnings);
    }

    @GetMapping("/sessions/{id}/analysis")
    public AnalysisData analysis(@PathVariable UUID id, @RequestParam(required = false) String source) {
        return withRecording(id, source, reader::overview);
    }

    @GetMapping("/sessions/{id}/analysis/trajectory")
    public RallyAnalysisReader.TrajectoryWindow trajectory(@PathVariable UUID id,
            @RequestParam(required = false) String source, @RequestParam double time) {
        if (!validTime(time))
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid recording time");
        return withRecording(id, source, (csv, probe, cancelled) -> reader.detail(csv, probe, time, cancelled));
    }

    @GetMapping("/sessions/{id}/analysis/pedals")
    public RallyAnalysisReader.PedalWindow pedals(@PathVariable UUID id, @RequestParam(required = false) String source,
            @RequestParam double from, @RequestParam double to) {
        if (!validTime(from) || !validTime(to) || to < from)
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid pedal time interval");
        return withRecording(id, source, (csv, probe, cancelled) -> reader.pedals(csv, from, to, cancelled));
    }

    private static boolean validTime(double time) {
        return Double.isFinite(time) && time >= 0 && time <= Long.MAX_VALUE / 1e9;
    }

    @FunctionalInterface
    private interface Read<T> {
        T read(Path csv, Path probe, BooleanSupplier cancelled) throws IOException;
    }

    private <T> T withRecording(UUID id, String source, Read<T> read) {
        var cancelled = recorder.analysisCancellation();
        requireIdle(cancelled);
        synchronized (reader) {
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
                var data = read.read(recordings.path(id), probe, cancelled);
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
