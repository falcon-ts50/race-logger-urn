package io.github.falconts50.racelogger.application.timing;

import java.io.IOException;

@FunctionalInterface
public interface PollingTimerFactory {
    PollingTimer open() throws IOException;
}
