package io.github.falconts50.racelogger.application.diagnostics;

import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;

class TimingAccumulatorTest {
    @Test
    void countsSamplesAndApproximatesPercentilesWithoutUnboundedStorage() {
        var accumulator = new TimingAccumulator();
        assertThat(accumulator.snapshot()).isEqualTo(TimingSummary.empty());
        for (int i = 0; i < 99; i++) accumulator.add(500_000);
        accumulator.add(150_000_000);
        var summary = accumulator.snapshot();
        assertThat(summary.count()).isEqualTo(100);
        assertThat(summary.meanNanos()).isEqualTo(1_995_000.0);
        assertThat(summary.p50Nanos()).isBetween(500_000L, 600_000L);
        assertThat(summary.p99Nanos()).isBetween(500_000L, 600_000L);
        assertThat(summary.maxNanos()).isEqualTo(150_000_000);
    }
}
