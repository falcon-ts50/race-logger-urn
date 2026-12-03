package io.github.falconts50.racelogger.application.diagnostics;

/** Approximate percentile upper bounds in nanoseconds; mean and max are measured. */
public record TimingSummary(long count, double meanNanos, long p50Nanos, long p95Nanos,
                            long p99Nanos, long maxNanos) {
    public static TimingSummary empty() { return new TimingSummary(0, 0, 0, 0, 0, 0); }
}
