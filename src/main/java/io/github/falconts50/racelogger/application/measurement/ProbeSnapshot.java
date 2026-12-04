package io.github.falconts50.racelogger.application.measurement;

/**
 * An owned byte-array copy. Transfer it to the writer without modifying its contents.
 * Equal packet IDs are a consistency hint, not a simulator-provided atomic snapshot.
 */
public record ProbeSnapshot(String page, long readStartedNanos, long readFinishedNanos,
                            int packetBefore, int packetAfter, boolean packetStable, byte[] bytes) {
}
