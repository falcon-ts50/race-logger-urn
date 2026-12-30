package io.github.falconts50.racelogger.application;

import io.github.falconts50.racelogger.application.measurement.ProbeRecorder;
import io.github.falconts50.racelogger.application.diagnostics.CaptureDiagnostics;
import io.github.falconts50.racelogger.application.diagnostics.SessionDiagnostics;
import io.github.falconts50.racelogger.application.diagnostics.SessionDiagnostics.TerminationReason;
import io.github.falconts50.racelogger.application.timing.PollingTimerFactory;
import io.github.falconts50.racelogger.configuration.CaptureSettings;
import io.github.falconts50.racelogger.domain.TelemetryFrame;
import io.github.falconts50.racelogger.domain.Simulator;
import io.github.falconts50.racelogger.infrastructure.persistence.RecordingCsvFormat;
import io.github.falconts50.racelogger.domain.SessionMetadata;
import io.github.falconts50.racelogger.domain.TelemetrySource;
import io.github.falconts50.racelogger.domain.TelemetrySourceFactory;
import io.github.falconts50.racelogger.domain.TelemetryUnavailableException;
import io.github.falconts50.racelogger.infrastructure.persistence.AsyncCsvWriter;
import io.github.falconts50.racelogger.infrastructure.persistence.CsvRecordingStore;
import jakarta.annotation.PreDestroy;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import java.util.concurrent.locks.LockSupport;

import static io.github.falconts50.racelogger.application.RecordingStatus.State.*;

@Slf4j
@Service
@RequiredArgsConstructor
public final class RecordingService {
    private static final long STALE_NANOS = Duration.ofSeconds(5).toNanos();
    // Keep a short menu visit in the same CSV; finalization deadlines are tracked
    // separately for main-menu/replay and in-session PAUSE.
    private static final long EVO_MENU_POLL_NANOS = Duration.ofMillis(100).toNanos();
    private static final long MAX_NANOS = Duration.ofHours(1).toNanos();
    private final List<TelemetrySourceFactory> factories;
    private volatile Simulator activeSimulator;
    private final CsvRecordingStore store;
    private final PollingTimerFactory timerFactory;
    private final CaptureSettings settings;
    private final RecordingLabelsService labels;
    private final ProbeRecorder probes;
    private volatile RecordingStatus status = RecordingStatus.idle();
    private volatile boolean stopRequested;
    private volatile TerminationReason requestedStopReason = TerminationReason.MANUAL_STOP;
    private Thread worker;
    private boolean closing;
    private volatile long analysisGeneration;
    private Completion completion = Completion.STOPPED;

    private enum Completion { STOPPED, SESSION_ENDED, STALE_SOURCE, SOURCE_UNAVAILABLE, TIME_LIMIT, FAILED }

    public boolean supported() { return factories.stream().anyMatch(TelemetrySourceFactory::supported); }
    public Simulator activeSimulator() { return activeSimulator; }
    public RecordingStatus status() { return status; }
    public record LiveStatus(RecordingStatus recording, long limitSeconds, boolean timeLimitReached) {}

    /** Read the result and its stop reason together, without changing saved diagnostics. */
    public synchronized LiveStatus liveStatus() {
        return new LiveStatus(status, Duration.ofNanos(MAX_NANOS).toSeconds(), completion == Completion.TIME_LIMIT);
    }

    public synchronized boolean busy() { return worker != null; }

    /** A reader from this idle period stays cancelled even after a short intervening capture finishes. */
    public synchronized BooleanSupplier analysisCancellation() {
        if (closing || worker != null) return () -> true;
        long generation = analysisGeneration;
        return () -> analysisGeneration != generation;
    }

    synchronized boolean mayAutomaticallyRestart() {
        return worker == null && (completion == Completion.SESSION_ENDED || completion == Completion.STALE_SOURCE
                || completion == Completion.SOURCE_UNAVAILABLE);
    }
    public synchronized boolean active(UUID id) {
        return worker != null && id.toString().equals(status.recordingId());
    }

    public synchronized RecordingStatus start() {
        return start(false, null);
    }

    synchronized RecordingStatus startAutomatically(TelemetrySourceFactory confirmed) {
        return start(true, confirmed);
    }

