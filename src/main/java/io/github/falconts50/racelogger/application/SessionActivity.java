package io.github.falconts50.racelogger.application;

import io.github.falconts50.racelogger.domain.TelemetryFrame;

/** Physics-only heuristic; not an authoritative simulator session or start-line flag. */
final class SessionActivity {
    private SessionActivity() { }

    static boolean isActive(TelemetryFrame frame) {
        return frame != null && Float.isFinite(frame.gas()) && Float.isFinite(frame.brake())
                && Float.isFinite(frame.fuel()) && Float.isFinite(frame.steeringRaw())
                && Float.isFinite(frame.speedKmh())
                && (frame.rpm() > 0 || frame.speedKmh() > .5f);
    }
}
