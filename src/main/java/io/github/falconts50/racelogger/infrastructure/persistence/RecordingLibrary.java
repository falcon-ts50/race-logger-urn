package io.github.falconts50.racelogger.infrastructure.persistence;

import io.github.falconts50.racelogger.application.diagnostics.SessionDiagnostics;
import io.github.falconts50.racelogger.infrastructure.mobile.MobileArchiveStore;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CancellationException;
import java.util.function.BooleanSupplier;

/** Read-only catalogue. Registering a directory never changes the recorder's output directory. */
@Component
public final class RecordingLibrary {
    private static final int MAX_RUNS = 256;
    private static final int MAX_MANUAL = 32;
    private final Path configured, standard, evo, measurements;
    private final Path downloads;

    Path downloads() { return downloads; }
    private final Source current;
    private final RecordingArchive archives;

    public RecordingArchive archives() { return archives; }
    private final MobileArchiveStore mobile;

    public MobileArchiveStore mobile() { return mobile; }
    private final Map<Path, Source> cache = new LinkedHashMap<>();
    private final Map<Path, Source> manual = new LinkedHashMap<>();

    public record Source(String id, Path directory, CsvRecordingStore recordings, ProbeRecordingStore probes,
                         boolean imported) {
        public Source(String id, Path directory, CsvRecordingStore recordings, ProbeRecordingStore probes) {
            this(id, directory, recordings, probes, false);
        }

        Source asImported() {
            return new Source(id, directory, recordings, probes, true);
        }
    }
    public record Entry(String source, String directory, RecordingDescriptor recording,
                        java.time.Instant startedAt, boolean analysisAvailable, boolean diagnosticsAvailable,
                        boolean imported) { }
    public record Snapshot(List<Source> sources, List<String> warnings) { }
    public record History(List<Entry> recordings, List<String> warnings) { }

    @Autowired
    public RecordingLibrary(CsvRecordingStore store, ProbeRecordingStore probes,
                            @Value("${race-logger.recording-directory}") String configured,
                            @Value("${user.home}") String home) {
        this.configured = Path.of(configured).toAbsolutePath().normalize();
        downloads = Path.of(home, "Downloads").toAbsolutePath().normalize();
        mobile = new MobileArchiveStore(this.configured);
        archives = new RecordingArchive(this.configured.resolve("shared"));
        standard = Path.of(home, "RaceLogger", "recordings").toAbsolutePath().normalize();
        evo = Path.of(home, "RaceLogger", "evo", "recordings").toAbsolutePath().normalize();
        measurements = Path.of(home, "RaceLogger", "measurements").toAbsolutePath().normalize();
        current = new Source(key(this.configured), this.configured, store, probes);
    }

    private static String key(Path directory) {
        return UUID.nameUUIDFromBytes(directory.toString().getBytes(StandardCharsets.UTF_8)).toString();
    }

    private Source source(Path directory) {
        return cache.computeIfAbsent(directory, path -> {
            var store = new CsvRecordingStore(path.toString());
            return new Source(key(path), path, store, new ProbeRecordingStore(store));
        });
    }

    private void discover(Path path, Map<Path, Source> result, List<String> warnings) {
        discover(path, result, warnings, false);
    }

    private void discover(Path path, Map<Path, Source> result, List<String> warnings, boolean imported) {
        if (!Files.isDirectory(path, LinkOption.NOFOLLOW_LINKS)) return;
        try {
            var real = path.toRealPath();
            result.computeIfAbsent(real, key -> imported ? source(key).asImported() : source(key));
        } catch (IOException | SecurityException failure) {
            warnings.add("Cannot read directory: " + path);
        }
    }