    private RecordingStatus start(boolean automatic, TelemetrySourceFactory confirmed) {
        if (closing || worker != null) throw new IllegalStateException("Recorder is busy or shutting down");
        if (!supported()) throw new UnsupportedOperationException("Simulator capture requires Windows x64");
        activeSimulator = confirmed == null ? null : confirmed.simulator();
        analysisGeneration++;
        UUID id = UUID.randomUUID();
        completion = Completion.STOPPED;
        stopRequested = false;
        requestedStopReason = TerminationReason.MANUAL_STOP;
        status = new RecordingStatus(STARTING, id.toString(), 0, 0, 0, 0, 0,
                "Opening simulator mapping and timer", null, CaptureDiagnostics.empty());
        Instant requestedAt = Instant.now();
        var namingLabels = labels.current();
        worker = Thread.ofPlatform().name("telemetry-collector").unstarted(() -> capture(id, automatic, confirmed, requestedAt, namingLabels));
        try { worker.start(); }
        catch (RuntimeException | Error failure) {
            worker = null;
            activeSimulator = null;
            throw failure;
        }
        return status;
    }

    synchronized RecordingStatus finish(UUID expectedId) {
        if (worker == null) throw new IllegalStateException("No recording is active");
        if (!expectedId.toString().equals(status.recordingId()) || status.state() == STOPPING) {
            throw new IllegalStateException("Recording changed or is already stopping");
        }
        return stop();
    }

    public synchronized RecordingStatus stop() {
        if (worker == null) return status;
        requestedStopReason = closing ? TerminationReason.APPLICATION_SHUTDOWN : TerminationReason.MANUAL_STOP;
        stopRequested = true;
        status = new RecordingStatus(STOPPING, status.recordingId(), status.samples(),
                status.estimatedGaps(), status.discontinuities(), status.unstableReads(),
                status.elapsedSeconds(), "Stopping", status.latest(), status.diagnostics());
        // Wakes Java park; native waits use a finite one-shot timer and bounded timeout.
        LockSupport.unpark(worker);
        return status;
    }

    private synchronized void publish(RecordingStatus next) {
        if (!stopRequested) status = next;
    }

    private record Acquisition(Simulator simulator, TelemetrySource source) { }

    private Acquisition acquire(TelemetrySourceFactory confirmed) throws IOException {
        if (confirmed != null) return new Acquisition(confirmed.simulator(), confirmed.open());
        // Manual debug start has no idle handoff. Try a LIVE EVO session before Rally.
        TelemetryUnavailableException absent = null;
        for (var factory : factories) {
            try {
                return new Acquisition(factory.simulator(), factory.open());
            } catch (TelemetryUnavailableException unavailable) {
                absent = unavailable;
            }
        }
        if (absent != null) throw absent;
        throw new TelemetryUnavailableException("No supported simulator is available");
    }

