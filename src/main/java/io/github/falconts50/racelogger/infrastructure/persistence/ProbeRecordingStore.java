package io.github.falconts50.racelogger.infrastructure.persistence;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import io.github.falconts50.racelogger.application.measurement.ProbePage;
import io.github.falconts50.racelogger.application.measurement.ProbeRecorder;
import io.github.falconts50.racelogger.infrastructure.simulator.acr.RallyChannelCsv;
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
import java.util.List;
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

    public Output create(UUID id, boolean compact) throws IOException {
        Path primary = recordings.path(id);
        String name = primary.getFileName().toString();
        String suffix = compact ? "-channels" : "-probe";
        Path csv = sibling(primary, suffix + ".csv");
        Path summary = sibling(primary, suffix + ".json");
        // Claim the sidecar first; a pre-existing probe file must never be overwritten.
        Files.createFile(summary);
        try {
            return new Output(name, csv, summary, AsyncProbeWriter.open(csv, QUEUE_CAPACITY, compact));
        } catch (IOException | RuntimeException | Error failure) {
            try { Files.deleteIfExists(summary); } catch (IOException cleanup) { failure.addSuppressed(cleanup); }
            throw failure;
        }
    }

    private static Path sibling(Path primary, String suffix) {
        String name = primary.getFileName().toString();
        return primary.resolveSibling(name.substring(0, name.length() - 4) + suffix);
    }

    /** Both formats bind their finalized channels to the exact primary recording and start clock. */
    @JsonIgnoreProperties(ignoreUnknown = true)
    private record ChannelSummary(int schemaVersion, String simulator, String layout, String recordingId,
                                  String primaryFileName, Instant recordingStartedAt, Instant endedAt,
                                  List<ProbePage> pages, ProbeRecorder.Status status) { }

    private record Finalized(Path csv, List<ProbePage> pages) { }

    /** Partial or unclaimed sidecars must not prevent the primary channels from being viewed. */
    public Path finalizedCsv(UUID id, Instant startedAt) {
        return finalizedCsv(id, startedAt, false);
    }

    public Path finalizedGraphicsCsv(UUID id, Instant startedAt) {
        return finalizedCsv(id, startedAt, true);
    }

    private Path finalizedCsv(UUID id, Instant startedAt, boolean graphicsOnly) {
        Path primary = recordings.path(id);
        var file = finalized(primary, id, startedAt, true);
        if (file == null) file = finalized(primary, id, startedAt, false);
        if (file == null) return null;
        // Old diagnostics can omit page availability; the reader checks a bounded prefix in that case.
        if (graphicsOnly && file.pages() != null && !file.pages().isEmpty()
                && file.pages().stream().noneMatch(p -> p != null && p.available() && "graphics".equals(p.page())))
            return null;
        return file.csv();
    }

    private Finalized finalized(Path primary, UUID id, Instant startedAt, boolean compact) {
        String suffix = compact ? "-channels" : "-probe";
        Path csv = sibling(primary, suffix + ".csv");
        Path summary = sibling(primary, suffix + ".json");
        if (!Files.isRegularFile(csv, LinkOption.NOFOLLOW_LINKS)
                || !Files.isRegularFile(summary, LinkOption.NOFOLLOW_LINKS)) return null;
        try (var input = Files.newInputStream(summary, LinkOption.NOFOLLOW_LINKS)) {
            var report = MAPPER.readValue(input, ChannelSummary.class);
            if (report == null || report.schemaVersion() != 1 || !id.toString().equals(report.recordingId())
                    || !startedAt.equals(report.recordingStartedAt()) || report.endedAt() == null
                    || !primary.getFileName().toString().equals(report.primaryFileName())) return null;
            if (compact && (!RallyChannelCsv.SIMULATOR.equals(report.simulator()) || !RallyChannelCsv.LAYOUT.equals(report.layout())
                    || report.pages() == null || report.pages().stream().noneMatch(p -> p != null && p.available()))) return null;
            var status = report.status();
            if (status != null && id.toString().equals(status.recordingId())
                    && csv.getFileName().toString().equals(status.fileName()) && status.written() > 0
                    && ("COMPLETED".equals(status.state()) || (compact ? "PARTIAL" : "LIMIT_REACHED").equals(status.state())))
                return new Finalized(csv, report.pages());
        } catch (IOException | JacksonException unreadable) {
            // Optional diagnostics may be unavailable even for a successfully finalized primary CSV.
        }
        return null;
    }

    // An adjacent file with a similar name alone does not establish ownership.
    List<Path> relatedFiles(UUID id) throws IOException {
        var primary = recordings.path(id);
        var files = new java.util.ArrayList<Path>();
        for (String suffix : List.of("-channels", "-probe")) {
            Path summary = sibling(primary, suffix + ".json");
            if (!Files.isRegularFile(summary, LinkOption.NOFOLLOW_LINKS)) continue;
            Path csv = sibling(primary, suffix + ".csv");
            try (var in = Files.newInputStream(summary, LinkOption.NOFOLLOW_LINKS)) {
                var report = MAPPER.readValue(in, ChannelSummary.class);
                if (report == null || !id.toString().equals(report.recordingId())
                        || !primary.getFileName().toString().equals(report.primaryFileName())) continue;
                if (report.status() != null && id.toString().equals(report.status().recordingId())
                        && csv.getFileName().toString().equals(report.status().fileName())
                        && Files.isRegularFile(csv, LinkOption.NOFOLLOW_LINKS)) files.add(csv);
                files.add(summary);
            } catch (JacksonException malformed) {
                // Leave unrecognized sidecars untouched.
            }
        }
        return files;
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
