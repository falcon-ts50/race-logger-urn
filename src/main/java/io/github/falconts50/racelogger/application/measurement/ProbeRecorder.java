package io.github.falconts50.racelogger.application.measurement;

import io.github.falconts50.racelogger.configuration.ProbeSettings;
import io.github.falconts50.racelogger.configuration.ChannelsSettings;
import io.github.falconts50.racelogger.infrastructure.simulator.acr.RallyChannelCsv;
import io.github.falconts50.racelogger.infrastructure.persistence.ProbeRecordingStore;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** Standard analytical or opt-in raw acquisition on the owning collector thread. All file writes use a bounded writer. */
@Component
@RequiredArgsConstructor
@Slf4j
public final class ProbeRecorder {
    private final ProbeSettings settings;
    private final ChannelsSettings channels;
    private final @Nullable ProbeSourceFactory sources;
    private final ProbeRecordingStore store;
    private volatile Status latest = Status.idle("WAITING");

    public record Status(String recordingId, String state, long observed, long written, long dropped,
                         long unstable, int queueHighWater, String message, String fileName) {
        static Status idle(String state) { return new Status(null, state, 0, 0, 0, 0, 0, "", null); }
    }

    public record Report(int schemaVersion, String recordingId, String primaryFileName,
                         Instant recordingStartedAt, Instant endedAt, ProbeSettings settings,
                         int queueCapacity, List<ProbePage> pages, Status status) { }

    public record CompactReport(int schemaVersion, String simulator, String layout, String gameBuild,
                                String recordingId, String primaryFileName, Instant recordingStartedAt,
                                Instant endedAt, int intervalMillis, int queueCapacity,
                                List<ProbePage> pages, Status status) { }

    public boolean rawEnabled() { return sources != null && settings.enabled(); }

    public boolean compactEnabled() { return sources != null && channels.enabled() && !settings.enabled(); }

    public Status status() { return rawEnabled() || compactEnabled() ? latest : Status.idle("DISABLED"); }

    /** EVO currently supplies its wheel channels in the primary CSV. */
    public void skipUnsupported(UUID id) {
        latest = new Status(id.toString(), "DISABLED", 0, 0, 0, 0, 0, "", null);
    }

    /** Null is the disabled/failure path: no per-frame probe work is then required. */
    public Session open(UUID id) {
        if (!rawEnabled() && !compactEnabled()) return null;
        ProbeRecordingStore.Output output = null;
        ProbeSource source = null;
        try {
            output = store.create(id, compactEnabled());
            source = sources.open();
            var session = new Session(id, output, source);
            if (session.pages.stream().noneMatch(ProbePage::available))
                session.stopSampling("UNAVAILABLE", "No candidate page could be mapped; see page errors");
            session.publish();
            return session;
        } catch (IOException | RuntimeException | LinkageError failure) {
            if (source != null) {
                try { source.close(); } catch (IOException | RuntimeException | LinkageError cleanup) { failure.addSuppressed(cleanup); }
            }
            if (output != null) {
                try { output.writer().close(); }
                catch (IOException | RuntimeException | LinkageError cleanup) { failure.addSuppressed(cleanup); }
            }
            latest = new Status(id.toString(), "FAILED", 0, output == null ? 0 : output.writer().written(),
                    0, 0, 0, detail(failure), output == null ? null : output.csv().getFileName().toString());
            if (output != null) {
                try { store.finish(output, report(id, null, output, List.of(), latest)); }
                catch (IOException | RuntimeException | LinkageError cleanup) {
                    latest = new Status(id.toString(), "FAILED", 0, output.writer().written(), 0, 0, 0,
                            detail(failure) + "; summary: " + detail(cleanup), output.csv().getFileName().toString());
                }
            }
            log.warn("Optional channel recording {} could not start: {}", id, latest.message());
            return null;
        }
    }

    private Object report(UUID id, Instant startedAt, ProbeRecordingStore.Output output,
                          List<ProbePage> pages, Status status) {
        if (compactEnabled()) {
            return new CompactReport(1, RallyChannelCsv.SIMULATOR, RallyChannelCsv.LAYOUT, channels.gameBuild(),
                    id.toString(), output.primaryFileName(), startedAt, Instant.now(), channels.intervalMillis(),
                    ProbeRecordingStore.QUEUE_CAPACITY, pages, status);
        }
        return new Report(1, id.toString(), output.primaryFileName(), startedAt, Instant.now(),
                settings, ProbeRecordingStore.QUEUE_CAPACITY, pages, status);
    }

    private static String detail(Throwable failure) {
        return failure.getMessage() == null ? failure.getClass().getSimpleName() : failure.getMessage();
    }

