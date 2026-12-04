package io.github.falconts50.racelogger.infrastructure.analysis;

import com.fasterxml.jackson.annotation.JsonFormat;
import com.fasterxml.jackson.annotation.JsonPropertyOrder;

import java.util.List;

/** Times are recording-relative seconds. Primary rows end with segment and optional steering command. */
public record AnalysisData(double durationSeconds, List<double[]> samples, List<TrackPoint> trajectory,
                           String trajectoryNotice, List<InstrumentPoint> instruments) {
    interface LoadReading {
        double seconds();
        Float lateralFeltRight();
        Float bodySlipDegrees();
    }

    @JsonFormat(shape = JsonFormat.Shape.ARRAY)
    @JsonPropertyOrder({"seconds", "x", "z", "longitudinal", "segment", "lateralFeltRight",
            "forwardX", "forwardZ", "bodySlipDegrees", "instrumentSegment", "worldVx", "worldVz"})
    public record TrackPoint(double seconds, double x, double z, Float longitudinal, int segment,
                             Float lateralFeltRight, Float forwardX, Float forwardZ, Float bodySlipDegrees, Integer instrumentSegment,
                             Float worldVx, Float worldVz) implements LoadReading {}

    @JsonFormat(shape = JsonFormat.Shape.ARRAY)
    @JsonPropertyOrder({"seconds", "segment", "longitudinal", "lateralFeltRight", "bodySlipDegrees",
            "pressureRaw", "temperatureRaw"})
    public record InstrumentPoint(double seconds, int segment, Float longitudinal, Float lateralFeltRight,
                                  Float bodySlipDegrees, Float[] pressureRaw, Float[] temperatureRaw) implements LoadReading {}
}
