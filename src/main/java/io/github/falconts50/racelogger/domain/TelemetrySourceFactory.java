package io.github.falconts50.racelogger.domain;

import java.io.IOException;

public interface TelemetrySourceFactory {
    default String simulatorName() { return "Assetto Corsa Rally"; }
    boolean supported();
    TelemetrySource open() throws IOException;
}
