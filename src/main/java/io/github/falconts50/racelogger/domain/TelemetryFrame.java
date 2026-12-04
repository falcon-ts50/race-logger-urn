package io.github.falconts50.racelogger.domain;

/** Raw candidate simulator values; steering and gear units are not yet validated. */
public record TelemetryFrame(int packetId, float gas, float brake, float fuel,
                             int gearRaw, int rpm, float steeringRaw, float speedKmh, WheelSpeeds wheelSpeeds) {
    /** Signed angular velocities in rad/s, in player-car wheel order. Absent for legacy sources. */
    public record WheelSpeeds(float frontLeft, float frontRight, float rearLeft, float rearRight) {}

    public TelemetryFrame(int packetId, float gas, float brake, float fuel,
                          int gearRaw, int rpm, float steeringRaw, float speedKmh) {
        this(packetId, gas, brake, fuel, gearRaw, rpm, steeringRaw, speedKmh, null);
    }

    public long unsignedPacketId() { return Integer.toUnsignedLong(packetId); }
}
