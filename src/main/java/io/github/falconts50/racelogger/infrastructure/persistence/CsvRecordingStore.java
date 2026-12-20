package io.github.falconts50.racelogger.infrastructure.persistence;

import io.github.falconts50.racelogger.application.RecordingStatus;
import io.github.falconts50.racelogger.application.diagnostics.SessionDiagnostics;
import io.github.falconts50.racelogger.domain.SessionMetadata;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.cfg.DateTimeFeature;
import tools.jackson.databind.json.JsonMapper;

import java.io.BufferedWriter;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.*;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;

@Component
@Slf4j
public final class CsvRecordingStore {
    // Keep persisted formats independent of HTTP mapper customizations.
    private static final JsonMapper MAPPER = JsonMapper.builder()
            .disable(DateTimeFeature.WRITE_DATES_AS_TIMESTAMPS).build();
    private static final Pattern LEGACY = Pattern.compile("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}\\.csv");
    private final Path directory;
    private final Path reservations;
    private final Clock clock;
    private final Map<UUID, RecordingDescriptor> descriptors = new ConcurrentHashMap<>();
    // Published manifests are immutable. External edits are only considered after a restart.
    private final Set<String> loadedReservations = new HashSet<>();
    private final Set<String> warnedReservations = new HashSet<>();
    private record Reservation(int schemaVersion, RecordingDescriptor recording) { }

    @Autowired
    public CsvRecordingStore(@Value("${race-logger.recording-directory}") String directory) {
        this(directory, Clock.systemDefaultZone());
    }

    public CsvRecordingStore(String directory, Clock clock) {
        this.directory = Path.of(directory).toAbsolutePath().normalize();
        this.reservations = this.directory.resolve(".sessions");
        this.clock = Objects.requireNonNull(clock);
        try { refreshDescriptors(); }
        catch (IOException failure) { log.warn("Cannot load recording names: {}", failure.toString()); }
    }

    public BufferedWriter create(UUID id) throws IOException {
        return create(id, clock.instant(), SessionMetadata.unknown());
    }

    public BufferedWriter create(UUID id, Instant requestedAt, SessionMetadata metadata) throws IOException {
        return create(id, requestedAt, metadata, RecordingCsvFormat.RALLY);
    }

    public synchronized BufferedWriter create(UUID id, Instant requestedAt, SessionMetadata metadata, RecordingCsvFormat format) throws IOException {
        Objects.requireNonNull(id);
        Objects.requireNonNull(requestedAt);
        Objects.requireNonNull(metadata);
        Files.createDirectories(directory);
        Files.createDirectories(reservations);
        if (!Files.isDirectory(reservations, LinkOption.NOFOLLOW_LINKS)) throw new IOException("Invalid recording metadata directory");
        refreshDescriptors();
        if (descriptors.containsKey(id) || Files.exists(directory.resolve(id + ".csv"), LinkOption.NOFOLLOW_LINKS))
            throw new FileAlreadyExistsException("Recording identity already exists: " + id);
        LocalDate date = requestedAt.atZone(clock.getZone()).toLocalDate();
        long sequence = nextSequence(date);
        for (;;) {
            if (sequence > Integer.MAX_VALUE) throw new IOException("Daily recording sequence exhausted for " + date);
            String name = RecordingFileNames.csv(date, (int) sequence, metadata);
            var descriptor = new RecordingDescriptor(id, name, RecordingFileNames.diagnostics(name),
                    requestedAt, date, (int) sequence, metadata, false);
            byte[] manifest = json(new Reservation(1, descriptor));
            Path reservation = reservations.resolve(RecordingFileNames.reservation(date, (int) sequence++));
            try { Files.createFile(reservation); }
            catch (FileAlreadyExistsException collision) { continue; }
            // A placeholder consumes the number without claiming anyone else's CSV or diagnostics.
            Path csv = directory.resolve(name);
            BufferedWriter writer;
            try { writer = Files.newBufferedWriter(csv, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE); }
            catch (FileAlreadyExistsException collision) { continue; }
            try {
                // The UUID mapping is complete before even the CSV header or any telemetry is written.
                atomicWrite(reservation, manifest);
                descriptors.put(id, descriptor);
                loadedReservations.add(reservation.getFileName().toString());
            } catch (IOException | RuntimeException | Error failure) {
                try { writer.close(); } catch (IOException cleanup) { failure.addSuppressed(cleanup); }
                try { Files.deleteIfExists(csv); } catch (IOException cleanup) { failure.addSuppressed(cleanup); }
                throw failure;
            }
            return writeHeader(writer, format);
        }
    }