    public synchronized Snapshot snapshot() {
        var sources = new LinkedHashMap<Path, Source>();
        var warnings = new ArrayList<String>();
        Path currentKey = configured;
        try { currentKey = configured.toRealPath(); } catch (IOException ignored) { /* Not created yet. */ }
        sources.put(currentKey, current);
        discover(standard, sources, warnings);
        discover(evo, sources, warnings);
        if (Files.isDirectory(measurements, LinkOption.NOFOLLOW_LINKS)) {
            try (var runs = Files.list(measurements)) {
                // Bounded discovery, one level only. Never follow run-directory symlinks.
                var candidates = runs.filter(p -> Files.isDirectory(p, LinkOption.NOFOLLOW_LINKS))
                        .sorted(java.util.Comparator.reverseOrder()).limit(MAX_RUNS + 1L).toList();
                if (candidates.size() > MAX_RUNS) warnings.add("Measurement discovery limit reached (256). Open older run folders explicitly.");
                candidates.stream().limit(MAX_RUNS).forEach(p -> discover(p.resolve("recordings"), sources, warnings));
            } catch (IOException | SecurityException failure) {
                warnings.add("Cannot read directory: " + measurements);
            }
        }
        try {
            for (var directory : archives.directories()) discover(directory, sources, warnings, true);
        } catch (IOException failure) {
            warnings.add("Cannot read shared recordings");
        }
        manual.forEach(sources::putIfAbsent);
        cache.keySet().retainAll(sources.keySet());
        return new Snapshot(List.copyOf(sources.values()), List.copyOf(warnings));
    }

    public synchronized Source open(String value) throws IOException {
        if (value != null && value.chars().anyMatch(Character::isISOControl))
            throw new IllegalArgumentException("Folder paths must not contain control characters");
        if (value != null) value = value.strip();
        if (value == null || value.isBlank()
                || value.startsWith("\\\\") || value.startsWith("//"))
            throw new IllegalArgumentException("Enter an absolute local folder path without line breaks");
        var path = Path.of(value.strip());
        if (!path.isAbsolute()) throw new IllegalArgumentException("An absolute local folder path is required");
        if (!Files.isDirectory(path, LinkOption.NOFOLLOW_LINKS)) throw new NoSuchFileException(value);
        if (Files.isDirectory(path.resolve("recordings"), LinkOption.NOFOLLOW_LINKS)) path = path.resolve("recordings");
        var real = path.toRealPath();
        for (var existing : snapshot().sources()) {
            if (Files.isDirectory(existing.directory()) && existing.directory().toRealPath().equals(real)) return existing;
        }
        if (!manual.containsKey(real) && manual.size() >= MAX_MANUAL)
            throw new IllegalArgumentException("At most 32 additional folders can be opened per application session");
        var added = source(real).asImported();
        manual.put(real, added);
        return added;
    }

    public Source resolve(String id) throws NoSuchFileException {
        if (id == null) return current; // Existing current-directory API remains compatible.
        return snapshot().sources().stream().filter(s -> s.id().equals(id)).findFirst()
                .orElseThrow(() -> new NoSuchFileException("Unknown recording source"));
    }

    public History history() {
        return history(() -> false);
    }

    public History history(BooleanSupplier cancelled) {
        var entries = new ArrayList<Entry>();
        var warnings = visitRecordings(cancelled, (source, descriptor, completed) -> {
            entries.add(new Entry(source.id(), source.directory().toString(), descriptor,
                    completed == null ? null : completed.startedAt(), completed != null,
                    Files.isRegularFile(source.recordings().diagnosticsPath(descriptor.id()), LinkOption.NOFOLLOW_LINKS), source.imported()));
        });
        entries.sort(java.util.Comparator.comparing((Entry e) -> e.recording().createdAt()).reversed()
                .thenComparing(e -> e.recording().fileName()).thenComparing(Entry::source));
        return new History(List.copyOf(entries), warnings);
    }

    @FunctionalInterface
    public interface RecordingVisitor {
        void accept(Source source, RecordingDescriptor file, SessionDiagnostics completed);
    }

    /** Discover folders once and parse each final sidecar once for the requested catalogue. */
    public List<String> visitRecordings(BooleanSupplier cancelled, RecordingVisitor visitor) {
        var snapshot = snapshot();
        var warnings = new ArrayList<>(snapshot.warnings());
        for (var source : snapshot.sources()) {
            if (cancelled.getAsBoolean()) throw new CancellationException();
            try {
                for (var descriptor : source.recordings().listDescriptors()) {
                    if (cancelled.getAsBoolean()) throw new CancellationException();
                    visitor.accept(source, descriptor, source.recordings().completedDiagnostics(descriptor.id()).orElse(null));
                }
            } catch (IOException | SecurityException failure) {
                warnings.add("Cannot read directory: " + source.directory());
            }
        }
        return List.copyOf(warnings);
    }
}
