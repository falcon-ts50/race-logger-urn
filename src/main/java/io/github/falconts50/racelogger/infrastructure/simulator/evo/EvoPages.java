package io.github.falconts50.racelogger.infrastructure.simulator.evo;

import io.github.falconts50.racelogger.domain.SessionMetadata;
import io.github.falconts50.racelogger.domain.TelemetryFrame;
import io.github.falconts50.racelogger.infrastructure.simulator.PhysicsPrefix;

import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.lang.invoke.VarHandle;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;

/**
 * Candidate EVO x64 layout. The publisher's Assetto Corsa EVO Shared Memory Documentation
 * (Steam guide 3707421508) identifies the pages. The publicly described C layouts in
 * dSyncro/acevo-shared-memory (wrapper.hpp) define the field order used here.
 */
final class EvoPages {
    static final int PHYSICS_SIZE = 120;
    static final int GRAPHICS_SIZE = 3944; // AC Evo v0.6 SPageFileGraphicEvo
    private static final int TRACK_OFFSET = 136;
    private static final int TRACK_BYTES = 33;
    static final int STATIC_SIZE = TRACK_OFFSET + TRACK_BYTES;

    private static final ValueLayout.OfInt INT = ValueLayout.JAVA_INT.withOrder(ByteOrder.LITTLE_ENDIAN);
    private static final ValueLayout.OfFloat FLOAT = ValueLayout.JAVA_FLOAT.withOrder(ByteOrder.LITTLE_ENDIAN);
    private static final VarHandle STATUS = ValueLayout.JAVA_INT.withOrder(ByteOrder.LITTLE_ENDIAN).varHandle();

    static boolean live(MemorySegment graphics) {
        // EVO graphics enum: OFF=0, REPLAY=1, LIVE=2, PAUSE=3. Ignore unknown future values.
        return (int) STATUS.getVolatile(graphics, 4L) == 2;
    }

    static TelemetryFrame read(MemorySegment physics, MemorySegment graphics) {
        if (!live(graphics)) return null;
        int id = PhysicsPrefix.packetId(physics);
        var wheels = new TelemetryFrame.WheelSpeeds(physics.get(FLOAT, 104), physics.get(FLOAT, 108),
                physics.get(FLOAT, 112), physics.get(FLOAT, 116));
        var basic = PhysicsPrefix.read(physics, id, wheels);
        var extra = new TelemetryFrame.EvoDiagnostics(
                graphics.get(INT, 0), graphics.get(INT, 4), graphics.get(INT, 2384),
                graphics.get(INT, 188), graphics.get(INT, 2396), graphics.get(FLOAT, 160),
                graphics.get(FLOAT, 1244), graphics.get(INT, 1388),
                graphics.get(ValueLayout.JAVA_BYTE, 3119) != 0,
                graphics.get(ValueLayout.JAVA_BYTE, 3120) != 0,
                graphics.get(ValueLayout.JAVA_BYTE, 46) != 0,
                graphics.get(ValueLayout.JAVA_BYTE, 1874),
                graphics.get(ValueLayout.JAVA_BYTE, 3121) != 0,
                physics.get(FLOAT, 44), physics.get(FLOAT, 48), physics.get(FLOAT, 52),
                graphics.get(FLOAT, 3124), graphics.get(FLOAT, 3128), graphics.get(FLOAT, 3132));
        var frame = new TelemetryFrame(basic.packetId(), basic.gas(), basic.brake(), basic.fuel(),
                basic.gearRaw(), basic.rpm(), basic.steeringRaw(), basic.speedKmh(), wheels, extra);
        VarHandle.fullFence();
        return PhysicsPrefix.packetId(physics) == id && live(graphics) ? frame : null;
    }

    static SessionMetadata metadata(MemorySegment page) {
        if (page.byteSize() < STATIC_SIZE) return SessionMetadata.unknown();
        var track = page.asSlice(TRACK_OFFSET, TRACK_BYTES);
        byte[] bytes = track.toArray(ValueLayout.JAVA_BYTE);
        VarHandle.fullFence();
        if (!Arrays.equals(bytes, track.toArray(ValueLayout.JAVA_BYTE))) return SessionMetadata.unknown();
        int end = 0;
        while (end < bytes.length && bytes[end] != 0) end++;
        if (end == 0 || end == bytes.length) return SessionMetadata.unknown();
        try {
            String label = StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes, 0, end)).toString();
            return SessionMetadata.fromSimulator(label, "");
        } catch (CharacterCodingException malformed) {
            return SessionMetadata.unknown();
        }
    }
}
