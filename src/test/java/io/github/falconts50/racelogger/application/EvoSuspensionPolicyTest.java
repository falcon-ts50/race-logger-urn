package io.github.falconts50.racelogger.application;

import io.github.falconts50.racelogger.domain.TelemetrySource.SessionState;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class EvoSuspensionPolicyTest {
    @Test
    void shortSetupVisitContinuesOneCsvButIdleMainMenuFinallyEndsIt() {
        var policy = new EvoSuspensionPolicy();
        long t = 10_000_000_000L;
        assertThat(policy.observe(SessionState.LIVE, t)).isTrue();
        assertThat(policy.observe(SessionState.MENU, t + 1)).isTrue();
        // A 38.68 s menu visit was actually recorded in the Spa Ford Mustang test.
        assertThat(policy.expired(t + 38_680_000_000L)).isFalse();
        assertThat(policy.expired(t + EvoSuspensionPolicy.MENU_IDLE_NANOS)).isFalse();
        assertThat(policy.expired(t + EvoSuspensionPolicy.MENU_IDLE_NANOS + 1)).isTrue();
        assertThat(policy.expiryMessage()).contains("120 seconds");

        // Returning to LIVE resets the idle clock, not the existing recording identity.
        assertThat(policy.observe(SessionState.LIVE, t + EvoSuspensionPolicy.MENU_IDLE_NANOS + 10)).isTrue();
        assertThat(policy.expired(t + EvoSuspensionPolicy.MENU_IDLE_NANOS * 4)).isFalse();
        assertThat(policy.observe(SessionState.MENU, t + EvoSuspensionPolicy.MENU_IDLE_NANOS * 4)).isTrue();
        assertThat(policy.expired(t + EvoSuspensionPolicy.MENU_IDLE_NANOS * 4 + 30_000_000_000L)).isFalse();
    }

    @Test
    void inSessionPauseKeepsLongerGraceAndTransitionsDoNotBorrowOldMenuClock() {
        var policy = new EvoSuspensionPolicy();
        assertThat(policy.observe(SessionState.MENU, 1_000L)).isTrue();
        assertThat(policy.observe(SessionState.MENU, 2_000L)).isFalse();
        assertThat(policy.observe(SessionState.SUSPENDED, EvoSuspensionPolicy.MENU_IDLE_NANOS - 10L)).isTrue();
        assertThat(policy.expired(EvoSuspensionPolicy.MENU_IDLE_NANOS + 10L)).isFalse();
        assertThat(policy.expired(EvoSuspensionPolicy.PAUSE_IDLE_NANOS - 11L)).isFalse();
        assertThat(policy.expired(EvoSuspensionPolicy.PAUSE_IDLE_NANOS
                + EvoSuspensionPolicy.MENU_IDLE_NANOS - 10L)).isTrue();
        assertThat(policy.expiryMessage()).contains("30 minutes");
        assertThat(policy.observe(SessionState.INACTIVE, EvoSuspensionPolicy.PAUSE_IDLE_NANOS * 2)).isTrue();
        assertThat(policy.expired(Long.MAX_VALUE)).isFalse();
    }
}
