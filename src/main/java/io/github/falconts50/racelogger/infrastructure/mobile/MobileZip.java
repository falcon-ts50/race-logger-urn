package io.github.falconts50.racelogger.infrastructure.mobile;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.*;
import java.util.concurrent.CancellationException;
import java.util.function.BooleanSupplier;
import java.util.regex.Pattern;
import java.util.zip.CRC32;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/** Schema 1 uses STORE. Only read fixed, bounded members and never extract archive paths. */
final class MobileZip implements AutoCloseable {
    static final int LIMIT = 64 * 1024 * 1024;
    private static final Set<String> REQUIRED = Set.of("manifest.json", "diagnostics.json", "channels.json",
            "motion.csv", "location.csv", "events.csv", "README.txt", "checksums.sha256");
    private static final Pattern HASH = Pattern.compile("([0-9a-f]{64})  ([A-Za-z0-9._-]+)");
    private final ZipFile file;
    private final Map<String, String> hashes = new HashMap<>();

    MobileZip(Path path) throws IOException {
        check(Files.size(path) <= LIMIT, "Archive too large");
        file = new ZipFile(path.toFile(), StandardCharsets.UTF_8);
        try {
            var names = new HashSet<String>();
            long bytes = 0;
            var entries = file.entries();
            while (entries.hasMoreElements()) {
                var member = entries.nextElement();
                var name = member.getName();
                check((REQUIRED.contains(name) || name.equals("vehicle.csv")) && names.add(name),
                        "Unexpected or duplicate ZIP member");
                long size = member.getSize();
                long max = name.endsWith(".csv") ? LIMIT : name.equals("checksums.sha256") ? 2048 : 262144;
                check(member.getMethod() == ZipEntry.STORED && size >= 0 && size <= max
                        && member.getCompressedSize() == size && (bytes += size) <= LIMIT, "Invalid ZIP size or method");
            }
            check(names.containsAll(REQUIRED), "Incomplete archive");
            for (var line : text("checksums.sha256").lines().toList()) {
                var match = HASH.matcher(line);
                check(match.matches() && hashes.putIfAbsent(match.group(2), match.group(1)) == null, "Invalid checksum");
            }
            names.remove("checksums.sha256");
            check(hashes.keySet().equals(names), "Incomplete checksums");
        } catch (IOException | RuntimeException error) {
            file.close();
            throw error;
        }
    }

    boolean hasVehicle() { return hashes.containsKey("vehicle.csv"); }

    String text(String name) throws IOException {
        var entry = file.getEntry(name);
        byte[] bytes;
        try (var input = file.getInputStream(entry)) {
            bytes = input.readNBytes((int) entry.getSize() + 1);
        }
        var crc = new CRC32();
        crc.update(bytes);
        check(bytes.length == entry.getSize() && crc.getValue() == entry.getCrc(), "Invalid ZIP member");
        if (!name.equals("checksums.sha256")) {
            try {
                byte[] hash = MessageDigest.getInstance("SHA-256").digest(bytes);
                check(HexFormat.of().formatHex(hash).equals(hashes.get(name)), "SHA-256 mismatch");
            } catch (NoSuchAlgorithmException impossible) {
                throw new AssertionError(impossible);
            }
        }
        return StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString();
    }

    static void check(boolean valid, String reason) throws IOException {
        if (!valid) throw new IOException(reason);
    }

    static void idle(BooleanSupplier cancelled) {
        if (cancelled.getAsBoolean()) throw new CancellationException();
    }

    @Override public void close() throws IOException { file.close(); }
}
