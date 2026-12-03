package io.github.falconts50.racelogger.application.desktop;

import io.github.falconts50.racelogger.configuration.DesktopSettings;

import java.time.Duration;
import java.util.HashSet;
import java.util.Set;

/** Connection ownership and monotonic deadlines; no dependency on browser JavaScript timers. */
final class DesktopLifetime {
    enum ShutdownReason { LAST_PAGE_CLOSED, NO_PAGE_CONNECTED, USER_REQUEST, APPLICATION_STOPPING }

    private final boolean enabled;
    private final long closeGraceNanos;
    private final long startupTimeoutNanos;
    private final Set<String> pages = new HashSet<>();
    private boolean started;
    private boolean connectedOnce;
    private long startedAt;
    private long emptySince;
    private ShutdownReason reason;

    DesktopLifetime(DesktopSettings settings) {
        enabled = settings.enabled();
        closeGraceNanos = Duration.ofSeconds(settings.closeGraceSeconds()).toNanos();
        startupTimeoutNanos = Duration.ofSeconds(settings.startupTimeoutSeconds()).toNanos();
    }

    synchronized boolean start(long now) {
        if (started || reason != null) return false;
        started = true;
        startedAt = now;
        return true;
    }

    synchronized boolean connect(String id) {
        if (reason != null) return false;
        connectedOnce = true;
        pages.add(id);
        return true;
    }

    synchronized void disconnect(String id, long now) {
        if (pages.remove(id) && pages.isEmpty()) emptySince = now;
    }

    /** Claim shutdown atomically with checking the last page, so a reconnect cannot race it. */
    synchronized ShutdownReason expire(long now) {
        if (!enabled || !started || reason != null || !pages.isEmpty()) return null;
        boolean expired = connectedOnce ? now - emptySince >= closeGraceNanos
                : now - startedAt >= startupTimeoutNanos;
        if (!expired) return null;
        reason = connectedOnce ? ShutdownReason.LAST_PAGE_CLOSED : ShutdownReason.NO_PAGE_CONNECTED;
        return reason;
    }

    synchronized boolean requestShutdown(ShutdownReason requested) {
        if (reason != null) return false;
        reason = requested;
        return true;
    }

    synchronized ShutdownReason reason() { return reason; }
    synchronized int openPages() { return pages.size(); }
}
