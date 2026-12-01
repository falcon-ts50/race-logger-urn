package io.github.falconts50.racelogger.infrastructure.simulator.acr;

import io.github.falconts50.racelogger.domain.TelemetryFrame;

import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.lang.invoke.VarHandle;
import java.nio.ByteOrder;

/** Candidate AC physics ABI prefix; verify on each supported Rally version. */
final class PhysicsPrefix {
    static final long SIZE = 32;
    private static final ValueLayout.OfInt INT = ValueLayout.JAVA_INT.withOrder(ByteOrder.LITTLE_ENDIAN);
    private static final ValueLayout.OfFloat FLOAT = ValueLayout.JAVA_FLOAT.withOrder(ByteOrder.LITTLE_ENDIAN);
    private static final VarHandle ID = INT.varHandle();

    static int packetId(MemorySegment memory) {
        return (int) ID.getVolatile(memory, 0L);
    }

    static TelemetryFrame read(MemorySegment memory, int id) {
        return new TelemetryFrame(id, memory.get(FLOAT, 4), memory.get(FLOAT, 8),
                memory.get(FLOAT, 12), memory.get(INT, 16), memory.get(INT, 20),
                memory.get(FLOAT, 24), memory.get(FLOAT, 28));
    }

}

