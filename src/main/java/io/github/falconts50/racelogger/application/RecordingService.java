package io.github.falconts50.racelogger.application;

import io.github.falconts50.racelogger.application.diagnostics.CaptureDiagnostics;
import io.github.falconts50.racelogger.application.timing.PollingTimerFactory;
import io.github.falconts50.racelogger.configuration.CaptureSettings;
import io.github.falconts50.racelogger.domain.TelemetryFrame;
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
import java.util.UUID;
import java.util.concurrent.locks.LockSupport;

import static io.github.falconts50.racelogger.application.RecordingStatus.State.*;

@Slf4j
@Service
@RequiredArgsConstructor
public final class RecordingService {
    private static final long STALE_NANOS = Duration.ofSeconds(5).toNanos();
    private static final long MAX_NANOS = Duration.ofHours(1).toNanos();
    private final TelemetrySourceFactory factory;
    private final CsvRecordingStore store;
    private final PollingTimerFactory timerFactory;
    private final CaptureSettings settings;
    private volatile RecordingStatus status = RecordingStatus.idle();
    private volatile boolean stopRequested;
    private Thread worker;
    private boolean closing;
    private Completion completion = Completion.STOPPED;

    private enum Completion { STOPPED, SESSION_ENDED, STALE_SOURCE, SOURCE_UNAVAILABLE, TIME_LIMIT, FAILED }

    public boolean supported() { return factory.supported(); }
    public RecordingStatus status() { return status; }
    synchronized boolean busy() { return worker != null; }
    synchronized boolean mayAutomaticallyRestart() {
        return worker == null && (completion == Completion.SESSION_ENDED || completion == Completion.STALE_SOURCE
                || completion == Completion.SOURCE_UNAVAILABLE);
    }
    public synchronized boolean active(UUID id) {
        return worker != null && id.toString().equals(status.recordingId());
    }

    public synchronized RecordingStatus start() {
        return start(false);
    }

    synchronized RecordingStatus startAutomatically() {
        return start(true);
    }

    private RecordingStatus start(boolean automatic) {
        if (closing || worker != null) throw new IllegalStateException("Recorder is busy or shutting down");
        if (!supported()) throw new UnsupportedOperationException("AC Rally capture requires Windows x64");
        UUID id = UUID.randomUUID();
        completion = Completion.STOPPED;
        stopRequested = false;
        status = new RecordingStatus(STARTING, id.toString(), 0, 0, 0, 0, 0,
                "Opening simulator mapping and timer", null, CaptureDiagnostics.empty());
        worker = Thread.ofPlatform().name("acr-collector").unstarted(() -> capture(id, automatic));
        try { worker.start(); }
        catch (RuntimeException | Error failure) {
            worker = null;
            throw failure;
        }
        return status;
    }

    public synchronized RecordingStatus stop() {
        if (worker == null) return status;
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

    private void capture(UUID id, boolean automatic) {
        var run = new CaptureRun(settings, automatic);
        AsyncCsvWriter output = null;
        RecordingStatus.State result = COMPLETED;
        Completion outcome = Completion.STOPPED;
        String message = "Recording stopped";
        try {
            TelemetrySource acquired;
            try {
                acquired = factory.open();
            } catch (TelemetryUnavailableException unavailable) {
                if (!automatic) throw unavailable;
                outcome = Completion.SOURCE_UNAVAILABLE;
                message = "Simulator became unavailable during automatic start; waiting for the next session";
                return;
            }
            try (TelemetrySource source = acquired; var timer = timerFactory.open()) {
                run.timer(timer);
                if (!stopRequested) {
                    output = AsyncCsvWriter.open(store, id, settings.queueCapacity());
                    try (var writer = output) {
                        long start = System.nanoTime();
                        run.begin(start);
                        long lastPublish = start;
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
                                if (run.accept(frame, now)) {
                                    writer.offer(run.sampleTime(now), frame);
                                    if (run.sessionEnded(frame, now)) {
                                        message = "Session ended (experimental all-zero-frame heuristic)";
                                        outcome = Completion.SESSION_ENDED;
                                        break;
                                    }
                                }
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
                        }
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
            RecordingStatus finalStatus = run.snapshot(result, output == null ? null : id, message, output, System.nanoTime());
            synchronized (this) {
                status = finalStatus;
                completion = outcome;
                worker = null;
            }
            log.info("Recording {} finished: {}", id, finalStatus);
        }
    }

    @PreDestroy
    public void shutdown() {
        Thread running;
        synchronized (this) {
            closing = true;
            stop();
            running = worker;
        }
        if (running != null) {
            try { running.join(5000); }
            catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); }
        }
    }
}