    private BufferedWriter writeHeader(BufferedWriter writer, RecordingCsvFormat format) throws IOException {
        try {
            writer.write(format.header());
            writer.newLine();
            writer.flush();
            return writer;
        } catch (IOException | RuntimeException | Error failure) {
            try { writer.close(); } catch (IOException cleanup) { failure.addSuppressed(cleanup); }
            throw failure;
        }
    }

    // Active recording paths come from memory; the high-frequency writer never resolves files.
    public Path path(UUID id) {
        var descriptor = descriptors.get(id);
        return directory.resolve(descriptor == null ? id + ".csv" : descriptor.fileName());
    }

    public Path diagnosticsPath(UUID id) {
        var descriptor = descriptors.get(id);
        return directory.resolve(descriptor == null ? id + "-diagnostics.json" : descriptor.diagnosticsFileName());
    }

    public boolean exists(UUID id) { return Files.isRegularFile(path(id), LinkOption.NOFOLLOW_LINKS); }

    public void saveDiagnostics(UUID id, SessionDiagnostics diagnostics) throws IOException {
        Files.createDirectories(directory);
        atomicWrite(diagnosticsPath(id), json(diagnostics));
    }

    private static byte[] json(Object value) throws IOException {
        try { return MAPPER.writerWithDefaultPrettyPrinter().writeValueAsBytes(value); }
        catch (JacksonException failure) { throw new IOException("Cannot serialize recording metadata", failure); }
    }

    private static void atomicWrite(Path destination, byte[] json) throws IOException {
        Path temporary = Files.createTempFile(destination.getParent(), "recording-metadata-", ".tmp");
        try {
            try (var channel = FileChannel.open(temporary, StandardOpenOption.WRITE, StandardOpenOption.TRUNCATE_EXISTING)) {
                ByteBuffer buffer = ByteBuffer.wrap(json);
                while (buffer.hasRemaining()) channel.write(buffer);
                channel.force(true);
            }
            // Readers see a complete document or the original placeholder/sidecar, never partial JSON.
            Files.move(temporary, destination, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException | RuntimeException | Error failure) {
            try { Files.deleteIfExists(temporary); } catch (IOException cleanup) { failure.addSuppressed(cleanup); }
            throw failure;
        }
    }

    public SessionDiagnostics readDiagnostics(UUID id) throws IOException {
        refreshDescriptors();
        return readFinalSidecar(id);
    }

    private SessionDiagnostics readFinalSidecar(UUID id) throws IOException {
        try (var input = Files.newInputStream(diagnosticsPath(id), LinkOption.NOFOLLOW_LINKS)) {
            return MAPPER.readValue(input, SessionDiagnostics.class);
        } catch (JacksonException failure) {
            throw new IOException("Cannot parse session diagnostics for " + id, failure);
        }
    }

    /** Only the atomically published diagnostics can distinguish a finished CSV from a crash remnant. */
    public Optional<SessionDiagnostics> completedDiagnostics(UUID id) {
        if (!exists(id) || !Files.isRegularFile(diagnosticsPath(id), LinkOption.NOFOLLOW_LINKS)) return Optional.empty();
        try {
            var sidecar = readFinalSidecar(id);
            if (sidecar != null && (sidecar.schemaVersion() == 1 || sidecar.schemaVersion() == 2)
                    && id.toString().equals(sidecar.recordingId()) && sidecar.endedAt() != null
                    && sidecar.recording() != null && id.toString().equals(sidecar.recording().recordingId())
                    && sidecar.recording().state() == RecordingStatus.State.COMPLETED
                    && sidecar.recording().samples() > 0 && sidecar.startedAt() != null)
                return Optional.of(sidecar);
        } catch (IOException unreadable) {
            log.debug("Cannot read final diagnostics for {}", id, unreadable);
        }
        return Optional.empty();
    }

    public Optional<Instant> completedStart(UUID id) {
        return completedDiagnostics(id).map(SessionDiagnostics::startedAt);
    }

    public List<UUID> list() throws IOException {
        return listDescriptors().stream().map(RecordingDescriptor::id).toList();
    }

    public RecordingDescriptor descriptor(UUID id) throws IOException {
        refreshDescriptors();
        var known = descriptors.get(id);
        if (known != null) return known;
        Path legacy = directory.resolve(id + ".csv");
        if (!Files.isRegularFile(legacy, LinkOption.NOFOLLOW_LINKS)) throw new NoSuchFileException(legacy.toString());
        return legacyDescriptor(id, legacy);
    }

    public List<RecordingDescriptor> listDescriptors() throws IOException {
        refreshDescriptors();
        if (!Files.isDirectory(directory)) return List.of();
        var result = new ArrayList<RecordingDescriptor>();
        for (var descriptor : descriptors.values())
            if (Files.isRegularFile(directory.resolve(descriptor.fileName()), LinkOption.NOFOLLOW_LINKS)) result.add(descriptor);
        try (var entries = Files.newDirectoryStream(directory)) {
            for (Path path : entries) {
                String name = path.getFileName().toString();
                if (LEGACY.matcher(name).matches() && Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)) {
                    UUID id = UUID.fromString(name.substring(0, name.length() - 4));
                    if (!descriptors.containsKey(id)) result.add(legacyDescriptor(id, path));
                }
            }
        }
        result.sort(Comparator.comparing(RecordingDescriptor::createdAt)
                .thenComparingInt(RecordingDescriptor::sequence).reversed().thenComparing(RecordingDescriptor::fileName));
        return List.copyOf(result);
    }

