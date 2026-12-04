package io.github.falconts50.racelogger.infrastructure.simulator.acr;

import io.github.falconts50.racelogger.application.measurement.ProbeSnapshot;

import java.io.IOException;
import java.io.Writer;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Arrays;

/** Selected Rally candidate fields in on-disk column order. Each row retains its own page clock. */
public final class RallyChannelCsv {
    public static final String SIMULATOR = "AC_RALLY";
    public static final String LAYOUT = "acr-0.7-candidate-v1";
    public static final String HEADER = "read_start_ns,read_end_ns,page,packet_id,valid,"
            + "speed_kmh,world_vx,world_vz,lateral_raw,longitudinal_raw,heading_raw,local_vx,local_vz,"
            + "pressure_0,pressure_1,pressure_2,pressure_3,core_temp_0,core_temp_1,core_temp_2,core_temp_3,"
            + "wheel_omega_0,wheel_omega_1,wheel_omega_2,wheel_omega_3,position_x,position_z";
    public static final int SPEED_KMH = 28, WORLD_VX = 32, WORLD_VZ = 40, LATERAL = 44, LONGITUDINAL = 52;
    public static final int PRESSURE = 88, WHEEL_OMEGA = 104, CORE_TEMPERATURE = 152, HEADING = 208;
    public static final int LOCAL_X = 568, LOCAL_Z = 576, POSITION_X = 256, POSITION_Z = 264;
    private static final int FIRST_CHANNEL = 5, FIRST_GRAPHICS = 25;
    public static final int COLUMN_COUNT = 27;
    private static final int[] OFFSETS = {SPEED_KMH, WORLD_VX, WORLD_VZ, LATERAL, LONGITUDINAL, HEADING, LOCAL_X, LOCAL_Z,
            PRESSURE, PRESSURE + 4, PRESSURE + 8, PRESSURE + 12,
            CORE_TEMPERATURE, CORE_TEMPERATURE + 4, CORE_TEMPERATURE + 8, CORE_TEMPERATURE + 12,
            WHEEL_OMEGA, WHEEL_OMEGA + 4, WHEEL_OMEGA + 8, WHEEL_OMEGA + 12, POSITION_X, POSITION_Z};
    private static final byte[] EMPTY_PHYSICS = new byte[800];

    private RallyChannelCsv() {}

    public static float rawValue(ByteBuffer raw, int column) {
        return raw.getFloat(OFFSETS[column - FIRST_CHANNEL]);
    }

    public static void write(Writer output, long originNanos, ProbeSnapshot sample) throws IOException {
        boolean physics = "physics".equals(sample.page());
        if (!physics && !"graphics".equals(sample.page())) throw new IOException("Unknown Rally channel page");
        byte[] raw = sample.bytes();
        if (raw.length != (physics ? 800 : 1588)) throw new IOException("Unexpected Rally channel page length");
        var bytes = ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN);
        boolean valid = sample.packetStable() && (!physics
                || !Arrays.equals(raw, Integer.BYTES, raw.length, EMPTY_PHYSICS, Integer.BYTES, EMPTY_PHYSICS.length));
        var row = prefix(sample, originNanos, sample.readFinishedNanos(), valid);
        for (int column = FIRST_CHANNEL; column < COLUMN_COUNT; column++) {
            row.append(',');
            if (valid && physics == (column < FIRST_GRAPHICS)) {
                float value = rawValue(bytes, column);
                if (Float.isFinite(value)) row.append(value);
            }
        }
        output.write(row.toString());
    }

    /** A full queue discards a snapshot. Break continuity before publishing the next sample of that page. */
    public static void writeGap(Writer output, long originNanos, ProbeSnapshot next) throws IOException {
        var row = prefix(next, originNanos, next.readStartedNanos(), false);
        row.repeat(',', COLUMN_COUNT - FIRST_CHANNEL);
        output.write(row.toString());
    }

    private static StringBuilder prefix(ProbeSnapshot sample, long originNanos, long end, boolean valid) {
        return new StringBuilder(256).append(sample.readStartedNanos() - originNanos).append(',')
                .append(end - originNanos).append(',').append(sample.page()).append(',')
                .append(Integer.toUnsignedLong(sample.packetBefore())).append(',').append(valid);
    }
}
