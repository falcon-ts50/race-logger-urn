package io.github.falconts50.racelogger.infrastructure.persistence;

import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.function.BooleanSupplier;
import java.util.zip.*;

import static java.nio.file.LinkOption.NOFOLLOW_LINKS;

/** One completed simulator run. ZIP names never become local paths. */
public final class RecordingArchive {
    private static final long MAX_DATA = 2L << 30;
    private static final int MAX_RUNS = 256;
    private final Path root;

    RecordingArchive(Path root) { this.root = root; }

    public static final class TooLarge extends IOException {}
    public static final class Conflict extends IOException {}
    public static final class Busy extends IOException {}
    public record Imported(UUID id, Path directory, boolean duplicate) {}

    boolean owns(Path directory, UUID id) throws IOException {
        Path expected = root.resolve(id.toString());
        return Files.isDirectory(root, NOFOLLOW_LINKS) && Files.isDirectory(expected, NOFOLLOW_LINKS)
                && Files.isSameFile(directory, expected);
    }

    List<Path> directories() throws IOException {
        if (!Files.isDirectory(root, NOFOLLOW_LINKS)) return List.of();
        try (var stream = Files.list(root)) {
            return stream.filter(p -> p.getFileName().toString().matches("[0-9a-f-]{36}"))
                    .filter(p -> Files.isDirectory(p, NOFOLLOW_LINKS)).limit(MAX_RUNS).toList();
        }
    }

    private static Path summary(Path csv) {
        return csv.resolveSibling(csv.getFileName().toString().replaceFirst("[.]csv$", ".json"));
    }

    public record Export(String name, byte[] metadata, Map<String, Path> files) {
        public void write(OutputStream out) throws IOException {
            try (var zip = new ZipOutputStream(out)) {
                zip.putNextEntry(new ZipEntry("recording.json"));
                zip.write(metadata);
                zip.closeEntry();
                for (var item : files.entrySet()) {
                    zip.putNextEntry(new ZipEntry(item.getKey()));
                    try (var in = Files.newInputStream(item.getValue(), NOFOLLOW_LINKS)) {
                        in.transferTo(zip);
                    }
                    zip.closeEntry();
                }
            }
        }
    }

    public static Export prepare(RecordingLibrary.Source source, UUID id) throws IOException {
        var store = source.recordings();
        var descriptor = store.descriptor(id);
        var start = store.completedStart(id).orElseThrow(() -> new IOException("Incomplete recording"));
        var files = new LinkedHashMap<String, Path>();
        files.put("telemetry.csv", store.path(id));
        files.put("diagnostics.json", store.diagnosticsPath(id));
        var channels = source.probes().finalizedCsv(id, start);
        if (channels != null) {
            var key = channels.toString().endsWith("-channels.csv") ? "channels" : "probe";
            files.put(key + ".csv", channels);
            files.put(key + ".json", summary(channels));
        }
        byte[] metadata = CsvRecordingStore.shareMetadata(descriptor);
        long total = metadata.length;
        if (total > 65536) throw new TooLarge();
        for (var item : files.entrySet()) {
            long size = Files.size(item.getValue());
            if (size > limit(item.getKey()) || (total += size) > MAX_DATA) throw new TooLarge();
        }
        return new Export(descriptor.fileName().replaceFirst("[.]csv$", ".zip"), metadata, files);
    }

    private static long limit(String name) throws IOException {
        return switch (name) {
            case "recording.json" -> 65536;
            case "diagnostics.json", "channels.json", "probe.json" -> 4 << 20;
            case "telemetry.csv", "channels.csv", "probe.csv" -> MAX_DATA;
            default -> throw new IOException("Unexpected entry");
        };
    }

