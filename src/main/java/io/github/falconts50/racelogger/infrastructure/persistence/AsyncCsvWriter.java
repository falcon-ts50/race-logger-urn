package io.github.falconts50.racelogger.infrastructure.persistence;

import io.github.falconts50.racelogger.application.diagnostics.TimingAccumulator;
import io.github.falconts50.racelogger.application.diagnostics.TimingSummary;
import io.github.falconts50.racelogger.domain.TelemetryFrame;
import io.github.falconts50.racelogger.domain.SessionMetadata;

import java.io.BufferedWriter;
import java.io.IOException;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.locks.LockSupport;

/**
 * One producer (collector), one consumer (writer platform thread).
 * Drop newest when full, never block the collector. Closing drains queued frames and flushes CSV.
 */
public final class AsyncCsvWriter implements AutoCloseable {
    private record Sample(long elapsedNanos, TelemetryFrame frame) { }
    public record Progress(long written, TimingSummary timing) { }

    private final RecordingCsvFormat format;
    private final BufferedWriter output;
    private final SpscRingBuffer<Sample> queue;
    private final Thread worker;
    private volatile boolean finished;
    private volatile Throwable failure;
    private volatile Progress progress = new Progress(0, TimingSummary.empty());
    private long drops;
    private int highWater;

    private AsyncCsvWriter(RecordingCsvFormat format, BufferedWriter output, int capacity) {
        this.format = format;
        this.output = output;
        this.queue = new SpscRingBuffer<>(capacity);
        this.worker = Thread.ofPlatform().name("acr-csv-writer").unstarted(this::consume);
    }

    public static AsyncCsvWriter open(CsvRecordingStore store, UUID id, int capacity) throws IOException {
        BufferedWriter output = store.create(id);
        return start(RecordingCsvFormat.RALLY, output, capacity);
    }

    public static AsyncCsvWriter open(CsvRecordingStore store, UUID id, int capacity,
                                      Instant requestedAt, SessionMetadata metadata, RecordingCsvFormat format) throws IOException {
        BufferedWriter output = store.create(id, requestedAt, metadata, format);
        return start(format, output, capacity);
    }

    private static AsyncCsvWriter start(RecordingCsvFormat format, BufferedWriter output, int capacity) throws IOException {
        try {
            var writer = new AsyncCsvWriter(format, output, capacity);
            writer.worker.start();
            return writer;
        } catch (RuntimeException | Error failure) {
            try { output.close(); } catch (IOException cleanup) { failure.addSuppressed(cleanup); }
            throw failure;
        }
    }

    public void offer(long elapsedNanos, TelemetryFrame frame) throws IOException {
        checkFailure();
        if (finished) throw new IllegalStateException("Writer already finished");
        int occupancy = queue.offer(new Sample(elapsedNanos, frame));
        if (occupancy < 0) drops++;
        else {
            highWater = Math.max(highWater, occupancy);
            LockSupport.unpark(worker);
        }
    }

    public void checkFailure() throws IOException {
        Throwable cause = failure;
        if (cause != null) throw new IOException("CSV writer failed: " + cause.getMessage(), cause);
    }

    public Progress progress() { return progress; }
    public long drops() { return drops; }
    public int highWater() { return highWater; }

    private void consume() {
        long written = 0;
        long lastPublish = System.nanoTime();
        var timing = new TimingAccumulator();
        try (output) {
            while (!finished || !queue.isEmpty()) {
                Sample sample = queue.poll();
                if (sample == null) {
                    LockSupport.parkNanos(1_000_000);
                } else {
                    long start = System.nanoTime();
                    format.write(output, sample.elapsedNanos(), sample.frame());
                    timing.add(System.nanoTime() - start);
                    written++;
                }
                long now = System.nanoTime();
                if (now - lastPublish >= 50_000_000L) {
                    progress = new Progress(written, timing.snapshot());
                    lastPublish = now;
                }
            }
            output.flush();
        } catch (Throwable cause) {
            failure = cause;
            if (cause instanceof Error error) throw error;
        } finally {
            progress = new Progress(written, timing.snapshot());
        }
    }

    @Override
    public void close() throws IOException {
        finished = true;
        LockSupport.unpark(worker);
        boolean interrupted = false;
        try {
            for (;;) {
                try { worker.join(); break; }
                catch (InterruptedException ignored) { interrupted = true; }
            }
            checkFailure();
        } finally {
            if (interrupted) Thread.currentThread().interrupt();
        }
    }
}
