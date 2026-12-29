package io.github.falconts50.racelogger.infrastructure.analysis;

import com.fasterxml.jackson.annotation.JsonFormat;
import com.fasterxml.jackson.annotation.JsonPropertyOrder;

import java.util.List;

/** Times are recording-relative seconds. Primary rows end with segment and optional steering command. */
public record AnalysisData(double durationSeconds, List<double[]> samples, List<TrackPoint> trajectory,
                           String trajectoryNotice, List<InstrumentPoint> instruments, boolean nativeWheelSpeeds, List<EvoLap> laps,
                           List<double[]> evoProgress, List<EvoAid> evoAids, List<double[]> gearChanges,
                           List<EnginePoint> engineRpm, List<SteeringPoint> steering, List<SteeringDegreesPoint> steeringDegrees,
                           Integer steeringRangeDegrees) {
    public AnalysisData(double durationSeconds, List<double[]> samples, List<TrackPoint> trajectory,
                        String trajectoryNotice, List<InstrumentPoint> instruments, boolean nativeWheelSpeeds,
                        List<EvoLap> laps, List<double[]> evoProgress, List<EvoAid> evoAids, List<double[]> gearChanges) {
        this(durationSeconds, samples, trajectory, trajectoryNotice, instruments, nativeWheelSpeeds,
                laps, evoProgress, evoAids, gearChanges, List.of(), List.of(), List.of(), null);
    }

    public AnalysisData(double durationSeconds, List<double[]> samples, List<TrackPoint> trajectory,
                        String trajectoryNotice, List<InstrumentPoint> instruments, boolean nativeWheelSpeeds,
                        List<EvoLap> laps, List<double[]> evoProgress, List<EvoAid> evoAids) {
        this(durationSeconds, samples, trajectory, trajectoryNotice, instruments, nativeWheelSpeeds,
                laps, evoProgress, evoAids, List.of());
    }

    public AnalysisData(double durationSeconds, List<double[]> samples, List<TrackPoint> trajectory,
                        String trajectoryNotice, List<InstrumentPoint> instruments, boolean nativeWheelSpeeds) {
        this(durationSeconds, samples, trajectory, trajectoryNotice, instruments, nativeWheelSpeeds,
                List.of(), List.of(), List.of());
    }

    public AnalysisData(double durationSeconds, List<double[]> samples, List<TrackPoint> trajectory,
                        String trajectoryNotice, List<InstrumentPoint> instruments, boolean nativeWheelSpeeds,
                        List<EvoLap> laps, List<double[]> evoProgress) {
        this(durationSeconds, samples, trajectory, trajectoryNotice, instruments, nativeWheelSpeeds,
                laps, evoProgress, List.of());
    }

    /** Engine speed from the primary CSV. A missing reading or recording gap starts a new segment. */
    @JsonFormat(shape = JsonFormat.Shape.ARRAY)
    @JsonPropertyOrder({"seconds", "rpm", "segment"})
    public record EnginePoint(double seconds, int rpm, int segment) { }

    /** Normalized steering command from the primary CSV, independent of engine and wheel speeds. */
    @JsonFormat(shape = JsonFormat.Shape.ARRAY)
    @JsonPropertyOrder({"seconds", "input", "segment"})
    public record SteeringPoint(double seconds, double input, int segment) { }

    /** Signed steering wheel degrees from the EVO player HUD, independent of the normalized channel. */
    @JsonFormat(shape = JsonFormat.Shape.ARRAY)
    @JsonPropertyOrder({"seconds", "degrees", "segment"})
    public record SteeringDegreesPoint(double seconds, int degrees, int segment) { }

    /** Evidence, not an assessment of how well a driver used the pedals. TC may be absent on older recordings. */
    @JsonFormat(shape = JsonFormat.Shape.ARRAY)
    @JsonPropertyOrder({"seconds", "segment", "absActive", "tcActive", "maxRawSlipRatio", "gas", "brake"})
    public record EvoAid(double seconds, int segment, boolean absActive, Boolean tcActive,
                         Float maxRawSlipRatio, float gas, float brake) { }

    /** Lap identity is local to the physical CSV segment; incomplete/out-laps are never ranked. */
    public record EvoLap(int number, double startSeconds, double endSeconds,
                         Integer lapTimeMs, boolean complete, boolean valid, boolean pit,
                         Integer referenceLap) {
        public EvoLap(int number, double startSeconds, double endSeconds,
                      Integer lapTimeMs, boolean complete, boolean valid, boolean pit) {
            this(number, startSeconds, endSeconds, lapTimeMs, complete, valid, pit, null);
        }

        EvoLap projectedOn(int reference) {
            return new EvoLap(number, startSeconds, endSeconds, lapTimeMs, complete, valid, pit, reference);
        }
    }

    @JsonFormat(shape = JsonFormat.Shape.ARRAY)
    @JsonPropertyOrder({"seconds", "rpm", "candidates"})
    public record WheelPoint(double seconds, Double[] rpm, Boolean[] candidates) { }

    sealed interface LoadReading permits TrackPoint, InstrumentPoint {
        double seconds();
        int segment();
        Float lateralFeltRight();
        Float bodySlipDegrees();
    }

    @JsonFormat(shape = JsonFormat.Shape.ARRAY)
    @JsonPropertyOrder({"seconds", "x", "z", "longitudinal", "segment", "lateralFeltRight",
            "forwardX", "forwardZ", "bodySlipDegrees", "instrumentSegment", "worldVx", "worldVz", "distanceMetres"})
    public record TrackPoint(double seconds, double x, double z, Float longitudinal, int segment,
                             Float lateralFeltRight, Float forwardX, Float forwardZ, Float bodySlipDegrees,
                             Integer instrumentSegment, Float worldVx, Float worldVz,
                             double distanceMetres) implements LoadReading {}

    @JsonFormat(shape = JsonFormat.Shape.ARRAY)
    @JsonPropertyOrder({"seconds", "segment", "longitudinal", "lateralFeltRight", "bodySlipDegrees",
            "pressureRaw", "temperatureRaw"})
    public record InstrumentPoint(double seconds, int segment, Float longitudinal, Float lateralFeltRight,
                                  Float bodySlipDegrees, Float[] pressureRaw, Float[] temperatureRaw) implements LoadReading {}
}
