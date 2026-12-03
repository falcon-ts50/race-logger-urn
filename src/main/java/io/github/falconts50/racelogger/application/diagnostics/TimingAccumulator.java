package io.github.falconts50.racelogger.application.diagnostics;

/** Single-thread-owned, fixed-size histogram. No allocation per observation. */
public final class TimingAccumulator {
    private static final long BUCKET_NANOS = 100_000;
    private final long[] histogram = new long[1001]; // 100 us bins up to 100 ms; final overflow bin.
    private long count, total, max;

    public void add(long nanos) {
        nanos = Math.max(0, nanos);
        count++;
        total += nanos;
        max = Math.max(max, nanos);
        histogram[(int) Math.min(nanos / BUCKET_NANOS, histogram.length - 1)]++;
    }

    public TimingSummary snapshot() {
        if (count == 0) return TimingSummary.empty();
        return new TimingSummary(count, (double) total / count, percentile(.50),
                percentile(.95), percentile(.99), max);
    }

    private long percentile(double quantile) {
        long rank = (long) Math.ceil(count * quantile);
        long cumulative = 0;
        for (int i = 0; i < histogram.length; i++) {
            cumulative += histogram[i];
            if (cumulative >= rank)
                return i == histogram.length - 1 ? max : Math.min(max, (i + 1L) * BUCKET_NANOS);
        }
        return max;
    }
}
