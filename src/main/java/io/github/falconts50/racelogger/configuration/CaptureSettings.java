package io.github.falconts50.racelogger.configuration;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("race-logger.capture")
public record CaptureSettings(TimerMode timer, int pollIntervalMicros, int queueCapacity,
                              int zeroFrameTimeoutSeconds) {
    public enum TimerMode { AUTO, WINDOWS_HIGH_RES, JAVA_PARK }

    public CaptureSettings {
        if (timer == null) throw new IllegalArgumentException("Capture timer mode is required");
        if (pollIntervalMicros < 100 || pollIntervalMicros > 10_000)
            throw new IllegalArgumentException("Poll interval must be 100..10000 microseconds");
        if (queueCapacity < 2 || queueCapacity > 65536 || Integer.bitCount(queueCapacity) != 1)
            throw new IllegalArgumentException("Queue capacity must be a power of two in 2..65536");
        if (zeroFrameTimeoutSeconds < 0 || zeroFrameTimeoutSeconds > 60)
            throw new IllegalArgumentException("Zero-frame timeout must be 0..60 seconds");
    }

    public long pollIntervalNanos() { return pollIntervalMicros * 1000L; }
}