    private void capture(UUID id, boolean automatic, TelemetrySourceFactory confirmed, Instant requestedAt, RecordingLabelsService.Labels namingLabels) {
        var run = new CaptureRun(settings, automatic);
        AsyncCsvWriter output = null;
        Instant startedAt = null;
        RecordingStatus.State result = COMPLETED;
        Completion outcome = Completion.STOPPED;
        String message = "Recording stopped";
        try {
            Acquisition acquired;
            try {
                acquired = acquire(confirmed);
                activeSimulator = acquired.simulator();
            } catch (TelemetryUnavailableException unavailable) {
                if (!automatic) throw unavailable;
                outcome = Completion.SOURCE_UNAVAILABLE;
                message = "Simulator became unavailable during automatic start; waiting for the next session";
                return;
            }
            try (TelemetrySource source = acquired.source(); var timer = timerFactory.open()) {
                run.timer(timer);
                if (!stopRequested) {
                    var metadata = metadata(source).withOverrides(namingLabels.track(), namingLabels.car());
                    if (!namingLabels.nickname().isEmpty()) metadata = metadata.withNickname(namingLabels.nickname());
                    var format = switch (acquired.simulator()) {
                        case RALLY -> RecordingCsvFormat.RALLY;
                        case EVO -> RecordingCsvFormat.EVO_STEERING;
                    };
                    output = AsyncCsvWriter.open(store, id, settings.queueCapacity(), requestedAt, metadata, format);
                    ProbeRecorder.Session probe = null;
                    try (var writer = output) {
                        if (acquired.simulator() == Simulator.RALLY) probe = probes.open(id);
                        else probes.skipUnsupported(id);
                        startedAt = Instant.now();
                        long start = System.nanoTime();
                        run.begin(start);
                        if (probe != null) probe.begin(start, startedAt);
                        long lastPublish = start;
                        long suspendedAt = -1;
                        var suspension = new EvoSuspensionPolicy();
                        try {
                            publish(run.snapshot(RECORDING, id, "Recording", writer, start));
                            while (!stopRequested) {
                                writer.checkFailure();
                                long now = System.nanoTime();
                                if (run.elapsed(now) >= MAX_NANOS) {
                                    message = "One-hour limit reached";
                                    outcome = Completion.TIME_LIMIT;
                                    break;
                                }
                                var sessionState = source.sessionState();
                                if (sessionState.isSuspended()) {
                                    if (suspendedAt < 0) suspendedAt = now;
                                    if (suspension.observe(sessionState, now)) {
                                        log.info("Capture {} entered EVO {}: keeping one CSV; menu limit 120 s, pause limit 30 min",
                                                id, sessionState);
                                    }
                                    if (suspension.expired(now)) {
                                        message = suspension.expiryMessage();
                                        log.info("Capture {}: {}", id, message);
                                        outcome = Completion.SESSION_ENDED;
                                        break;
                                    }
                                    // Pauses and menus do not have to publish physics. Never apply
                                    // the LIVE 5-second packet watchdog or write synthetic samples here.
                                    if (now - lastPublish >= 250_000_000L) {
                                        publish(run.snapshot(RECORDING, id,
                                                sessionState == TelemetrySource.SessionState.MENU
                                                    ? "EVO main menu: the recording is held briefly; use Finish recording to close it"
                                                    : "EVO paused: same recording, waiting for LIVE",
                                                writer, now));
                                        lastPublish = now;
                                    }
                                    LockSupport.parkNanos(EVO_MENU_POLL_NANOS);
                                    continue;
                                }
                                suspension.observe(sessionState, now);
                                if (sessionState == TelemetrySource.SessionState.INACTIVE) {
                                    message = "Simulator session is no longer live";
                                    outcome = Completion.SESSION_ENDED;
                                    break;
                                }
                                if (suspendedAt >= 0) {
                                    // The recording clock intentionally includes the real menu gap.
                                    // A hard segment break prevents treating a teleport as a road edge.
                                    run.resume(now);
                                    suspendedAt = -1;
                                    log.info("Capture {} resumed EVO telemetry after menu/pause", id);
                                }
                                if (run.sinceUpdate(now) >= STALE_NANOS) {
                                    message = "No new simulator packets for 5 seconds";
                                    outcome = Completion.STALE_SOURCE;
                                    if (run.captured() == 0) {
                                        result = FAILED;
                                        outcome = Completion.FAILED;
                                    }
                                    break;
                                }
                                long readStart = System.nanoTime();
                                TelemetryFrame frame = source.read();
                                now = System.nanoTime();
                                run.reads.add(now - readStart);
                                // The graphics page can transition to a menu during the physics read.
                                // Discard any such frame; the next poll handles menu or pause.
                                var afterRead = source.sessionState();
                                if (afterRead.isSuspended()) continue;
                                if (afterRead == TelemetrySource.SessionState.INACTIVE) {
                                    message = "Simulator session is no longer live";
                                    outcome = Completion.SESSION_ENDED;
                                    break;
                                }
                                if (run.accept(frame, now)) {
                                    writer.offer(run.sampleTime(now), frame);
                                    if (sessionState == TelemetrySource.SessionState.UNKNOWN && run.sessionEnded(frame, now)) {
                                        message = "Session ended (experimental all-zero-frame heuristic)";
                                        outcome = Completion.SESSION_ENDED;
                                        break;
                                    }
                                }
                                // Graphics may keep changing while the physics packet is frozen.
                                // A missing/inconsistent prefix has no reliable reference packet ID.
                                if (probe != null) probe.sample(run.sampleTime(now), frame == null ? null : frame.packetId());
                                if (now - lastPublish >= 50_000_000L) {
                                    publish(run.snapshot(RECORDING, id, "Recording", writer, now));
                                    lastPublish = now;
                                }
                                if (!stopRequested) {
                                    long beforeWait = System.nanoTime();
                                    timer.awaitNextPoll();
                                    run.waits.add(System.nanoTime() - beforeWait);
                                }
                            }
                        } finally {
                            long now = System.nanoTime();
                            run.end(now);
                            synchronized (this) {
                                status = run.snapshot(STOPPING, id, "Draining CSV queue", writer, now);
                            }
                            if (probe != null) probe.finishCapture();
                        }
                    } finally {
                        // Flush/close the primary CSV before waiting for optional diagnostic output.
                        if (probe != null) probe.close();
                    }
                }
            }
        } catch (IOException | RuntimeException | LinkageError failure) {
            result = FAILED;
            outcome = Completion.FAILED;
            message = failure.getMessage() == null ? failure.getClass().getSimpleName() : failure.getMessage();
            log.warn("Recording {} failed", id, failure);
        } catch (Error failure) {
            result = FAILED;
            outcome = Completion.FAILED;
            message = failure.toString();
            throw failure;
        } finally {
            // All CSV/native resources have closed before this block. Keep the session active
            // until its final sidecar is published, so exports cannot observe unfinished metadata.
            boolean hasCsv = output != null || store.exists(id);
            RecordingStatus finalStatus = run.snapshot(result, hasCsv ? id : null, message, output, System.nanoTime());
            try {
                if (hasCsv) {
                    synchronized (this) {
                        status = run.snapshot(STOPPING, id, "Saving session diagnostics", output, System.nanoTime());
                    }
                    try {
                        var diagnostics = new SessionDiagnostics(2, id.toString(), automatic
                                ? SessionDiagnostics.Trigger.AUTOMATIC : SessionDiagnostics.Trigger.MANUAL,
                                requestedAt, startedAt, Instant.now(), terminationReason(outcome), settings,
                                finalStatus, store.descriptor(id));
                        store.saveDiagnostics(id, diagnostics);
                    } catch (IOException | RuntimeException | LinkageError failure) {
                        outcome = Completion.FAILED;
                        String detail = failure.getMessage() == null ? failure.getClass().getSimpleName() : failure.getMessage();
                        finalStatus = run.snapshot(FAILED, id,
                                message + "; could not save session diagnostics: " + detail, output, System.nanoTime());
                        log.warn("Cannot save diagnostics for recording {}", id, failure);
                    } catch (Error failure) {
                        outcome = Completion.FAILED;
                        finalStatus = run.snapshot(FAILED, id,
                                message + "; could not save session diagnostics: " + failure, output, System.nanoTime());
                        throw failure;
                    }
                }
            } finally {
                synchronized (this) {
                    status = finalStatus;
                    completion = outcome;
                    activeSimulator = null;
                    worker = null;
                }
            }
            log.info("Recording {} finished: {}", id, finalStatus);
        }
    }

    private SessionMetadata metadata(TelemetrySource source) {
        try {
            var value = source.metadata();
            return value == null ? SessionMetadata.unknown() : value;
        } catch (RuntimeException | LinkageError failure) {
            log.debug("Optional session labels unavailable: {}", failure.toString());
            return SessionMetadata.unknown();
        }
    }

    private TerminationReason terminationReason(Completion outcome) {
        return switch (outcome) {
            case STOPPED -> requestedStopReason;
            case SESSION_ENDED -> TerminationReason.SESSION_ENDED;
            case STALE_SOURCE -> TerminationReason.STALE_SOURCE;
            case SOURCE_UNAVAILABLE -> TerminationReason.SOURCE_UNAVAILABLE;
            case TIME_LIMIT -> TerminationReason.TIME_LIMIT;
            case FAILED -> TerminationReason.CAPTURE_FAILED;
        };
    }

    @PreDestroy
    public void shutdown() {
        Thread running;
        synchronized (this) {
            closing = true;
            analysisGeneration++;
            stop();
            running = worker;
        }
        if (running != null) {
            try { running.join(5000); }
            catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); }
        }
    }
}
