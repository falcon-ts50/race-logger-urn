package io.github.falconts50.racelogger.domain;

import java.io.IOException;

public interface TelemetrySourceFactory {
    default Simulator simulator() { return Simulator.RALLY; }
    boolean supported();
    /** Idle detection may inspect a simulator that is still in its menus. */
    default TelemetrySource openProbe() throws IOException { return open(); }

    TelemetrySource open() throws IOException;
}
