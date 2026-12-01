package io.github.falconts50.racelogger;

import java.io.BufferedWriter;
import java.lang.foreign.MemorySegment;
import java.lang.invoke.VarHandle;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Duration;
import java.util.Locale;
import java.util.concurrent.locks.LockSupport;

public final class Main {
    private Main() {}

    public static void main(String[] args) throws Throwable {
        String os = System.getProperty("os.name").toLowerCase(Locale.ROOT);
        String arch = System.getProperty("os.arch").toLowerCase(Locale.ROOT);
        if (!os.startsWith("windows") || !(arch.equals("amd64") || arch.equals("x86_64"))) {
            throw new IllegalStateException("PoC supports Windows x64 only");
        }
        if (args.length > 2) throw new IllegalArgumentException("Usage: java -jar ... [csv-path] [seconds]");
        Path output = Path.of(args.length > 0 ? args[0] : "telemetry.csv");
        long seconds = args.length > 1 ? Long.parseLong(args[1]) : 60;
        if (seconds < 1 || seconds > 3600) throw new IllegalArgumentException("Duration must be 1..3600 seconds");
        long duration = Duration.ofSeconds(seconds).toNanos();
        long staleTimeout = Duration.ofSeconds(5).toNanos();

        try (WindowsMapping mapping = WindowsMapping.open("Local\\acpmf_physics", PhysicsPrefix.SIZE);
             BufferedWriter writer = Files.newBufferedWriter(output, StandardOpenOption.CREATE_NEW,
                     StandardOpenOption.WRITE)) {
            writer.write("elapsed_ns,packet_id,gas,brake,fuel,gear_raw,rpm,steering_raw,speed_kmh");
            writer.newLine();
            MemorySegment memory = mapping.data();
            long start = System.nanoTime();
            long lastUpdate = start;
            long samples = 0, estimatedGaps = 0, discontinuities = 0, unstable = 0;
            int previous = 0;
            while (!Thread.currentThread().isInterrupted()) {
                long now = System.nanoTime();
                if (now - start >= duration || now - lastUpdate >= staleTimeout) break;
                int id = PhysicsPrefix.packetId(memory);
                if (samples == 0 || id != previous) {
                    PhysicsPrefix frame = PhysicsPrefix.read(memory, id);
                    VarHandle.fullFence();
                    if (PhysicsPrefix.packetId(memory) == id) {
                        if (samples > 0) {
                            long delta = Integer.toUnsignedLong(id - previous);
                            if (delta > 10_000) discontinuities++;
                            else estimatedGaps += delta - 1;
                        }
                        writer.write(frame.csv(now - start));
                        writer.newLine();
                        previous = id;
                        samples++;
                        lastUpdate = now;
                    } else {
                        unstable++;
                    }
                }
                LockSupport.parkNanos(500_000);
            }
            writer.flush();
            double elapsed = (System.nanoTime() - start) / 1e9;
            System.out.printf(Locale.ROOT,
                    "samples=%d estimated_gaps=%d discontinuities=%d unstable_reads=%d elapsed_s=%.3f rate_hz=%.2f%n",
                    samples, estimatedGaps, discontinuities, unstable, elapsed, samples / elapsed);
            System.out.println("CSV: " + output.toAbsolutePath());
        }
    }
}
