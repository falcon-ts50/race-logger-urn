package io.github.falconts50.racelogger.infrastructure.analysis;

import com.fasterxml.jackson.annotation.JsonFormat;
import com.fasterxml.jackson.annotation.JsonPropertyOrder;

import java.util.List;

/** Chart coordinates use recording-relative seconds. Primary rows are time, km/h, gas, brake, segment. */
public record AnalysisData(double durationSeconds, List<double[]> samples, List<TrackPoint> trajectory,
                           String trajectoryNotice) {
    @JsonFormat(shape = JsonFormat.Shape.ARRAY)
    @JsonPropertyOrder({"seconds", "x", "z", "longitudinal", "segment"})
    public record TrackPoint(double seconds, double x, double z, Double longitudinal, int segment) {}
}