    /** Created, sampled and closed exclusively by the primary collector, including native resources. */
    public final class Session implements AutoCloseable {
        private final UUID id;
        private long originNanos;
        private Instant startedAt;
        private final ProbeRecordingStore.Output output;
        private final ProbeSource source;
        private final List<ProbePage> pages;
        private final boolean compact = compactEnabled();
        private final long intervalNanos = (compact ? channels.intervalMillis() : settings.intervalMillis()) * 1_000_000L;
        private boolean sampling = true, begun, closed, sourceFailed;
        private long nextReadNanos, observed, unstable;
        private String state = "PREPARING";
        private String message = compact ? "Recording Rally analytical channels"
                : "Exploratory raw prefixes; offsets, units and packet semantics unvalidated";

        private Session(UUID id, ProbeRecordingStore.Output output, ProbeSource source) {
            this.id = id;
            this.output = output;
            this.source = source;
            this.pages = List.copyOf(source.pages());
        }

        /** Establish the shared clock only after all optional startup work has finished. */
        public void begin(long originNanos, Instant recordingStartedAt) {
            if (begun || closed) throw new IllegalStateException("Probe clock already initialized or closed");
            this.originNanos = originNanos;
            this.startedAt = java.util.Objects.requireNonNull(recordingStartedAt);
            begun = true;
            if (state.equals("PREPARING")) state = "RECORDING";
            publish();
        }

        public void sample(long recordingElapsedNanos, Integer recordingPacketId) {
            if (!sampling) return;
            if (!begun) throw new IllegalStateException("Probe clock is not initialized");
            if (recordingElapsedNanos < nextReadNanos) return;
            if (!compact && recordingElapsedNanos >= settings.maxSeconds() * 1_000_000_000L) {
                stopSampling("LIMIT_REACHED", "Probe duration limit reached; primary recording continues");
                publish();
                return;
            }
            nextReadNanos = recordingElapsedNanos + intervalNanos;
            List<ProbeSnapshot> snapshots;
            try {
                snapshots = source.read();
            } catch (IOException | RuntimeException | LinkageError failure) {
                sourceFailed = true;
                stopSampling("FAILED", detail(failure));
                log.warn("Optional channel source {} stopped: {}", id, message);
                publish();
                return;
            }
            try {
                output.writer().checkFailure();
                for (ProbeSnapshot snapshot : snapshots) {
                    if (!compact && observed >= settings.maxSnapshots()) break;
                    observed++;
                    if (!snapshot.packetStable()) unstable++;
                    output.writer().offer(recordingElapsedNanos, recordingPacketId, originNanos, snapshot);
                }
                if (!compact && observed >= settings.maxSnapshots())
                    stopSampling("LIMIT_REACHED", "Probe snapshot limit reached; primary recording continues");
            } catch (IOException | RuntimeException | LinkageError failure) {
                stopSampling("FAILED", detail(failure));
                log.warn("Optional channel recording {} stopped: {}", id, message);
            }
            publish();
        }

        private void stopSampling(String finalState, String reason) {
            if (!sampling) return;
            sampling = false;
            state = finalState;
            message = reason;
            try { source.close(); }
            catch (IOException | RuntimeException | LinkageError failure) {
                state = "FAILED";
                message += "; native close: " + detail(failure);
            } finally {
                output.writer().finishProducing();
            }
        }

        private Status snapshot() {
            return new Status(id.toString(), state, observed, output.writer().written(), output.writer().drops(),
                    unstable, output.writer().highWater(), message, output.csv().getFileName().toString());
        }

        private void publish() { latest = snapshot(); }

        /** Stop native sampling before primary CSV drain, without waiting for diagnostic disk I/O. */
        public void finishCapture() {
            stopSampling("DRAINING", "Finishing channel output");
            publish();
        }

        @Override public void close() {
            if (closed) return;
            closed = true;
            finishCapture();
            try {
                output.writer().close();
                // A finalized prefix is still useful when the source disappeared midway through a run.
                if (compact && sourceFailed && output.writer().written() > 0) state = "PARTIAL";
            } catch (IOException | RuntimeException | LinkageError failure) {
                state = "FAILED";
                message += "; output: " + detail(failure);
            }
            if (state.equals("DRAINING")) {
                state = "COMPLETED";
                message = compact ? "Rally analytical channels saved" : "Raw probe closed; interpret only after channel validation";
            }
            Status finalStatus = snapshot();
            latest = new Status(id.toString(), "FINALIZING", finalStatus.observed(), finalStatus.written(),
                    finalStatus.dropped(), finalStatus.unstable(), finalStatus.queueHighWater(),
                    "Saving channel summary", finalStatus.fileName());
            try {
                store.finish(output, report(id, startedAt, output, pages, finalStatus));
                latest = finalStatus;
            } catch (IOException | RuntimeException | LinkageError failure) {
                state = "FAILED";
                message += "; summary: " + detail(failure);
                publish();
                log.warn("Cannot save channel summary for {}: {}", id, message);
            }
        }
    }
}
