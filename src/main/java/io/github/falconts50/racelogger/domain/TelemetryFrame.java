package io.github.falconts50.racelogger.domain;

/** Raw candidate simulator values; steering and gear units are not yet validated. */
public record TelemetryFrame(int packetId, float gas, float brake, float fuel,
                             int gearRaw, int rpm, float steeringRaw, float speedKmh, WheelSpeeds wheelSpeeds,
                             EvoDiagnostics evoDiagnostics, EvoTyreData evoTyres, Integer evoSteerDegrees) {
    /** Signed angular velocities in rad/s, in player-car wheel order. Absent for legacy sources. */
    public record WheelSpeeds(float frontLeft, float frontRight, float rearLeft, float rearRight) {}

    /** Native EVO graphics diagnostics and physics acceleration. A missing position uses zero XYZ. */
    public record EvoDiagnostics(int graphicsPacketId, int status, int completedLaps,
                                 int currentLapTimeMs, int lastLapTimeMs, float currentKm,
                                 float normalizedPosition, int carLocation, boolean inPitBox,
                                 boolean inPitLane, boolean absActive, int absLevel,
                                 boolean validLap, float accGx, float accGy, float accGz,
                                 float candidateCarX, float candidateCarY, float candidateCarZ) {}

    /** Uncalibrated EVO v0.6 tyre channels: pressure PSI, carcass/core Celsius, raw longitudinal slip ratio. */
    public record WheelValues(float frontLeft, float frontRight, float rearLeft, float rearRight) { }
    public record EvoTyreData(WheelValues pressurePsi, WheelValues coreTempC, WheelValues slipRatio,
                              boolean tcActive) { }

    /** Reject corrupt angles beyond four turns either side of centre, without assuming a car's lock. */
    public static boolean plausibleSteeringDegrees(int degrees) {
        return degrees >= -1440 && degrees <= 1440;
    }

    public TelemetryFrame(int packetId, float gas, float brake, float fuel,
                          int gearRaw, int rpm, float steeringRaw, float speedKmh,
                          WheelSpeeds wheelSpeeds, EvoDiagnostics evoDiagnostics, EvoTyreData evoTyres) {
        this(packetId, gas, brake, fuel, gearRaw, rpm, steeringRaw, speedKmh,
                wheelSpeeds, evoDiagnostics, evoTyres, null);
    }

    public TelemetryFrame(int packetId, float gas, float brake, float fuel,
                          int gearRaw, int rpm, float steeringRaw, float speedKmh,
                          WheelSpeeds wheelSpeeds, EvoDiagnostics evoDiagnostics) {
        this(packetId, gas, brake, fuel, gearRaw, rpm, steeringRaw, speedKmh,
                wheelSpeeds, evoDiagnostics, null);
    }

    public TelemetryFrame(int packetId, float gas, float brake, float fuel,
                          int gearRaw, int rpm, float steeringRaw, float speedKmh, WheelSpeeds wheelSpeeds) {
        this(packetId, gas, brake, fuel, gearRaw, rpm, steeringRaw, speedKmh, wheelSpeeds, null, null);
    }

    public TelemetryFrame(int packetId, float gas, float brake, float fuel,
                          int gearRaw, int rpm, float steeringRaw, float speedKmh) {
        this(packetId, gas, brake, fuel, gearRaw, rpm, steeringRaw, speedKmh, null, null, null);
    }

    public long unsignedPacketId() { return Integer.toUnsignedLong(packetId); }
}