    public synchronized Imported save(InputStream input, BooleanSupplier busy) throws IOException {
        if (busy.getAsBoolean()) throw new Busy();
        Files.createDirectories(root);
        if (!Files.isDirectory(root, NOFOLLOW_LINKS)) throw new IOException("Invalid shared folder");
        var work = Files.createTempDirectory(root, ".import-");
        try {
            var archive = work.resolve("upload.zip");
            try (var out = Files.newOutputStream(archive)) {
                copy(input, out, MAX_DATA + (16 << 20), busy);
            }
            var run = Files.createDirectory(work.resolve("run"));
            UUID id;
            try (var zip = new ZipFile(archive.toFile())) {
                id = unpack(zip, run, busy);
            } catch (IllegalArgumentException | NullPointerException | tools.jackson.core.JacksonException invalid) {
                throw new IOException("Invalid recording", invalid);
            }
            if (busy.getAsBoolean()) throw new Busy();
            var target = root.resolve(id.toString());
            if (Files.exists(target, NOFOLLOW_LINKS)) {
                if (!Files.isDirectory(target, NOFOLLOW_LINKS)) throw new Conflict();
                try (var paths = Files.walk(run); var existingPaths = Files.walk(target, 2)) {
                    var incoming = paths.toList();
                    if (existingPaths.limit(incoming.size() + 1L).count() != incoming.size()) throw new Conflict();
                    for (var path : incoming) {
                        if (busy.getAsBoolean()) throw new Busy();
                        var existing = target.resolve(run.relativize(path));
                        if (Files.isDirectory(path) ? !Files.isDirectory(existing, NOFOLLOW_LINKS)
                                : !Files.isRegularFile(existing, NOFOLLOW_LINKS) || Files.mismatch(existing, path) != -1)
                            throw new Conflict();
                    }
                }
                return new Imported(id, target, true);
            }
            if (directories().size() >= MAX_RUNS) throw new TooLarge();
            Files.move(run, target, StandardCopyOption.ATOMIC_MOVE);
            return new Imported(id, target, false);
        } finally {
            try (var paths = Files.walk(work)) {
                for (var path : paths.sorted(Comparator.reverseOrder()).toList()) Files.deleteIfExists(path);
            }
        }
    }

    private static UUID unpack(ZipFile zip, Path run, BooleanSupplier busy) throws IOException {
        if (zip.size() != 3 && zip.size() != 5) throw new IOException("Unexpected archive layout");
        var names = new HashSet<String>();
        long total = 0;
        for (var entry : Collections.list(zip.entries())) {
            if (!names.add(entry.getName())) throw new IOException("Duplicate entry");
            if (entry.getSize() < 0 || entry.getSize() > limit(entry.getName())
                    || (total += entry.getSize()) > MAX_DATA) throw new TooLarge();
        }
        var metadata = new ByteArrayOutputStream();
        extract(zip, "recording.json", metadata, busy);
        var descriptor = CsvRecordingStore.restoreMetadata(run, metadata.toByteArray());
        var csv = run.resolve(descriptor.fileName());
        extract(zip, "telemetry.csv", csv, busy);
        extract(zip, "diagnostics.json", run.resolve(descriptor.diagnosticsFileName()), busy);
        try (var in = Files.newInputStream(csv)) {
            var prefix = new String(in.readNBytes(4096), java.nio.charset.StandardCharsets.UTF_8);
            int end = prefix.indexOf('\n');
            if (end < 0 || end + 1 >= prefix.length() || Arrays.stream(RecordingCsvFormat.values())
                    .noneMatch(f -> f.header().equals(prefix.substring(0, end).stripTrailing())))
                throw new IOException("Missing telemetry");
        }
        var store = new CsvRecordingStore(run.toString());
        var id = descriptor.id();
        store.descriptor(id);
        var start = store.completedStart(id).orElseThrow(() -> new IOException("Invalid diagnostics"));
        if (zip.size() == 5) {
            String key = names.contains("channels.csv") ? "channels" : "probe";
            String base = descriptor.fileName().replaceFirst("[.]csv$", "-" + key);
            for (String extension : List.of(".csv", ".json"))
                extract(zip, key + extension, run.resolve(base + extension), busy);
            if (new ProbeRecordingStore(store).finalizedCsv(id, start) == null)
                throw new IOException("Invalid channel files");
        }
        return id;
    }

    private static void extract(ZipFile zip, String name, Path file, BooleanSupplier busy) throws IOException {
        try (var out = Files.newOutputStream(file, StandardOpenOption.CREATE_NEW)) {
            extract(zip, name, out, busy);
        }
    }

    private static void extract(ZipFile zip, String name, OutputStream out, BooleanSupplier busy) throws IOException {
        var entry = zip.getEntry(name);
        if (entry == null) throw new IOException("Missing entry");
        try (var in = new CheckedInputStream(zip.getInputStream(entry), new CRC32())) {
            if (copy(in, out, entry.getSize(), busy) != entry.getSize() || in.getChecksum().getValue() != entry.getCrc())
                throw new IOException("Damaged entry");
        }
    }

    private static long copy(InputStream in, OutputStream out, long limit, BooleanSupplier busy) throws IOException {
        byte[] buffer = new byte[65536];
        long count = 0;
        for (int n; (n = in.read(buffer)) != -1;) {
            if (busy.getAsBoolean()) throw new Busy();
            if ((count += n) > limit) throw new TooLarge();
            out.write(buffer, 0, n);
        }
        return count;
    }
}
