package io.github.falconts50.racelogger.application.timing;

import java.io.IOException;

/** Thread-confined relative one-shot wait; this is not a real-time guarantee. */
public interface PollingTimer extends AutoCloseable {
    String mode();
    long requestedNanos();
    void awaitNextPoll() throws IOException;
    @Override void close() throws IOException;
}