    private RecordingDescriptor legacyDescriptor(UUID id, Path csv) throws IOException {
        Instant createdAt = Files.getLastModifiedTime(csv, LinkOption.NOFOLLOW_LINKS).toInstant();
        return new RecordingDescriptor(id, id + ".csv", id + "-diagnostics.json", createdAt,
                createdAt.atZone(clock.getZone()).toLocalDate(), 0, SessionMetadata.unknown(), true);
    }

    private synchronized void refreshDescriptors() throws IOException {
        if (!Files.isDirectory(reservations, LinkOption.NOFOLLOW_LINKS)) return;
        try (var entries = Files.list(reservations)) {
            for (Path path : entries.sorted().toList()) {
                String name = path.getFileName().toString();
                if (loadedReservations.contains(name) || !name.matches("\\d{4}-\\d{2}-\\d{2}_\\d{3,10}\\.json")
                        || !Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS) || Files.size(path) == 0) continue;
                try {
                    Reservation reservation = MAPPER.readValue(Files.readAllBytes(path), Reservation.class);
                    RecordingDescriptor descriptor = reservation.recording();
                    if (reservation.schemaVersion() != 1 || !valid(path, descriptor))
                        throw new IOException("Invalid recording reservation");
                    var previous = descriptors.putIfAbsent(descriptor.id(), descriptor);
                    if (previous != null && !previous.equals(descriptor))
                        log.warn("Conflicting recording reservation ignored: {}", path.getFileName());
                    loadedReservations.add(name);
                } catch (JacksonException | IllegalArgumentException | NullPointerException malformed) {
                    if (warnedReservations.add(name)) log.warn("Malformed recording reservation ignored: {}", name);
                } catch (IOException malformed) {
                    if (warnedReservations.add(name))
                        log.warn("Unreadable recording reservation ignored: {} ({})", name, malformed.getMessage());
                }
            }
        }
    }

    static byte[] shareMetadata(RecordingDescriptor descriptor) throws IOException {
        return json(new Reservation(1, descriptor));
    }

    static boolean matchesLegacy(byte[] bytes, UUID id) {
        try {
            var reservation = MAPPER.readValue(bytes, Reservation.class);
            if (reservation == null || reservation.schemaVersion() != 1) return false;
            var file = reservation.recording();
            return file != null && file.legacy() && id.equals(file.id())
                    && (id + ".csv").equals(file.fileName()) && (id + "-diagnostics.json").equals(file.diagnosticsFileName());
        } catch (JacksonException invalid) {
            return false;
        }
    }

    static RecordingDescriptor restoreMetadata(Path directory, byte[] bytes) throws IOException {
        var reservation = MAPPER.readValue(bytes, Reservation.class);
        if (reservation == null || reservation.schemaVersion() != 1 || reservation.recording() == null)
            throw new IOException("Missing recording metadata");
        var descriptor = reservation.recording();
        if (descriptor.legacy()) {
            if (descriptor.id() == null || !(descriptor.id() + ".csv").equals(descriptor.fileName())
                    || !(descriptor.id() + "-diagnostics.json").equals(descriptor.diagnosticsFileName()))
                throw new IOException("Invalid legacy metadata");
        } else {
            var target = directory.resolve(".sessions").resolve(
                    RecordingFileNames.reservation(descriptor.recordingDate(), descriptor.sequence()));
            if (!valid(target, descriptor)) throw new IOException("Invalid recording metadata");
            Files.createDirectory(target.getParent());
            Files.write(target, bytes, StandardOpenOption.CREATE_NEW);
        }
        return descriptor;
    }

    private static boolean valid(Path path, RecordingDescriptor descriptor) {
        return descriptor != null && descriptor.id() != null && descriptor.createdAt() != null
                && descriptor.recordingDate() != null && descriptor.sequence() > 0 && !descriptor.legacy()
                && descriptor.metadata() != null
                && path.getFileName().toString().equals(RecordingFileNames.reservation(descriptor.recordingDate(), descriptor.sequence()))
                && RecordingFileNames.csv(descriptor.recordingDate(), descriptor.sequence(), descriptor.metadata()).equals(descriptor.fileName())
                && RecordingFileNames.diagnostics(descriptor.fileName()).equals(descriptor.diagnosticsFileName());
    }

    // Never use a cached mapping alone to authorize removal from disk.
    Path checkedReservation(RecordingDescriptor descriptor) throws IOException {
        if (descriptor.legacy()) return null;
        var path = reservations.resolve(RecordingFileNames.reservation(descriptor.recordingDate(), descriptor.sequence()));
        if (!Files.isDirectory(reservations, LinkOption.NOFOLLOW_LINKS)
                || !Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)) throw new IOException("Missing reservation");
        try (var in = Files.newInputStream(path, LinkOption.NOFOLLOW_LINKS)) {
            var current = MAPPER.readValue(in, Reservation.class);
            if (current == null || current.schemaVersion() != 1 || !descriptor.equals(current.recording()))
                throw new IOException("Recording identity changed");
        } catch (JacksonException invalid) {
            throw new IOException("Invalid reservation", invalid);
        }
        return path;
    }

    void forget(UUID id, Path reservation) {
        descriptors.remove(id);
        if (reservation != null) loadedReservations.remove(reservation.getFileName().toString());
    }

    private long nextSequence(LocalDate date) throws IOException {
        Pattern pattern = Pattern.compile(Pattern.quote(date + "_") + "(\\d+)(?:\\.json|_.*\\.(?:csv|json))", Pattern.CASE_INSENSITIVE);
        long maximum = 0;
        for (Path folder : List.of(reservations, directory)) {
            try (var entries = Files.newDirectoryStream(folder)) {
                for (Path path : entries) {
                    var matcher = pattern.matcher(path.getFileName().toString());
                    if (!matcher.matches()) continue;
                    try { maximum = Math.max(maximum, Long.parseLong(matcher.group(1))); }
                    catch (NumberFormatException exhausted) { throw new IOException("Recording sequence is out of range", exhausted); }
                }
            }
        }
        return maximum >= Integer.MAX_VALUE ? (long) Integer.MAX_VALUE + 1 : maximum + 1;
    }
}
