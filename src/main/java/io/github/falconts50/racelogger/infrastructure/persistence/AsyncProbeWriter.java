package io.github.falconts50.racelogger.infrastructure.persistence;

import io.github.falconts50.racelogger.application.measurement.ProbeSnapshot;

import java.io.BufferedWriter;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.Base64;
import java.util.concurrent.locks.LockSupport;

/** Bounded SPSC output; the collector only offers owned bytes. Encoding and I/O belong to the writer. */
public final class AsyncProbeWriter implements AutoCloseable {
    private record Sample(long recordingElapsedNanos, Integer recordingPacketId,
                          long originNanos, ProbeSnapshot snapshot) { }
    private final SpscRingBuffer<Sample> queue;
    private final BufferedWriter output;
    private final Thread worker;
    private volatile boolean finished;
    private volatile Throwable failure;
    private volatile long written;
    private long drops;
    private int highWater;

    private AsyncProbeWriter(BufferedWriter output, int capacity) {
        this.output = output;
        this.queue = new SpscRingBuffer<>(capacity);
        this.worker = Thread.ofPlatform().name("acr-probe-writer").unstarted(this::consume);
    }

    public static AsyncProbeWriter open(Path path, int capacity) throws IOException {
        return start(Files.newBufferedWriter(path, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE), capacity);
    }

    static AsyncProbeWriter start(BufferedWriter output, int capacity) throws IOException {
        try {
            var writer = new AsyncProbeWriter(output, capacity);
            writer.worker.start();
            return writer;
        } catch (RuntimeException | Error failure) {
            try { output.close(); } catch (IOException cleanup) { failure.addSuppressed(cleanup); }
            throw failure;
        }
    }

    public void offer(long recordingElapsedNanos, Integer recordingPacketId,
                      long originNanos, ProbeSnapshot snapshot) throws IOException {
        checkFailure();
        if (finished) throw new IllegalStateException("Probe writer already finished");
        int occupancy = queue.offer(new Sample(recordingElapsedNanos, recordingPacketId, originNanos, snapshot));
        if (occupancy < 0) drops++;
        else {
            highWater = Math.max(highWater, occupancy);
            LockSupport.unpark(worker);
        }
    }

    public long written() { return written; }
    public long drops() { return drops; }
    public int highWater() { return highWater; }

    public void checkFailure() throws IOException {
        Throwable cause = failure;
        if (cause != null) throw new IOException("Probe writer failed: " + cause.getMessage(), cause);
    }

    public void finishProducing() {
        finished = true;
        LockSupport.unpark(worker);
    }

    private void consume() {
        try (output) {
            output.write("recording_elapsed_ns,reference_packet_id,page,read_start_elapsed_ns,read_end_elapsed_ns,"
                    + "candidate_packet_before,candidate_packet_after,packet_stable,byte_count,raw_base64");
            output.newLine();
            while (!finished || !queue.isEmpty()) {
                Sample item = queue.poll();
                if (item == null) {
                    LockSupport.parkNanos(1_000_000);
                    continue;
                }
                var snapshot = item.snapshot();
                output.write(item.recordingElapsedNanos() + "," + (item.recordingPacketId() == null ? "" : Integer.toUnsignedString(item.recordingPacketId()))
                        + "," + snapshot.page() + "," + (snapshot.readStartedNanos() - item.originNanos())
                        + "," + (snapshot.readFinishedNanos() - item.originNanos())
                        + "," + Integer.toUnsignedLong(snapshot.packetBefore())
                        + "," + Integer.toUnsignedLong(snapshot.packetAfter())
                        + "," + snapshot.packetStable() + "," + snapshot.bytes().length + ","
                        + Base64.getEncoder().encodeToString(snapshot.bytes()));
                output.newLine();
                written++;
            }
            output.flush();
        } catch (Throwable cause) {
            failure = cause;
            if (cause instanceof Error error) throw error;
        }
    }

    @Override public void close() throws IOException {
        finishProducing();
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
