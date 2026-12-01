package io.github.falconts50.racelogger.application;

import io.github.falconts50.racelogger.domain.TelemetryFrame;
import io.github.falconts50.racelogger.domain.TelemetrySource;
import io.github.falconts50.racelogger.domain.TelemetrySourceFactory;
import io.github.falconts50.racelogger.infrastructure.persistence.CsvRecordingStore;
import jakarta.annotation.PreDestroy;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.locks.LockSupport;

import static io.github.falconts50.racelogger.application.RecordingStatus.State.*;

@Service
public final class RecordingService {
    private static final long STALE_NANOS = Duration.ofSeconds(5).toNanos();
    private static final long MAX_NANOS = Duration.ofHours(1).toNanos();
    private final TelemetrySourceFactory factory;
    private final CsvRecordingStore store;
    private volatile RecordingStatus status = RecordingStatus.idle();
    private volatile boolean stopRequested;
    private Thread worker;
    private boolean closing;

    public RecordingService(TelemetrySourceFactory factory, CsvRecordingStore store) {
        this.factory = factory;
        this.store = store;
    }

    public boolean supported() { return factory.supported(); }
    public RecordingStatus status() { return status; }
    public synchronized boolean active(UUID id) {
        return worker != null && id.toString().equals(status.recordingId());
    }

    public synchronized RecordingStatus start() {
        if (closing || worker != null) throw new IllegalStateException("Recorder is busy or shutting down");
        if (!supported()) throw new UnsupportedOperationException("AC Rally capture requires Windows x64");
        UUID id = UUID.randomUUID();
        stopRequested = false;
        status = new RecordingStatus(STARTING, id.toString(), 0, 0, 0, 0, 0, "Opening simulator mapping", null);
        worker = Thread.ofPlatform().name("acr-collector").unstarted(() -> capture(id));
        worker.start();
        return status;
    }

    public synchronized RecordingStatus stop() {
        if (worker == null) return status;
        stopRequested = true;
        status = new RecordingStatus(STOPPING, status.recordingId(), status.samples(),
                status.estimatedGaps(), status.discontinuities(), status.unstableReads(),
                status.elapsedSeconds(), "Stopping", status.latest());
        LockSupport.unpark(worker);
        return status;
    }

    private synchronized void publish(RecordingStatus next) {
        if (!stopRequested) status = next;
    }

    private void capture(UUID id) {
        long start = System.nanoTime(), lastUpdate = start, samples = 0, gaps = 0, resets = 0, unstable = 0;
        TelemetryFrame latest = null;
        RecordingStatus.State result = COMPLETED;
        String message = "Recording stopped";
        boolean created = false;
        try (TelemetrySource source = factory.open()) {
            if (!stopRequested) {
                try (var writer = store.create(id)) {
                    created = true;
                    start = System.nanoTime();
                    lastUpdate = start;
                    publish(new RecordingStatus(RECORDING, id.toString(), 0, 0, 0, 0, 0, "Recording", null));
                    long lastPublish = start;
                    while (!stopRequested) {
                        long now = System.nanoTime();
                        if (now - start >= MAX_NANOS) { message = "One-hour limit reached"; break; }
                        if (now - lastUpdate >= STALE_NANOS) {
                            message = "No new simulator packets for 5 seconds";
                            if (samples == 0) result = FAILED;
                            break;
                        }
                        TelemetryFrame frame = source.read();
                        if (frame == null) {
                            unstable++;
                        } else if (latest == null || latest.packetId() != frame.packetId()) {
                            if (latest != null) {
                                long delta = Integer.toUnsignedLong(frame.packetId() - latest.packetId());
                                if (delta > 10_000) resets++; else gaps += delta - 1;
                            }
                            store.write(writer, now - start, frame);
                            latest = frame;
                            samples++;
                            lastUpdate = now;
                        }
                        if (now - lastPublish >= 50_000_000L) {
                            publish(new RecordingStatus(RECORDING, id.toString(), samples, gaps, resets,
                                    unstable, (now - start) / 1e9, "Recording", latest));
                            lastPublish = now;
                        }
                        LockSupport.parkNanos(500_000);
                    }
                }
            }
        } catch (IOException | RuntimeException | LinkageError failure) {
            result = FAILED;
            message = failure.getMessage() == null ? failure.getClass().getSimpleName() : failure.getMessage();
        } finally {
            synchronized (this) {
                status = new RecordingStatus(result, created ? id.toString() : null, samples, gaps, resets,
                        unstable, (System.nanoTime() - start) / 1e9, message, latest);
                worker = null;
            }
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
