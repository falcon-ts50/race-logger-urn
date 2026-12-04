package io.github.falconts50.racelogger.infrastructure.persistence;

import io.github.falconts50.racelogger.application.measurement.ProbeRecorder;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.cfg.DateTimeFeature;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Instant;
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
        Path csv = sibling(primary, "-probe.csv");
        Path summary = sibling(primary, "-probe.json");
        // Claim the sidecar first; a pre-existing probe file must never be overwritten.
        Files.createFile(summary);
        try {
            return new Output(name, csv, summary, AsyncProbeWriter.open(csv, QUEUE_CAPACITY));
        } catch (IOException | RuntimeException | Error failure) {
            try { Files.deleteIfExists(summary); } catch (IOException cleanup) { failure.addSuppressed(cleanup); }
            throw failure;
        }
    }

    private static Path sibling(Path primary, String suffix) {
        String name = primary.getFileName().toString();
        return primary.resolveSibling(name.substring(0, name.length() - 4) + suffix);
    }

    /** Partial or unclaimed probe files must not prevent the primary channels from being viewed. */
    public Path finalizedCsv(UUID id, Instant startedAt) {
        return finalizedCsv(id, startedAt, false);
    }

    public Path finalizedGraphicsCsv(UUID id, Instant startedAt) {
        return finalizedCsv(id, startedAt, true);
    }

    private Path finalizedCsv(UUID id, Instant startedAt, boolean graphicsOnly) {
        Path primary = recordings.path(id);
        Path csv = sibling(primary, "-probe.csv");
        Path summary = sibling(primary, "-probe.json");
        if (!Files.isRegularFile(csv, LinkOption.NOFOLLOW_LINKS)
                || !Files.isRegularFile(summary, LinkOption.NOFOLLOW_LINKS)) return null;
        try (var input = Files.newInputStream(summary, LinkOption.NOFOLLOW_LINKS)) {
            var report = MAPPER.readValue(input, ProbeRecorder.Report.class);
            if (report == null || report.schemaVersion() != 1 || !id.toString().equals(report.recordingId())
                    || !startedAt.equals(report.recordingStartedAt()) || report.endedAt() == null
                    || !primary.getFileName().toString().equals(report.primaryFileName())) return null;
            if (graphicsOnly && report.pages() != null && !report.pages().isEmpty()
                    && report.pages().stream().noneMatch(p -> p != null && p.available() && "graphics".equals(p.page()))) return null;
            var status = report.status();
            if (status != null && id.toString().equals(status.recordingId())
                    && csv.getFileName().toString().equals(status.fileName()) && status.written() > 0
                    && ("COMPLETED".equals(status.state()) || "LIMIT_REACHED".equals(status.state()))) return csv;
        } catch (IOException | JacksonException unreadable) {
            // Optional diagnostics may be unavailable even for a successfully finalized primary CSV.
        }
        return null;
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
