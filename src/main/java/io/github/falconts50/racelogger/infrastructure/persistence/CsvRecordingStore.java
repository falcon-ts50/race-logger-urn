package io.github.falconts50.racelogger.infrastructure.persistence;

import io.github.falconts50.racelogger.domain.TelemetryFrame;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.io.BufferedWriter;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.List;
import java.util.UUID;

@Component
public final class CsvRecordingStore {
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
