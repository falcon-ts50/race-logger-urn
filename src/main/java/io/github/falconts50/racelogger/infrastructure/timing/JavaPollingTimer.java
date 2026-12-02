package io.github.falconts50.racelogger.infrastructure.timing;

import io.github.falconts50.racelogger.application.timing.PollingTimer;

import java.util.concurrent.locks.LockSupport;

public record JavaPollingTimer(long requestedNanos) implements PollingTimer {
    public JavaPollingTimer {
        if (requestedNanos <= 0) throw new IllegalArgumentException("Positive wait required");
    }
    @Override public String mode() { return "JAVA_PARK"; }
    @Override public void awaitNextPoll() { LockSupport.parkNanos(requestedNanos); }
    @Override public void close() { }
}
