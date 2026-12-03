package io.github.falconts50.racelogger.infrastructure.persistence;

import io.github.falconts50.racelogger.application.diagnostics.SessionDiagnostics;
import io.github.falconts50.racelogger.domain.TelemetryFrame;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.cfg.DateTimeFeature;
import tools.jackson.databind.json.JsonMapper;

import java.io.BufferedWriter;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.List;
import java.util.UUID;

@Component
public final class CsvRecordingStore {
    // Keep the persisted format independent of HTTP mapper customizations.
    private static final JsonMapper DIAGNOSTICS_MAPPER = JsonMapper.builder()
            .disable(DateTimeFeature.WRITE_DATES_AS_TIMESTAMPS).build();
    private final Path directory;

    public CsvRecordingStore(@Value("${race-logger.recording-directory}") String directory) {
        this.directory = Path.of(directory).toAbsolutePath().normalize();
    }

    public BufferedWriter create(UUID id) throws IOException {
        Files.createDirectories(directory);
        BufferedWriter writer = Files.newBufferedWriter(path(id), StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE);
        try {
            writer.write("elapsed_ns,packet_id,gas,brake,fuel,gear_raw,rpm,steering_raw,speed_kmh");
            writer.newLine();
            return writer;
        } catch (IOException failure) {
            try { writer.close(); } catch (IOException suppressed) { failure.addSuppressed(suppressed); }
            throw failure;
        }
    }

    public void write(BufferedWriter writer, long elapsedNanos, TelemetryFrame f) throws IOException {
        writer.write(elapsedNanos + "," + f.unsignedPacketId() + "," + f.gas() + "," + f.brake()
                + "," + f.fuel() + "," + f.gearRaw() + "," + f.rpm() + "," + f.steeringRaw() + "," + f.speedKmh());
        writer.newLine();
    }

    public Path path(UUID id) { return directory.resolve(id + ".csv"); }
    public Path diagnosticsPath(UUID id) { return directory.resolve(id + "-diagnostics.json"); }
    public boolean exists(UUID id) { return Files.isRegularFile(path(id), LinkOption.NOFOLLOW_LINKS); }

    public void saveDiagnostics(UUID id, SessionDiagnostics diagnostics) throws IOException {
        byte[] json;
        try {
            json = DIAGNOSTICS_MAPPER.writerWithDefaultPrettyPrinter().writeValueAsBytes(diagnostics);
        } catch (JacksonException failure) {
            throw new IOException("Cannot serialize session diagnostics", failure);
        }
        Files.createDirectories(directory);
        Path temporary = Files.createTempFile(directory, id + "-diagnostics-", ".tmp");
        try {
            Files.write(temporary, json, StandardOpenOption.TRUNCATE_EXISTING, StandardOpenOption.WRITE);
            // Same-directory atomic rename: readers see a complete document or no sidecar.
            // Unsupported atomic moves fail visibly instead of exposing a partial JSON file.
            Files.move(temporary, diagnosticsPath(id), StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException | RuntimeException failure) {
            try { Files.deleteIfExists(temporary); }
            catch (IOException cleanup) { failure.addSuppressed(cleanup); }
            throw failure;
        }
    }

    public SessionDiagnostics readDiagnostics(UUID id) throws IOException {
        try {
            return DIAGNOSTICS_MAPPER.readValue(Files.readAllBytes(diagnosticsPath(id)), SessionDiagnostics.class);
        } catch (JacksonException failure) {
            throw new IOException("Cannot parse session diagnostics for " + id, failure);
        }
    }

    public List<UUID> list() throws IOException {
        if (!Files.isDirectory(directory)) return List.of();
        try (var entries = Files.list(directory)) {
            return entries.filter(p -> Files.isRegularFile(p, java.nio.file.LinkOption.NOFOLLOW_LINKS))
                    .map(p -> p.getFileName().toString())
                    .filter(n -> n.matches("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}\\.csv"))
                    .sorted().map(n -> UUID.fromString(n.substring(0, n.length() - 4))).toList();
        }
    }
}
