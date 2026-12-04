package io.github.falconts50.racelogger.application;

import io.github.falconts50.racelogger.configuration.AutoRecordingSettings;
import io.github.falconts50.racelogger.domain.TelemetrySource;
import io.github.falconts50.racelogger.domain.TelemetrySourceFactory;
import io.github.falconts50.racelogger.domain.TelemetryUnavailableException;
import jakarta.annotation.PreDestroy;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.time.Duration;
import java.util.concurrent.locks.LockSupport;

import static io.github.falconts50.racelogger.application.AutoRecordingStatus.State.*;

/** Idle probing never hands a confined mapping to the recording thread. */
@Service
@Slf4j
@RequiredArgsConstructor
public final class AutoRecordingService {
    private static final long RETRY_NANOS = Duration.ofSeconds(1).toNanos();
    private static final long STALE_PROBE_NANOS = Duration.ofSeconds(2).toNanos();
    private final RecordingService recordings;
    private final TelemetrySourceFactory factory;
    private final AutoRecordingSettings settings;
    private AutoRecordingStatus status = new AutoRecordingStatus(false, DISABLED, "Automatic recording is disabled");
    private volatile boolean closing;
    private boolean enabled;
    private long generation;
    private Thread worker;
    private RecordingStatus handledCompletion;

    @EventListener(ApplicationReadyEvent.class)
    public synchronized void ready() {
        if (worker != null || closing) return;
        if (!recordings.supported()) {
            status = new AutoRecordingStatus(false, UNSUPPORTED, "Automatic recording requires Windows x64");
            return;
        }
        setEnabled(settings.enabled());
        worker = Thread.ofPlatform().daemon().name("acr-session-monitor").unstarted(this::monitor);
        worker.start();
    }

    public synchronized AutoRecordingStatus status() {
        return enabled && recordings.busy()
                ? new AutoRecordingStatus(true, RECORDING, "Automatic recording is enabled; waiting for this recording to finish")
                : status;
    }

    public synchronized AutoRecordingStatus setEnabled(boolean requested) {
        if (closing) throw new IllegalStateException("Recorder is shutting down");
        if (requested && !recordings.supported()) {
            throw new UnsupportedOperationException(factory.simulatorName() + " capture requires Windows x64");
        }
        if (requested && enabled) return status();
        // Enabling after a terminal result is an explicit retry. Enabling during a run
        // still observes that run's eventual failure/limit before starting another one.
        if (requested && !recordings.busy()) handledCompletion = recordings.status();
        enabled = requested;
        generation++;
        status = requested
                ? new AutoRecordingStatus(true, WAITING_FOR_GAME, "Waiting for " + factory.simulatorName())
                : new AutoRecordingStatus(false, DISABLED, "Automatic recording is disabled; an active recording continues");
        LockSupport.unpark(worker);
        return status();
    }

    public synchronized RecordingStatus startManually() {
        var started = recordings.start();
        pause("Manual recording; enable automatic recording to resume session detection");
        return started;
    }

    public synchronized RecordingStatus stopManually() {
        pause("Automatic recording paused by Stop; enable it to resume session detection");
        return recordings.stop();
    }

    private void pause(String message) {
        enabled = false;
        generation++;
        status = new AutoRecordingStatus(false, PAUSED, message);
        LockSupport.unpark(worker);
    }

    private synchronized long probeGeneration() {
        if (closing || !enabled || recordings.busy()) return -1;
        var finished = recordings.status();
        if (finished != handledCompletion && (finished.state() == RecordingStatus.State.COMPLETED
                || finished.state() == RecordingStatus.State.FAILED)) {
            handledCompletion = finished;
            if (!recordings.mayAutomaticallyRestart()) {
                pause("Automatic recording paused: " + finished.message() + ". Enable it to retry.");
                return -1;
            }
        }
        return generation;
    }

    private synchronized boolean eligible(long token) {
        return !closing && enabled && generation == token && !recordings.busy();
    }

    private synchronized void publish(long token, AutoRecordingStatus.State state, String message) {
        if (eligible(token)) status = new AutoRecordingStatus(true, state, message);
    }

    private void monitor() {
        while (!closing) {
            long token = probeGeneration();
            if (token < 0) {
                waitForPoll();
                continue;
            }
            try {
                if (probe(token)) startDetected(token);
            } catch (TelemetryUnavailableException unavailable) {
                publish(token, WAITING_FOR_GAME, "Waiting for simulator telemetry: " + unavailable.getMessage());
                // Mapping absence is normal before the game starts; do not create a failed CSV.
                if (!closing) LockSupport.parkNanos(RETRY_NANOS);
            } catch (IOException | RuntimeException | LinkageError failure) {
                synchronized (this) {
                    if (generation == token && enabled) pause("Automatic recording paused: " + failure.getMessage());
                }
                log.warn("Automatic session detection failed", failure);
            }
        }
    }

    private boolean probe(long token) throws IOException {
        var detector = new SessionStartDetector(Duration.ofMillis(settings.startDelayMillis()).toNanos());
        try (TelemetrySource source = factory.open()) {
            publish(token, WAITING_FOR_SESSION, "Waiting for an active session");
            boolean hasPacket = false;
            int lastPacket = 0;
            long lastChange = System.nanoTime();
            while (eligible(token)) {
                var frame = source.read();
                if (source.sessionState() == TelemetrySource.SessionState.INACTIVE) break;
                long now = System.nanoTime();
                if (frame != null && (!hasPacket || frame.packetId() != lastPacket)) {
                    hasPacket = true;
                    lastPacket = frame.packetId();
                    lastChange = now;
                }
                if (detector.observe(frame, now)) return true;
                publish(token, detector.detecting() ? DETECTING : WAITING_FOR_SESSION,
                        detector.detecting() ? "Confirming active simulator telemetry" : "Waiting for an active session");
                if (now - lastChange >= STALE_PROBE_NANOS) break;
                waitForPoll();
            }
        }
        // Release stale mappings so a restarted game can create a new shared-memory object.
        return false;
    }

    private void startDetected(long token) {
        synchronized (this) {
            if (!eligible(token)) return;
            // Probe has already closed. Serialize the final handoff with manual start/stop/disable.
            recordings.startAutomatically();
        }
    }

    private void waitForPoll() {
        LockSupport.parkNanos(Duration.ofMillis(settings.pollIntervalMillis()).toNanos());
    }

    @PreDestroy
    public void shutdown() {
        Thread running;
        synchronized (this) {
            closing = true;
            enabled = false;
            generation++;
            running = worker;
            LockSupport.unpark(running);
        }
        if (running != null) {
            try { running.join(2500); }
            catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); }
        }
    }
}
