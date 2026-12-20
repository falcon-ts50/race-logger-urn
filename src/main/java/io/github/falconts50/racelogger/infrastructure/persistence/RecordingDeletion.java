package io.github.falconts50.racelogger.infrastructure.persistence;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.*;
import java.util.concurrent.CancellationException;
import java.util.function.BooleanSupplier;

import static java.nio.file.LinkOption.NOFOLLOW_LINKS;

/** Resolve the same source and UUID twice. The client never supplies filesystem paths. */
public final class RecordingDeletion {
    private RecordingDeletion() {}

    public record Download(String path, UUID version) {}
    public record Preview(String directory, List<String> files, UUID version, Download download) {}
    public static final class Changed extends IOException {}

    public static Preview preview(RecordingLibrary library, String source, UUID id, BooleanSupplier busy)
            throws IOException {
        return preview(library, source, id, busy, null);
    }

    public static Preview preview(RecordingLibrary library, String source, UUID id, BooleanSupplier busy,
                                  String downloadName) throws IOException {
        return resolve(library, source, id, busy, null, downloadName, null);
    }

    public static void delete(RecordingLibrary library, String source, UUID id, BooleanSupplier busy, UUID version)
            throws IOException {
        delete(library, source, id, busy, version, null, null);
    }

    public static void delete(RecordingLibrary library, String source, UUID id, BooleanSupplier busy, UUID version,
                              String downloadName, UUID downloadVersion) throws IOException {
        resolve(library, source, id, busy, Objects.requireNonNull(version), downloadName, downloadVersion);
    }

    private static Preview resolve(RecordingLibrary library, String source, UUID id, BooleanSupplier busy,
                                   UUID confirmed, String downloadName, UUID downloadVersion) throws IOException {
        if (busy.getAsBoolean()) throw new CancellationException();
        if ("mobile".equals(source)) {
            synchronized (library.mobile()) {
                Path file = library.mobile().checkedFile(id, busy);
                var preview = inspect(file.getParent(), List.of(file));
                return finish(library, preview, confirmed, downloadName, downloadVersion, busy,
                        path -> DownloadedZip.matchesPhone(path, file, busy), () -> Files.delete(file));
            }
        }

        var location = library.resolve(source);
        var directory = location.directory();
        var store = location.recordings();
        if (!Files.isDirectory(directory, NOFOLLOW_LINKS)) throw new NoSuchFileException("Missing directory");
        // Serialize re-import of a shared copy and allocation of local recording numbers.
        synchronized (library.archives()) {
            synchronized (store) {
                var descriptor = store.descriptor(id);
                var primary = store.path(id);
                if (!Files.isRegularFile(primary, NOFOLLOW_LINKS)) throw new NoSuchFileException("Missing CSV");
                try (var in = Files.newInputStream(primary, NOFOLLOW_LINKS)) {
                    String prefix = new String(in.readNBytes(4096), StandardCharsets.UTF_8);
                    String header = prefix.lines().findFirst().orElse("");
                    if (Arrays.stream(RecordingCsvFormat.values()).noneMatch(f -> f.header().equals(header)))
                        throw new Changed();
                }
                var files = new ArrayList<Path>();
                files.add(primary);
                var diagnostics = store.diagnosticsPath(id);
                if (Files.isRegularFile(diagnostics, NOFOLLOW_LINKS)) {
                    var report = store.readDiagnostics(id);
                    if (report != null && id.toString().equals(report.recordingId())) files.add(diagnostics);
                }
                files.addAll(location.probes().relatedFiles(id));
                Path reservation = store.checkedReservation(descriptor);
                if (reservation != null) files.add(reservation);
                var preview = inspect(directory, files);
                boolean shared = library.archives().owns(directory, id);
                return finish(library, preview, confirmed, shared ? downloadName : null, downloadVersion, busy,
                        path -> DownloadedZip.matches(path, location, id, reservation, busy), () -> {
                            remove(directory, files, shared ? null : reservation);
                            store.forget(id, reservation);
                            if (shared) {
                                if (reservation != null) prune(reservation.getParent());
                                prune(directory);
                            }
                        });
            }
        }
    }

