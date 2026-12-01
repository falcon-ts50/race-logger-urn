package io.github.falconts50.racelogger;

import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.lang.invoke.VarHandle;
import java.nio.ByteOrder;

/** Candidate AC physics ABI prefix; verify on each supported Rally version. */
record PhysicsPrefix(int packetId, float gas, float brake, float fuel,
                     int gearRaw, int rpm, float steeringRaw, float speedKmh) {
    static final long SIZE = 32;
    private static final ValueLayout.OfInt INT = ValueLayout.JAVA_INT.withOrder(ByteOrder.LITTLE_ENDIAN);
    private static final ValueLayout.OfFloat FLOAT = ValueLayout.JAVA_FLOAT.withOrder(ByteOrder.LITTLE_ENDIAN);
    private static final VarHandle ID = INT.varHandle();

    static int packetId(MemorySegment memory) {
        return (int) ID.getVolatile(memory, 0L);
    }

    static PhysicsPrefix read(MemorySegment memory, int id) {
        return new PhysicsPrefix(id, memory.get(FLOAT, 4), memory.get(FLOAT, 8),
                memory.get(FLOAT, 12), memory.get(INT, 16), memory.get(INT, 20),
                memory.get(FLOAT, 24), memory.get(FLOAT, 28));
    }

    String csv(long elapsedNanos) {
        return elapsedNanos + "," + Integer.toUnsignedString(packetId) + "," + gas + "," + brake
                + "," + fuel + "," + gearRaw + "," + rpm + "," + steeringRaw + "," + speedKmh;
    }
}
