package io.github.falconts50.racelogger.infrastructure.mobile;

import java.io.*;
import java.nio.file.*;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

import static io.github.falconts50.racelogger.infrastructure.mobile.MobileZip.*;
import static java.nio.file.LinkOption.NOFOLLOW_LINKS;

/** The original ZIP is the only durable artifact. The history index only reads its small JSON members. */
public final class MobileArchiveStore {
    private final Path directory;

    public MobileArchiveStore(Path recordings) {
        directory = recordings.resolve("mobile");
    }

    public record ImportResult(UUID id, boolean duplicate) { }
    public static final class TooLarge extends IOException { }
    public static final class Conflict extends IOException { }
    public static final class Invalid extends IOException {
        Invalid(Exception cause) { super(cause); }
    }

    public synchronized ImportResult save(InputStream input, BooleanSupplier cancelled) throws IOException {
        idle(cancelled);
        Files.createDirectories(directory);
        check(Files.isDirectory(directory, NOFOLLOW_LINKS), "Invalid mobile directory");
        Path staged = Files.createTempFile(directory, ".upload-", ".tmp");
        try {
            try (var output = Files.newOutputStream(staged)) {
                byte[] buffer = new byte[32768];
                int total = 0;
                for (int n; (n = input.read(buffer)) != -1;) {
                    idle(cancelled);
                    if ((total += n) > LIMIT) throw new TooLarge();
                    output.write(buffer, 0, n);
                }
            }
            UUID id = validated(staged, cancelled).info().id();
            Path target = directory.resolve(id + ".zip");
            idle(cancelled);
            // The destination is on the same filesystem. Never use REPLACE_EXISTING.
            try {
                Files.move(staged, target);
                return new ImportResult(id, false);
            } catch (FileAlreadyExistsException exists) {
                if (!Files.isRegularFile(target, NOFOLLOW_LINKS) || Files.mismatch(staged, target) != -1)
                    throw new Conflict();
                return new ImportResult(id, true);
            }
        } finally {
            Files.deleteIfExists(staged);
        }
    }

    private static MobileSession validated(Path path, BooleanSupplier cancelled) throws Invalid {
        try {
            return MobileArchiveReader.read(path, cancelled);
        } catch (IOException | IllegalArgumentException invalid) {
            throw new Invalid(invalid);
        }
    }

    public Path file(UUID id) throws NoSuchFileException {
        Path path = directory.resolve(id + ".zip");
        if (!Files.isDirectory(directory, NOFOLLOW_LINKS) || !Files.isRegularFile(path, NOFOLLOW_LINKS))
            throw new NoSuchFileException("Mobile recording not found");
        return path;
    }

    public Path checkedFile(UUID id, BooleanSupplier cancelled) throws IOException {
        var path = file(id);
        check(MobileArchiveReader.summary(path, cancelled).id().equals(id), "Archive identity changed");
        return path;
    }

    public synchronized MobileSession load(UUID id, BooleanSupplier cancelled) throws IOException {
        MobileSession result = validated(file(id), cancelled);
        check(result.info().id().equals(id), "Archive identity changed");
        idle(cancelled);
        return result;
    }

    public void visit(BooleanSupplier cancelled, Consumer<MobileSession.Summary> visitor, Consumer<String> warn) {
        if (!Files.isDirectory(directory, NOFOLLOW_LINKS)) return;
        try (var files = Files.newDirectoryStream(directory, "*.zip")) {
            for (var path : files) {
                idle(cancelled);
                if (!Files.isRegularFile(path, NOFOLLOW_LINKS)) continue;
                try {
                    var summary = MobileArchiveReader.summary(path, cancelled);
                    check(path.getFileName().toString().equals(summary.id() + ".zip"), "Archive identity changed");
                    visitor.accept(summary);
                } catch (IOException | IllegalArgumentException invalid) {
                    warn.accept("Cannot read a mobile recording.");
                }
            }
        } catch (IOException | DirectoryIteratorException | SecurityException invalid) {
            warn.accept("Cannot open the mobile recording folder.");
        }
    }
}