    private static Preview inspect(Path directory, List<Path> files) throws IOException {
        var names = new ArrayList<String>();
        var identity = new StringBuilder(directory.toRealPath().toString());
        for (var path : files) {
            var attributes = Files.readAttributes(path, BasicFileAttributes.class, NOFOLLOW_LINKS);
            if (!attributes.isRegularFile()) throw new Changed();
            names.add(directory.relativize(path).toString());
            identity.append('\0').append(path).append('\0').append(attributes.fileKey())
                    .append('/').append(attributes.size()).append('/').append(attributes.lastModifiedTime());
        }
        return new Preview(directory.toString(), List.copyOf(names),
                UUID.nameUUIDFromBytes(identity.toString().getBytes(StandardCharsets.UTF_8)), null);
    }

    @FunctionalInterface
    private interface Match { boolean test(Path path) throws IOException; }

    @FunctionalInterface
    private interface Removal { void run() throws IOException; }

    private static Preview finish(RecordingLibrary library, Preview local, UUID confirmed, String name,
                                  UUID downloadVersion, BooleanSupplier busy, Match match, Removal removal)
            throws IOException {
        if (confirmed != null) {
            verify(local, confirmed, busy);
            if (downloadVersion == null) {
                removal.run();
                return local;
            }
        }
        var downloads = library.downloads();
        Path zip = DownloadedZip.candidate(downloads, name);
        if (confirmed == null) {
            if (zip == null) return local;
            try {
                var version = inspect(downloads, List.of(zip)).version();
                if (match.test(zip))
                    return new Preview(local.directory(), local.files(), local.version(), new Download(zip.toString(), version));
            } catch (IOException | SecurityException | IllegalArgumentException ignored) {
                // An unavailable or malformed external ZIP must not block local-only removal.
            }
            return local;
        }
        if (zip == null) throw new Changed();
        verify(inspect(downloads, List.of(zip)), downloadVersion, busy);
        // Keep the ZIP on its own volume. Validate the actual file being removed after the move.
        Path staged = downloads.resolve(".race-logger-" + UUID.randomUUID() + ".tmp");
        Files.move(zip, staged);
        try {
            if (!Files.isRegularFile(staged, NOFOLLOW_LINKS) || !match.test(staged)) throw new Changed();
            if (busy.getAsBoolean()) throw new CancellationException();
            removal.run();
        } catch (IOException | RuntimeException failure) {
            try { Files.move(staged, zip); }
            catch (IOException restore) { failure.addSuppressed(restore); }
            throw failure;
        }
        Files.delete(staged);
        return local;
    }

    private static void verify(Preview preview, UUID confirmed, BooleanSupplier busy) throws Changed {
        if (busy.getAsBoolean()) throw new CancellationException();
        if (!preview.version().equals(confirmed)) throw new Changed();
    }

    // Stage on the same volume so a locked Windows file can be handled before any content is erased.
    private static void remove(Path directory, List<Path> files, Path keepNumber) throws IOException {
        Path staging = Files.createTempDirectory(directory, ".deleting-");
        var moved = new LinkedHashMap<Path, Path>();
        try {
            for (var original : files) {
                Path staged = staging.resolve(Integer.toString(moved.size()));
                Files.move(original, staged);
                moved.put(original, staged);
            }
            // An empty reservation consumes the old sequence without retaining the recording metadata.
            if (keepNumber != null) Files.createFile(keepNumber);
        } catch (IOException | SecurityException failure) {
            for (var entry : moved.reversed().entrySet()) {
                try { Files.move(entry.getValue(), entry.getKey()); }
                catch (IOException rollback) { failure.addSuppressed(rollback); }
            }
            try { Files.delete(staging); } catch (IOException cleanup) { failure.addSuppressed(cleanup); }
            throw failure;
        }
        for (var staged : moved.values()) Files.delete(staged);
        Files.delete(staging);
    }

    private static void prune(Path directory) throws IOException {
        try { Files.deleteIfExists(directory); }
        catch (DirectoryNotEmptyException ignored) { /* Preserve every unrelated file. */ }
    }
}
