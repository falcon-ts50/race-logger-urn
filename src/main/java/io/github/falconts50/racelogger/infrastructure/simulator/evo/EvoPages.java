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
    static final int LEGACY_GRAPHICS_SIZE = 3944;
    // Candidate packed layout: dSyncro/acevo-shared-memory wrapper.hpp (9d54c2f),
    // offsets cross-checked against SpeedHQ/RaceIQ ac-evo/structs.ts (08024f3).
    private static final int FOCUS_ID = 8, PLAYER_ID = 24;
    // graphics.steer_degrees is a candidate signed int32 from centre, immediately before current_km.
    // Field order also documented by albertowd/live-telemetry-evo (ac_evo.py). Retain physics input separately.
    private static final int STEER_DEGREES = 156;
    private static final int COORDINATES = 3124, ACTIVE_CARS = 3852, SLOT_IDS = 3940;
    private static final int SLOTS = 60, ID_BYTES = 16, XYZ_BYTES = 12;
    static final int GRAPHICS_SIZE = SLOT_IDS + SLOTS * ID_BYTES;
    // EVO graphics: four 256-byte tyre states immediately before npos at 1244.
    // Candidate layout: github.com/albertowd/live-telemetry-evo (ac_evo.py, SMEvoTyreState).
    private static final int TYRE_STATE = 220;
    private static final int TYRE_STRIDE = 256;
    private static final int FRONT_NAME = 36;
    private static final int REAR_NAME = 69;
    // graphics.driver_name and driver_surname are consecutive UTF-8 char[33] fields.
    private static final int DRIVER_NAME = 3020, DRIVER_SURNAME = 3053, DRIVER_BYTES = 33;
    private static final int CAR_MODEL_OFFSET = 3086; // graphics.char[33] immediately before pit flags
    private static final int CAR_MODEL_BYTES = 33;
    private static final int TRACK_OFFSET = 136;
    private static final int TRACK_BYTES = 33;
    static final int STATIC_SIZE = TRACK_OFFSET + TRACK_BYTES;

    private static final ValueLayout.OfInt INT = ValueLayout.JAVA_INT.withOrder(ByteOrder.LITTLE_ENDIAN);
    // Slot IDs are two 64-bit words aligned to four bytes in shared memory.
    private static final ValueLayout.OfLong LONG = ValueLayout.JAVA_LONG_UNALIGNED.withOrder(ByteOrder.LITTLE_ENDIAN);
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
        int packet = graphics.get(INT, 0);
        boolean playerHud = playerFocused(graphics);
        int xyz = playerHud ? playerCoordinates(graphics) : -1;
        var wheels = new TelemetryFrame.WheelSpeeds(physics.get(FLOAT, 104), physics.get(FLOAT, 108),
                physics.get(FLOAT, 112), physics.get(FLOAT, 116));
        var basic = PhysicsPrefix.read(physics, id, wheels);
        var extra = playerHud ? new TelemetryFrame.EvoDiagnostics(
                packet, graphics.get(INT, 4), graphics.get(INT, 2384),
                graphics.get(INT, 188), graphics.get(INT, 2396), graphics.get(FLOAT, 160),
                graphics.get(FLOAT, 1244), graphics.get(INT, 1388),
                graphics.get(ValueLayout.JAVA_BYTE, 3119) != 0,
                graphics.get(ValueLayout.JAVA_BYTE, 3120) != 0,
                graphics.get(ValueLayout.JAVA_BYTE, 46) != 0,
                graphics.get(ValueLayout.JAVA_BYTE, 1874),
                graphics.get(ValueLayout.JAVA_BYTE, 3121) != 0,
                physics.get(FLOAT, 44), physics.get(FLOAT, 48), physics.get(FLOAT, 52),
                xyz < 0 ? 0 : graphics.get(FLOAT, xyz),
                xyz < 0 ? 0 : graphics.get(FLOAT, xyz + 4),
                xyz < 0 ? 0 : graphics.get(FLOAT, xyz + 8))
                // A spectator's HUD may keep counting laps while the player is in the garage.
                // Mark progress unavailable, preserving the independent physics channels.
                : new TelemetryFrame.EvoDiagnostics(packet, 2, 0, 0, 0, 0, -1, 0,
                        false, false, false, 0, false,
                        physics.get(FLOAT, 44), physics.get(FLOAT, 48), physics.get(FLOAT, 52), 0, 0, 0);
        // Full physics page exposes tyre pressure and core temperature; surface bands live in graphics.
        var tyreData = new TelemetryFrame.EvoTyreData(
                wheelValues(physics, 88), wheelValues(physics, 152),
                wheelValues(physics, 640), playerHud && graphics.get(ValueLayout.JAVA_BYTE, 45) != 0);
        var frame = new TelemetryFrame(basic.packetId(), basic.gas(), basic.brake(), basic.fuel(),
                basic.gearRaw(), basic.rpm(), basic.steeringRaw(), basic.speedKmh(), wheels, extra, tyreData,
                playerHud ? steeringDegrees(graphics) : null);
        VarHandle.fullFence();
        return PhysicsPrefix.packetId(physics) == id && graphics.get(INT, 0) == packet && live(graphics)
                ? frame : null;
    }

    private static Integer steeringDegrees(MemorySegment graphics) {
        // With several cars a missing camera UID cannot establish whose wheel the HUD is showing.
        if (Byte.toUnsignedInt(graphics.get(ValueLayout.JAVA_BYTE, ACTIVE_CARS)) > 1
                && graphics.get(LONG, FOCUS_ID) == 0 && graphics.get(LONG, FOCUS_ID + 8) == 0) return null;
        int degrees = graphics.get(INT, STEER_DEGREES);
        return TelemetryFrame.plausibleSteeringDegrees(degrees) ? degrees : null;
    }

    private static boolean playerFocused(MemorySegment graphics) {
        // A missing camera UID on older builds does not establish a foreign focus.
        long a = graphics.get(LONG, FOCUS_ID), b = graphics.get(LONG, FOCUS_ID + 8);
        return (a == 0 && b == 0) || (a == graphics.get(LONG, PLAYER_ID) && b == graphics.get(LONG, PLAYER_ID + 8));
    }

    private static int playerCoordinates(MemorySegment graphics) {
        if (graphics.byteSize() >= GRAPHICS_SIZE) {
            long a = graphics.get(LONG, PLAYER_ID), b = graphics.get(LONG, PLAYER_ID + 8);
            int match = -1;
            boolean populated = false;
            // Slots can be sparse or reordered. Never retain a slot number between packets.
            for (int i = 0; i < SLOTS; i++) {
                int offset = SLOT_IDS + i * ID_BYTES;
                long low = graphics.get(LONG, offset), high = graphics.get(LONG, offset + 8);
                if (low == 0 && high == 0) continue;
                populated = true;
                if (low == a && high == b) {
                    if (match >= 0) return -1; // Ambiguous while the simulator repopulates the page.
                    match = COORDINATES + i * XYZ_BYTES;
                }
            }
            if (populated) return match;
        }
        // Legacy pages can still provide a single-car trace without an ID table.
        if (Byte.toUnsignedInt(graphics.get(ValueLayout.JAVA_BYTE, ACTIVE_CARS)) > 1) return -1;
        for (int i = 1; i < SLOTS; i++) {
            int offset = COORDINATES + i * XYZ_BYTES;
            if (graphics.get(FLOAT, offset) != 0 || graphics.get(FLOAT, offset + 8) != 0) return -1;
        }
        return COORDINATES;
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
        // Keep the stricter identity check for persistent labels.
        long low = graphics.get(LONG, PLAYER_ID), high = graphics.get(LONG, PLAYER_ID + 8);
        if (!sameDriver(graphics, low, high)) return trackOnly;
        String driver = identifiedDriver(graphics, low, high)
                ? EvoDriverProfile.displayName(text(graphics, DRIVER_NAME, DRIVER_BYTES),
                        text(graphics, DRIVER_SURNAME, DRIVER_BYTES)) : "";
        String car = text(graphics, CAR_MODEL_OFFSET, CAR_MODEL_BYTES);
        String front = axleName(graphics, FRONT_NAME);
        String rear = axleName(graphics, REAR_NAME);
        VarHandle.fullFence();
        if (!live(graphics) || graphics.get(INT, 0) != packet || !sameDriver(graphics, low, high)) return trackOnly;
        var labels = SessionMetadata.fromSimulator(track, car).withTyres("", front, rear);
        return identifiedDriver(graphics, low, high) ? labels.withNickname(driver) : labels;
    }

    private static boolean sameDriver(MemorySegment graphics, long low, long high) {
        return graphics.get(LONG, PLAYER_ID) == low && graphics.get(LONG, PLAYER_ID + 8) == high
                && graphics.get(LONG, FOCUS_ID) == low && graphics.get(LONG, FOCUS_ID + 8) == high;
    }

    private static boolean identifiedDriver(MemorySegment graphics, long low, long high) {
        // With two empty UIDs, a HUD label is attributable only in a confirmed single-car session.
        return low != 0 || high != 0 || (graphics.byteSize() > ACTIVE_CARS
                && graphics.get(ValueLayout.JAVA_BYTE, ACTIVE_CARS) == 1);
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
