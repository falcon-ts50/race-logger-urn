package io.github.falconts50.racelogger.infrastructure.mobile;

import tools.jackson.databind.JsonNode;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** Independent channel clocks. Never coerce mobile measurements into simulator frames. */
public record MobileSession(Summary info, JsonNode manifest, JsonNode diagnostics,
                            List<Channel> channels, List<Event> events) {
    public record Summary(UUID id, String sessionId, Instant startedAt, String platform, String car, String track,
                          String tyreModel, boolean testFixture, boolean interrupted, double durationSeconds, int sampleCount) { }

    public record Channel(String id, String sourceId, String semanticId, String label, String unit, String stream,
                          String valueKind, double nominalRateHz, String coordinateFrame, List<Sample> samples) { }

    /** Value is either a finite Double or a Boolean. Source clock is identified by the channel's source. */
    public record Sample(long timeUs, long sourceTimeUs, long receivedTimeUs, Object value, String quality) { }
    public record Event(long timeUs, String kind, String sourceId, String state, String detail) { }
}
