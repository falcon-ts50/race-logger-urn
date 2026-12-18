package io.github.falconts50.racelogger.application;

import io.github.falconts50.racelogger.application.diagnostics.CaptureDiagnostics;
import io.github.falconts50.racelogger.application.diagnostics.TimingAccumulator;
import io.github.falconts50.racelogger.application.diagnostics.TimingSummary;
import io.github.falconts50.racelogger.application.timing.PollingTimer;
import io.github.falconts50.racelogger.configuration.CaptureSettings;
import io.github.falconts50.racelogger.domain.TelemetryFrame;
import io.github.falconts50.racelogger.infrastructure.persistence.AsyncCsvWriter;

import java.util.UUID;

/** Mutable per-recording metrics owned only by the collector. */
final class CaptureRun {
    private final CaptureSettings settings;
    final TimingAccumulator waits = new TimingAccumulator();
    final TimingAccumulator reads = new TimingAccumulator();
    private final TimingAccumulator intervals = new TimingAccumulator();
    private final SessionEndDetector sessionEnd;
    private String timerMode = "NOT_STARTED";
    private long requestedWaitNanos;
    private long startedAt, endedAt, lastUpdate;
    private boolean started, ended;
    private long captured, gaps, discontinuities, unstable;
    private TelemetryFrame latest;
    // A warning threshold, independent of the Rally session end heuristic.
    private static final long ZERO_WARNING_NANOS = 500_000_000L;
    private static final long MAX_ZERO_INTERVAL_NANOS = 100_000_000L;
    private long zeroFrames, zeroStart, longestStart, longestDuration;
    private int sustainedRuns;
    private boolean zeroActive, alreadyCounted, observedEvo;

    CaptureRun(CaptureSettings settings) {
        this(settings, false);
    }

    CaptureRun(CaptureSettings settings, boolean confirmedActivity) {
        this.settings = settings;
        this.sessionEnd = new SessionEndDetector(settings.zeroFrameTimeoutSeconds() * 1_000_000_000L,
                settings.resumeConfirmationMillis() * 1_000_000L, confirmedActivity);
    }

    void timer(PollingTimer timer) {
        timerMode = timer.mode();
        requestedWaitNanos = timer.requestedNanos();
    }

    void begin(long now) {
        started = true;
        startedAt = lastUpdate = now;
    }

    /** A menu-to-LIVE transition is a hard boundary even when packet IDs remain monotonic. */
    void resume(long now) {
        discontinuities++;
        latest = null;
        lastUpdate = now; // Fresh 5-second watchdog after a menu pause.
    }

    void end(long now) { ended = true; endedAt = now; }
    long elapsed(long now) { return started ? (ended ? endedAt : now) - startedAt : 0; }
    long sinceUpdate(long now) { return now - lastUpdate; }
    long captured() { return captured; }
    long sampleTime(long now) { return now - startedAt; }

    /** Returns true only for a newly observed, consistent packet. */
    boolean accept(TelemetryFrame frame, long now) {
        if (frame == null) {
            unstable++;
            return false;
        }
        if (latest != null) {
            if (latest.packetId() == frame.packetId()) return false;
            long delta = Integer.toUnsignedLong(frame.packetId() - latest.packetId());
            if (delta > 10_000) discontinuities++;
            else gaps += delta - 1;
            intervals.add(now - lastUpdate);
        }
        observePhysics(frame, now);
        latest = frame;
        captured++;
        lastUpdate = now;
        return true;
    }

    private void observePhysics(TelemetryFrame frame, long now) {
        var evo = frame.evoDiagnostics();
        if (evo == null || evo.status() != 2) {
            zeroActive = false;
            return;
        }
        observedEvo = true;
        if (!SessionEndDetector.allZero(frame)) {
            zeroActive = false;
            return;
        }
        zeroFrames++;
        // Duplicate packets never get here. A pause, packet gap or stall breaks continuity.
        if (!zeroActive || latest == null || frame.packetId() - latest.packetId() != 1
                || now - lastUpdate > MAX_ZERO_INTERVAL_NANOS) {
            zeroStart = sampleTime(now);
            zeroActive = true;
            alreadyCounted = false;
        }
        long duration = sampleTime(now) - zeroStart;
        if (duration >= ZERO_WARNING_NANOS && !alreadyCounted) {
            sustainedRuns++;
            alreadyCounted = true;
        }
        if (zeroFrames == 1 || duration > longestDuration) {
            longestDuration = duration;
            longestStart = zeroStart;
        }
    }

    boolean sessionEnded(TelemetryFrame frame, long now) { return sessionEnd.ended(frame, now); }

    RecordingStatus snapshot(RecordingStatus.State state, UUID id, String message,
                             AsyncCsvWriter writer, long now) {
        var progress = writer == null ? new AsyncCsvWriter.Progress(0, TimingSummary.empty()) : writer.progress();
        return new RecordingStatus(state, id == null ? null : id.toString(), progress.written(),
                gaps, discontinuities, unstable, elapsed(now) / 1e9, message, latest,
                new CaptureDiagnostics(timerMode, requestedWaitNanos, captured,
                        writer == null ? 0 : writer.drops(), settings.queueCapacity(),
                        writer == null ? 0 : writer.highWater(), waits.snapshot(), reads.snapshot(),
                        intervals.snapshot(), progress.timing(), observedEvo
                                ? new CaptureDiagnostics.ZeroPhysics(zeroFrames, sustainedRuns, longestStart, longestDuration)
                                : null));
    }
}
