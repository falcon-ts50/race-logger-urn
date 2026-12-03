package io.github.falconts50.racelogger.domain;

import java.io.IOException;

/** The simulator source is temporarily absent; waiting for a later session may succeed. */
public final class TelemetryUnavailableException extends IOException {
    public TelemetryUnavailableException(String message) {
        super(message);
    }

    public TelemetryUnavailableException(String message, Throwable cause) {
        super(message, cause);
    }
}
