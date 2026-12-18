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
    static final int PHYSICS_SIZE = 800; // AC EVO v0.6 full physics page
    static final int GRAPHICS_SIZE = 3944; // AC Evo v0.6 SPageFileGraphicEvo
    // EVO graphics: four 256-byte tyre states immediately before npos at 1244.
    // Candidate layout: github.com/albertowd/live-telemetry-evo (ac_evo.py, SMEvoTyreState).
    private static final int TYRE_STATE = 220;
    private static final int TYRE_STRIDE = 256;
    private static final int FRONT_NAME = 36;
    private static final int REAR_NAME = 69;
    private static final int CAR_MODEL_OFFSET = 3086; // graphics.char[33] immediately before pit flags
    private static final int CAR_MODEL_BYTES = 33;
    private static final int TRACK_OFFSET = 136;
    private static final int TRACK_BYTES = 33;
    static final int STATIC_SIZE = TRACK_OFFSET + TRACK_BYTES;

    private static final ValueLayout.OfInt INT = ValueLayout.JAVA_INT.withOrder(ByteOrder.LITTLE_ENDIAN);
    private static final ValueLayout.OfFloat FLOAT = ValueLayout.JAVA_FLOAT.withOrder(ByteOrder.LITTLE_ENDIAN);
    private static final VarHandle STATUS = ValueLayout.JAVA_INT.withOrder(ByteOrder.LITTLE_ENDIAN).varHandle();

    static int graphicsStatus(MemorySegment graphics) {
        // EVO graphics enum: OFF=0, REPLAY=1, LIVE=2, PAUSE=3.
        return (int) STATUS.getVolatile(graphics, 4L);
    }

    static boolean live(MemorySegment graphics) { return graphicsStatus(graphics) == 2; }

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
        // Full physics page exposes tyre pressure and core temperature; surface bands live in graphics.
        var tyreData = new TelemetryFrame.EvoTyreData(
                wheelValues(physics, 88), wheelValues(physics, 152),
                wheelValues(physics, 640), graphics.get(ValueLayout.JAVA_BYTE, 45) != 0);
        var frame = new TelemetryFrame(basic.packetId(), basic.gas(), basic.brake(), basic.fuel(),
                basic.gearRaw(), basic.rpm(), basic.steeringRaw(), basic.speedKmh(), wheels, extra, tyreData);
        VarHandle.fullFence();
        return PhysicsPrefix.packetId(physics) == id && live(graphics) ? frame : null;
    }

    private static TelemetryFrame.WheelValues wheelValues(MemorySegment physics, long offset) {
        return new TelemetryFrame.WheelValues(physics.get(FLOAT, offset), physics.get(FLOAT, offset + 4),
                physics.get(FLOAT, offset + 8), physics.get(FLOAT, offset + 12));
    }

    static SessionMetadata metadata(MemorySegment page) {
        return metadata(page, null);
    }

    static SessionMetadata metadata(MemorySegment staticPage, MemorySegment graphics) {
        String track = text(staticPage, TRACK_OFFSET, TRACK_BYTES);
        var trackOnly = SessionMetadata.fromSimulator(track, "");
        if (graphics == null || graphics.byteSize() < CAR_MODEL_OFFSET + CAR_MODEL_BYTES || !live(graphics))
            return trackOnly;
        int packet = graphics.get(INT, 0);
        String car = text(graphics, CAR_MODEL_OFFSET, CAR_MODEL_BYTES);
        // Ignore tyre information from another focused car.
        boolean player = graphics.asSlice(8, 16).mismatch(graphics.asSlice(24, 16)) == -1;
        String front = player ? axleName(graphics, FRONT_NAME) : "";
        String rear = player ? axleName(graphics, REAR_NAME) : "";
        VarHandle.fullFence();
        if (!live(graphics) || graphics.get(INT, 0) != packet) return trackOnly;
        return SessionMetadata.fromSimulator(track, car).withTyres("", front, rear);
    }

    private static String axleName(MemorySegment graphics, int field) {
        String found = "";
        for (int wheel = 0; wheel < 4; wheel++) {
            String name = text(graphics, TYRE_STATE + wheel * TYRE_STRIDE + field, 33).strip();
            if (name.isEmpty()) continue;
            if (!found.isEmpty() && !name.equals(found)) return "";
            found = name;
        }
        return found;
    }

    private static String text(MemorySegment page, int offset, int length) {
        if (page == null || page.byteSize() < offset + length) return "";
        byte[] bytes = page.asSlice(offset, length).toArray(ValueLayout.JAVA_BYTE);
        VarHandle.fullFence();
        if (!Arrays.equals(bytes, page.asSlice(offset, length).toArray(ValueLayout.JAVA_BYTE))) return "";
        int end = 0;
        while (end < bytes.length && bytes[end] != 0) end++;
        if (end == 0 || end == bytes.length) return "";
        try {
            return StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes, 0, end)).toString();
        } catch (CharacterCodingException malformed) {
            return "";
        }
    }
}
