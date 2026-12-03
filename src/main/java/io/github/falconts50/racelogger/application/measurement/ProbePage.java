package io.github.falconts50.racelogger.application.measurement;

/** Mapping availability, not confirmation of a simulator layout or populated channels. */
public record ProbePage(String page, String mapping, long requestedBytes, boolean available, String error) {
}
