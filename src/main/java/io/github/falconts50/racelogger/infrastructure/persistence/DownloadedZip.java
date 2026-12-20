package io.github.falconts50.racelogger.infrastructure.persistence;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.*;
import java.util.Arrays;
import java.util.UUID;
import java.util.concurrent.CancellationException;
import java.util.function.BooleanSupplier;
import java.util.zip.ZipFile;

import static java.nio.file.LinkOption.NOFOLLOW_LINKS;

/** The browser supplies a basename hint, never a trusted location or proof of ownership. */
final class DownloadedZip {
    private DownloadedZip() {}

    static Path candidate(Path downloads, String name) {
        if (name == null || name.length() > 255 || name.length() <= 4
                || !name.regionMatches(true, name.length() - 4, ".zip", 0, 4)
                || name.contains("/") || name.contains("\\") || name.contains(":")
                || name.chars().anyMatch(Character::isISOControl)
                || name.matches("(?i)^(con|prn|aux|nul|com[0-9]|lpt[0-9])([ .].*)?$")) return null;
        try {
            Path file = downloads.resolve(name);
            return downloads.equals(file.getParent()) && Files.isDirectory(downloads, NOFOLLOW_LINKS)
                    && Files.isRegularFile(file, NOFOLLOW_LINKS) ? file : null;
        } catch (InvalidPathException | SecurityException unavailable) {
            return null;
        }
    }

    static boolean matches(Path archive, RecordingLibrary.Source source, UUID id, Path reservation,
                           BooleanSupplier busy) throws IOException {
        var exported = RecordingArchive.prepare(source, id);
        try (var zip = new ZipFile(archive.toFile())) {
            if (zip.size() != exported.files().size() + 1) return false;
            var metadata = zip.getEntry("recording.json");
            if (metadata == null || metadata.getSize() < 0 || metadata.getSize() > 65536) return false;
            try (var in = zip.getInputStream(metadata)) {
                if (reservation != null) {
                    if (!sameBytes(in, reservation, metadata.getSize(), busy)) return false;
                } else if (!CsvRecordingStore.matchesLegacy(in.readNBytes(65537), id)) return false;
            }
            for (var item : exported.files().entrySet()) {
                var entry = zip.getEntry(item.getKey());
                if (entry == null) return false;
                try (var in = zip.getInputStream(entry)) {
                    if (!sameBytes(in, item.getValue(), entry.getSize(), busy)) return false;
                }
            }
            return true;
        }
    }

    static boolean matchesPhone(Path archive, Path local, BooleanSupplier busy) throws IOException {
        if (Files.isSameFile(archive, local)) return false;
        try (var in = Files.newInputStream(archive, NOFOLLOW_LINKS)) {
            return sameBytes(in, local, Files.size(archive), busy);
        }
    }

    private static boolean sameBytes(InputStream in, Path local, long size, BooleanSupplier busy) throws IOException {
        if (size != Files.size(local)) return false;
        byte[] left = new byte[65536], right = new byte[65536];
        try (var saved = Files.newInputStream(local, NOFOLLOW_LINKS)) {
            while (size > 0) {
                if (busy.getAsBoolean()) throw new CancellationException();
                int n = (int) Math.min(size, left.length);
                if (in.readNBytes(left, 0, n) != n || saved.readNBytes(right, 0, n) != n
                        || !Arrays.equals(left, 0, n, right, 0, n)) return false;
                size -= n;
            }
            return in.read() == -1 && saved.read() == -1;
        }
    }
}
