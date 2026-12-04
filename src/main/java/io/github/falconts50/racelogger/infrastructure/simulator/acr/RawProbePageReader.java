package io.github.falconts50.racelogger.infrastructure.simulator.acr;

import io.github.falconts50.racelogger.application.measurement.ProbeSnapshot;
import io.github.falconts50.racelogger.infrastructure.simulator.PhysicsPrefix;

import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.lang.invoke.VarHandle;
import java.nio.ByteOrder;
import java.util.function.IntSupplier;
import java.util.function.LongSupplier;

/** Copies a bounded raw prefix; only the candidate packet counter at byte zero is interpreted. */
final class RawProbePageReader {
    static final int MAX_BYTES = 4096;
    private static final ValueLayout.OfInt LITTLE_INT =
            ValueLayout.JAVA_INT_UNALIGNED.withOrder(ByteOrder.LITTLE_ENDIAN);

    private RawProbePageReader() {}

    static ProbeSnapshot read(String page, MemorySegment memory, int bytes) {
        return read(page, memory, bytes, () -> PhysicsPrefix.packetId(memory), System::nanoTime);
    }

    static ProbeSnapshot read(String page, MemorySegment memory, int bytes,
                              IntSupplier packetId, LongSupplier clock) {
        if (bytes < Integer.BYTES || bytes > MAX_BYTES || memory.byteSize() < bytes)
            throw new IllegalArgumentException("Invalid raw diagnostic prefix length: " + bytes);
        byte[] copy = new byte[bytes];
        long started = clock.getAsLong();
        int before = packetId.getAsInt();
        VarHandle.fullFence();
        MemorySegment.copy(memory, 0, MemorySegment.ofArray(copy), 0, bytes);
        VarHandle.fullFence();
        int after = packetId.getAsInt();
        long finished = clock.getAsLong();
        int copiedId = MemorySegment.ofArray(copy).get(LITTLE_INT, 0);
        return new ProbeSnapshot(page, started, finished, before, after,
                before == after && copiedId == before, copy);
    }
}
