package io.github.falconts50.racelogger.domain;

import java.io.IOException;

/** Owned by one collector thread, including open/read/close. */
public interface TelemetrySource extends AutoCloseable {
    /** Null denotes no consistent snapshot. */
    TelemetryFrame read() throws IOException;
    @Override void close() throws IOException;
}
