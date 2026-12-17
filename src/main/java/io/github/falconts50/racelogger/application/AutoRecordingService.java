package io.github.falconts50.racelogger.application;

import io.github.falconts50.racelogger.configuration.AutoRecordingSettings;
import io.github.falconts50.racelogger.domain.TelemetrySourceFactory;
import jakarta.annotation.PreDestroy;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.locks.LockSupport;

import static io.github.falconts50.racelogger.application.AutoRecordingStatus.State.*;

/** Idle probing never hands a confined mapping to the recording thread. */
@Service
@Slf4j
@RequiredArgsConstructor
public final class AutoRecordingService {
    private final RecordingService recordings;
    private final List<TelemetrySourceFactory> factories;
    private TelemetrySourceFactory detected;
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
        worker = Thread.ofPlatform().daemon().name("simulator-session-monitor").unstarted(this::monitor);
        worker.start();
    }

    public synchronized String simulatorName() {
        var active = recordings.activeSimulator();
        if (active != null) return active.displayName();
        return enabled && detected != null ? detected.simulator().displayName() : "";
    }

    public synchronized AutoRecordingStatus status() {
        return enabled && recordings.busy()
                ? new AutoRecordingStatus(true, RECORDING, "Automatic recording is enabled; waiting for this recording to finish")
                : status;
    }

    public synchronized AutoRecordingStatus setEnabled(boolean requested) {
        if (closing) throw new IllegalStateException("Recorder is shutting down");
        if (requested && !recordings.supported()) {
            throw new UnsupportedOperationException("Simulator capture requires Windows x64");
        }
        if (requested && enabled) return status();
        if (requested && recordings.status().state() == RecordingStatus.State.STOPPING) {
            throw new IllegalStateException("Wait for the recording to finish before enabling automatic recording");
        }
        // Enabling after a terminal result is an explicit retry. Enabling during a run
        // still observes that run's eventual failure/limit before starting another one.
        if (requested && !recordings.busy()) handledCompletion = recordings.status();
        enabled = requested;
        detected = null;
        generation++;
        status = requested
                ? new AutoRecordingStatus(true, WAITING_FOR_GAME, "Waiting for simulator telemetry")
                : new AutoRecordingStatus(false, DISABLED, "Automatic recording is disabled; an active recording continues");
        LockSupport.unpark(worker);
        return status();
    }

    public synchronized RecordingStatus startManually() {
        var started = recordings.start();
        pause("Manual recording; enable automatic recording to resume session detection");
        return started;
    }

    public synchronized RecordingStatus finishCurrent(UUID expectedId) {
        // The monitor cannot start a probe or capture while we hold this lock.
        // A stale request must fail before changing the detector's generation.
        var stopping = recordings.finish(expectedId);
        pause("Automatic recording paused by Finish. Enable it after the recording closes.");
        return stopping;
    }

    public synchronized RecordingStatus stopManually() {
        pause("Automatic recording paused by Stop; enable it to resume session detection");
        return recordings.stop();
    }

    private void pause(String message) {
        enabled = false;
        detected = null;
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

    private synchronized void publish(long token, IdleSimulatorProbe.Activity activity, TelemetrySourceFactory simulator) {
        if (!eligible(token)) return;
        detected = simulator;
        status = switch (activity) {
            case ABSENT -> new AutoRecordingStatus(true, WAITING_FOR_GAME, "Waiting for simulator telemetry");
            case IDLE -> new AutoRecordingStatus(true, WAITING_FOR_SESSION, "Waiting for an active session");
            case DETECTING, CONFIRMED -> new AutoRecordingStatus(true, DETECTING, "Confirming active simulator telemetry");
        };
    }

    private void monitor() {
        while (!closing) {
            long token = probeGeneration();
            if (token < 0) {
                waitForPoll();
                continue;
            }
            try {
                var confirmed = probe(token);
                if (confirmed != null) startDetected(token, confirmed);
            } catch (IOException | RuntimeException | LinkageError failure) {
                synchronized (this) {
                    if (generation == token && enabled) pause("Automatic recording paused: " + failure.getMessage());
                }
                log.warn("Automatic session detection failed", failure);
            }
        }
    }

    private TelemetrySourceFactory probe(long token) throws IOException {
        long delay = Duration.ofMillis(settings.startDelayMillis()).toNanos();
        var probes = factories.stream().map(factory -> new IdleSimulatorProbe(factory, delay)).toList();
        try {
            while (eligible(token)) {
                long now = System.nanoTime();
                var best = IdleSimulatorProbe.Activity.ABSENT;
                TelemetrySourceFactory candidate = null;
                for (var probe : probes) {
                    var activity = probe.poll(now);
                    if (activity.compareTo(best) > 0) {
                        best = activity;
                        candidate = probe.factory;
                    }
                }
                publish(token, best, candidate);
                if (best == IdleSimulatorProbe.Activity.CONFIRMED) return candidate;
                waitForPoll();
            }
            return null;
        } finally {
            IOException failure = null;
            for (var probe : probes) {
                try { probe.close(); }
                catch (IOException e) {
                    if (failure == null) failure = e;
                    else failure.addSuppressed(e);
                }
            }
            if (failure != null) throw failure;
        }
    }

    private synchronized void startDetected(long token, TelemetrySourceFactory confirmed) {
        if (!eligible(token)) return;
        // All idle sources have closed. Only the chosen factory crosses the thread boundary.
        recordings.startAutomatically(confirmed);
        detected = null;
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
