package io.github.falconts50.racelogger.application.diagnostics;

public record CaptureDiagnostics(String timerMode, long requestedWaitNanos, long capturedSamples,
                                 long queueDrops, int queueCapacity, int queueHighWater,
                                 TimingSummary waitTiming, TimingSummary readTiming,
                                 TimingSummary sampleIntervalTiming, TimingSummary writeTiming) {
    public static CaptureDiagnostics empty() {
        var empty = TimingSummary.empty();
        return new CaptureDiagnostics("NOT_STARTED", 0, 0, 0, 0, 0, empty, empty, empty, empty);
    }
}
