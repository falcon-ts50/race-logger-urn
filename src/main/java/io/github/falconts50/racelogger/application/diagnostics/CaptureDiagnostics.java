package io.github.falconts50.racelogger.application.diagnostics;

public record CaptureDiagnostics(String timerMode, long requestedWaitNanos, long capturedSamples,
                                 long queueDrops, int queueCapacity, int queueHighWater,
                                 TimingSummary waitTiming, TimingSummary readTiming,
                                 TimingSummary sampleIntervalTiming, TimingSummary writeTiming,
                                 ZeroPhysics zeroPhysics) {
    /** Times are relative to the CSV start. Absent for older files and non-EVO recordings. */
    public record ZeroPhysics(long frames, int sustainedRuns, long longestStartNanos, long longestDurationNanos) { }

    public CaptureDiagnostics(String timerMode, long requestedWaitNanos, long capturedSamples,
                              long queueDrops, int queueCapacity, int queueHighWater,
                              TimingSummary waitTiming, TimingSummary readTiming,
                              TimingSummary sampleIntervalTiming, TimingSummary writeTiming) {
        this(timerMode, requestedWaitNanos, capturedSamples, queueDrops, queueCapacity, queueHighWater,
                waitTiming, readTiming, sampleIntervalTiming, writeTiming, null);
    }

    public static CaptureDiagnostics empty() {
        var empty = TimingSummary.empty();
        return new CaptureDiagnostics("NOT_STARTED", 0, 0, 0, 0, 0, empty, empty, empty, empty);
    }
}
