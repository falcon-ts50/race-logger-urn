package io.github.falconts50.racelogger.web;

import com.fasterxml.jackson.annotation.JsonUnwrapped;
import io.github.falconts50.racelogger.domain.SessionMetadata;
import io.github.falconts50.racelogger.domain.SessionMetadata.TyreLabels;
import io.github.falconts50.racelogger.application.RecordingService;
import io.github.falconts50.racelogger.application.diagnostics.CaptureDiagnostics;
import io.github.falconts50.racelogger.infrastructure.analysis.AnalysisData;
import io.github.falconts50.racelogger.infrastructure.analysis.RallyAnalysisReader;
import io.github.falconts50.racelogger.infrastructure.persistence.RecordingLibrary;
import io.github.falconts50.racelogger.infrastructure.mobile.MobileSession;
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
import java.time.Duration;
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
                          String track, String car, Double durationSeconds, Boolean hasTrajectory, boolean nativeWheelSpeeds,
                          TyreLabels tyres, Quality quality, String nickname) {
        public Session(UUID id, String fileName, Instant startedAt, String source, String directory, String track,
                       String car, Double durationSeconds, Boolean hasTrajectory, boolean nativeWheelSpeeds,
                       TyreLabels tyres, Quality quality) {
            this(id, fileName, startedAt, source, directory, track, car, durationSeconds, hasTrajectory,
                    nativeWheelSpeeds, tyres, quality, "");
        }

        public Session(UUID id, String fileName, Instant startedAt, String source, String directory, String track,
                       String car, Double durationSeconds, Boolean hasTrajectory, boolean nativeWheelSpeeds, TyreLabels tyres) {
            this(id, fileName, startedAt, source, directory, track, car, durationSeconds, hasTrajectory, nativeWheelSpeeds, tyres, null);
        }

        public Session(UUID id, String fileName, Instant startedAt, String source, String directory, String track,
                       String car, Double durationSeconds, Boolean hasTrajectory, boolean nativeWheelSpeeds) {
            this(id, fileName, startedAt, source, directory, track, car, durationSeconds, hasTrajectory, nativeWheelSpeeds, null);
        }
    }

    public record Quality(long queueDrops, CaptureDiagnostics.ZeroPhysics zeroPhysics) {
        static Quality warnings(CaptureDiagnostics diagnostics) {
            if (diagnostics == null) return null;
            var zero = diagnostics.zeroPhysics();
            if (diagnostics.queueDrops() == 0 && (zero == null || zero.sustainedRuns() == 0)) return null;
            return new Quality(diagnostics.queueDrops(), zero);
        }
    }

    public record HistoryEntry(@JsonUnwrapped Session session, boolean analysisAvailable, boolean diagnosticsAvailable,
                               String diagnosticsFileName, boolean legacy,
                               String sessionGroupId, int segmentIndex, int segmentCount, MobileSession.Summary mobile,
                               boolean imported) {
        public HistoryEntry(Session session, boolean analysisAvailable, boolean diagnosticsAvailable,
                            String diagnosticsFileName, boolean legacy) {
            this(session, analysisAvailable, diagnosticsAvailable, diagnosticsFileName, legacy, null, 1, 1, null, false);
        }

        HistoryEntry grouped(String groupId, int index, int count) {
            return new HistoryEntry(session, analysisAvailable, diagnosticsAvailable,
                    diagnosticsFileName, legacy, groupId, index, count, mobile, imported);
        }
    }
    public record History(List<HistoryEntry> recordings, List<String> warnings) { }

    @GetMapping("/analysis/sessions")
    public List<Session> sessions() {
        return history().recordings().stream().filter(e -> e.mobile() == null && e.analysisAvailable()).map(HistoryEntry::session).toList();
    }

    @GetMapping("/analysis/history")
    public History history() {
        var cancelled = recorder.analysisCancellation();
        requireIdle(cancelled);
        var entries = new ArrayList<HistoryEntry>();
        var warnings = new ArrayList<String>();
        try {
            warnings.addAll(library.visitRecordings(cancelled, (source, descriptor, completed) -> {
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
                        labels.track(), labels.car(), duration, channels.hasTrajectory(), channels.nativeWheelSpeeds(), labels.tyres(),
                        completed == null ? null : Quality.warnings(completed.recording().diagnostics()), labels.nickname());
                boolean hasDiagnostics = completed != null || Files.isRegularFile(source.recordings().diagnosticsPath(id),
                        LinkOption.NOFOLLOW_LINKS);
                entries.add(new HistoryEntry(session, completed != null, hasDiagnostics,
                        descriptor.diagnosticsFileName(), descriptor.legacy(), null, 1, 1, null, source.imported()));
            }));
            groupAdjacentEvoSegments(entries);
            library.mobile().visit(cancelled, info -> {
                var session = new Session(info.id(), info.id() + ".zip", info.startedAt(), "mobile", "mobile",
                        info.track(), info.car(), info.durationSeconds(), null, false,
                        info.tyreModel() == null ? null : new TyreLabels(info.tyreModel(), null, null));
                entries.add(new HistoryEntry(session, true, true, info.id() + ".json", false, null, 1, 1, info, true));
            }, warnings::add);
        } catch (CancellationException interrupted) { throw busy(); }
        var byStart = Comparator.comparing(Session::startedAt).reversed().thenComparing(Session::fileName)
                .thenComparing(Session::source).thenComparing(Session::id);
        entries.sort(Comparator.comparing(HistoryEntry::session, byStart));
        requireIdle(cancelled);
        return new History(entries, warnings);
    }

    /**
     * A UI-only, inferred group. Keep every physical CSV and its UUID independent:
     * menus, replay/pause and teleports can separate captures without ending the drive.
     * The grouping is not a verified game session ID, and must never merge sample clocks.
     */
    static void groupAdjacentEvoSegments(List<HistoryEntry> history) {
        var ordered = new ArrayList<>(history);
        ordered.sort(Comparator.comparing((HistoryEntry entry) -> entry.session().startedAt())
                .thenComparing(entry -> entry.session().id()));
        int first = 0;
        while (first < ordered.size()) {
            int after = first + 1;
            while (after < ordered.size() && likelyContinuation(ordered.get(after - 1), ordered.get(after))) after++;
            int count = after - first;
            if (count > 1) {
                String groupId = ordered.get(first).session().id().toString();
                for (int i = first; i < after; i++) {
                    var current = ordered.get(i);
                    int originalIndex = history.indexOf(current);
                    if (originalIndex >= 0) history.set(originalIndex, current.grouped(groupId, i - first + 1, count));
                }
            }
            first = after;
        }
    }

    private static boolean likelyContinuation(HistoryEntry previous, HistoryEntry current) {
        var a = previous.session();
        var b = current.session();
        if (!previous.analysisAvailable() || !current.analysisAvailable()
                || !a.nativeWheelSpeeds() || !b.nativeWheelSpeeds()
                // Historical 13-column EVO files lack positions but can belong to the same
                // outing as newer diagnostic 32-column segments. Native wheel fields identify EVO.
                || !a.source().equals(b.source()) || a.track() == null || a.track().isBlank()
                || !a.track().equalsIgnoreCase(b.track())
                || !java.util.Objects.equals(a.nickname(), b.nickname())
                || !java.util.Objects.equals(a.tyres(), b.tyres())
                || a.car() != null && b.car() != null && !a.car().isBlank() && !b.car().isBlank()
                    && !a.car().equalsIgnoreCase(b.car())) return false;
        Double elapsed = a.durationSeconds();
        if (elapsed == null || !Double.isFinite(elapsed) || elapsed <= 0) return false;
        double gap = Duration.between(a.startedAt(), b.startedAt()).toNanos() / 1e9 - elapsed;
        return gap >= 0 && gap <= 90;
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
        return withRecording(id, source, (csv, probe, cancelled, metadata) -> reader.detail(csv, probe, time, cancelled));
    }

    @GetMapping("/sessions/{id}/analysis/pedals")
    public RallyAnalysisReader.PedalWindow pedals(@PathVariable UUID id, @RequestParam(required = false) String source,
            @RequestParam double from, @RequestParam double to) {
        if (!validTime(from) || !validTime(to) || to < from)
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid pedal time interval");
        return withRecording(id, source, (csv, probe, cancelled, metadata) -> reader.pedals(csv, from, to, cancelled));
    }

    private static boolean validTime(double time) {
        return Double.isFinite(time) && time >= 0 && time <= Long.MAX_VALUE / 1e9;
    }

    @FunctionalInterface
    private interface Read<T> {
        T read(Path csv, Path probe, BooleanSupplier cancelled, SessionMetadata metadata) throws IOException;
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
                var descriptor = recordings.descriptor(id); // Resolve named and legacy UUID files after a restart.
                var startedAt = recordings.completedStart(id)
                        .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "No completed recording"));
                var probe = probes.finalizedCsv(id, startedAt);
                requireIdle(cancelled);
                var data = read.read(recordings.path(id), probe, cancelled, descriptor.metadata());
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
