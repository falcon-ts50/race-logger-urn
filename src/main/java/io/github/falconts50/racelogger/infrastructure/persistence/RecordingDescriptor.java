package io.github.falconts50.racelogger.infrastructure.persistence;

import io.github.falconts50.racelogger.domain.SessionMetadata;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

/** Durable mapping between an API identity and the files belonging to one recording. */
public record RecordingDescriptor(UUID id, String fileName, String diagnosticsFileName, Instant createdAt,
                                  LocalDate recordingDate, int sequence, SessionMetadata metadata,
                                  boolean legacy) { }
