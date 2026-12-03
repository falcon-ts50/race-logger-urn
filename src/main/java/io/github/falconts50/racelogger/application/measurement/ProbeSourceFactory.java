package io.github.falconts50.racelogger.application.measurement;

import java.io.IOException;

public interface ProbeSourceFactory {
    ProbeSource open() throws IOException;
}
