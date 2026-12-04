package io.github.falconts50.racelogger.infrastructure.persistence;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.cfg.DateTimeFeature;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.UUID;

/** Diagnostic siblings of an already-created primary CSV; existing files are never claimed. */
@Component
@RequiredArgsConstructor
public final class ProbeRecordingStore {
    public static final int QUEUE_CAPACITY = 512;
    private static final JsonMapper MAPPER = JsonMapper.builder()
            .disable(DateTimeFeature.WRITE_DATES_AS_TIMESTAMPS).build();
    private final CsvRecordingStore recordings;

    public record Output(String primaryFileName, Path csv, Path summary, AsyncProbeWriter writer) { }

    public Output create(UUID id) throws IOException {
        Path primary = recordings.path(id);
        String name = primary.getFileName().toString();
        String stem = name.substring(0, name.length() - 4);
        Path csv = primary.resolveSibling(stem + "-probe.csv");
        Path summary = primary.resolveSibling(stem + "-probe.json");
        // Claim the sidecar first; a pre-existing probe file must never be overwritten.
        Files.createFile(summary);
        try {
            return new Output(name, csv, summary, AsyncProbeWriter.open(csv, QUEUE_CAPACITY));
        } catch (IOException | RuntimeException | Error failure) {
            try { Files.deleteIfExists(summary); } catch (IOException cleanup) { failure.addSuppressed(cleanup); }
            throw failure;
        }
    }

    public void finish(Output output, Object report) throws IOException {
        byte[] bytes;
        try { bytes = MAPPER.writerWithDefaultPrettyPrinter().writeValueAsBytes(report); }
        catch (JacksonException failure) { throw new IOException("Cannot serialize probe summary", failure); }
        Path temporary = Files.createTempFile(output.summary().getParent(), "probe-summary-", ".tmp");
        try {
            Files.write(temporary, bytes);
            Files.move(temporary, output.summary(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException | RuntimeException | Error failure) {
            try { Files.deleteIfExists(temporary); } catch (IOException cleanup) { failure.addSuppressed(cleanup); }
            throw failure;
        }
    }
}
