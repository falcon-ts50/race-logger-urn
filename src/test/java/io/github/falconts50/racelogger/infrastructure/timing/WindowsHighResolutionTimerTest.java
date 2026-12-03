package io.github.falconts50.racelogger.infrastructure.timing;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;

import static org.assertj.core.api.Assertions.assertThat;

@EnabledOnOs(OS.WINDOWS)
class WindowsHighResolutionTimerTest {
    @Test
    @Timeout(10)
    void opensArmsWaitsAndClosesActualWindowsTimer() throws Exception {
        // Verify FFM ABI and resource lifecycle, not scheduler precision on a shared CI runner.
        try (var timer = WindowsHighResolutionTimer.open(500_000)) {
            assertThat(timer.mode()).isEqualTo("WINDOWS_HIGH_RES");
            assertThat(timer.requestedNanos()).isEqualTo(500_000);
            for (int i = 0; i < 20; i++) {
                long start = System.nanoTime();
                timer.awaitNextPoll();
                assertThat(System.nanoTime() - start).isPositive();
            }
        }
    }
}
