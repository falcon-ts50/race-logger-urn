package io.github.falconts50.racelogger.application;

import io.github.falconts50.racelogger.domain.TelemetrySource.SessionState;

import java.time.Duration;

/**
 * EVO can briefly leave LIVE while a driver visits setup. In contrast, prolonged
 * OFF/REPLAY is evidence that the outing is over, even if the game process stays alive
 * or process inspection is restricted. An actual PAUSE has a longer grace period.
 *
 * This is a conservative fallback, not an authoritative native game-session ID.
 */
final class EvoSuspensionPolicy {
    static final long MENU_IDLE_NANOS = Duration.ofSeconds(120).toNanos();
    static final long PAUSE_IDLE_NANOS = Duration.ofMinutes(30).toNanos();

    private SessionState last = SessionState.UNKNOWN;
    private long since;

    /** Returns true only on an actual transition; maintains state-specific grace periods. */
    boolean observe(SessionState state, long now) {
        if (state == last) return false;
        last = state;
        since = now;
        return true;
    }

    boolean expired(long now) {
        long allowed = switch (last) {
            case MENU -> MENU_IDLE_NANOS;
            case SUSPENDED -> PAUSE_IDLE_NANOS;
            default -> Long.MAX_VALUE;
        };
        return (last == SessionState.MENU || last == SessionState.SUSPENDED)
                && now - since >= allowed;
    }

    String expiryMessage() {
        return last == SessionState.MENU
                ? "EVO menu idle for 120 seconds; recording finalized"
                : "EVO remained paused for 30 minutes; recording finalized";
    }
}
