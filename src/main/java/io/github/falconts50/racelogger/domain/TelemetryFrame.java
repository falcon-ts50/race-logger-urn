package io.github.falconts50.racelogger.domain;

/** Raw candidate simulator values; steering and gear units are not yet validated. */
public record TelemetryFrame(int packetId, float gas, float brake, float fuel,
                             int gearRaw, int rpm, float steeringRaw, float speedKmh) {
    public long unsignedPacketId() { return Integer.toUnsignedLong(packetId); }
}
