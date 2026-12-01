package io.github.falconts50.racelogger.domain;

import java.io.IOException;

public interface TelemetrySourceFactory {
    boolean supported();
    TelemetrySource open() throws IOException;
}
