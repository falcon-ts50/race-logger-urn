package io.github.falconts50.racelogger.configuration;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.ConstructorBinding;
import org.springframework.boot.context.properties.bind.DefaultValue;

@ConfigurationProperties("race-logger.capture")
public record CaptureSettings(TimerMode timer, int pollIntervalMicros, int queueCapacity,
                              int zeroFrameTimeoutSeconds, @DefaultValue("300") int resumeConfirmationMillis) {
    public enum TimerMode { AUTO, WINDOWS_HIGH_RES, JAVA_PARK }

    public CaptureSettings(TimerMode timer, int pollIntervalMicros, int queueCapacity, int zeroFrameTimeoutSeconds) {
        this(timer, pollIntervalMicros, queueCapacity, zeroFrameTimeoutSeconds, 300);
    }

    @ConstructorBinding
    public CaptureSettings {
        if (timer == null) throw new IllegalArgumentException("Capture timer mode is required");
        if (pollIntervalMicros < 100 || pollIntervalMicros > 10_000)
            throw new IllegalArgumentException("Poll interval must be 100..10000 microseconds");
        if (queueCapacity < 2 || queueCapacity > 65536 || Integer.bitCount(queueCapacity) != 1)
            throw new IllegalArgumentException("Queue capacity must be a power of two in 2..65536");
        if (zeroFrameTimeoutSeconds < 0 || zeroFrameTimeoutSeconds > 60)
            throw new IllegalArgumentException("Zero-frame timeout must be 0..60 seconds");
        if (resumeConfirmationMillis < 20 || resumeConfirmationMillis > 5000)
            throw new IllegalArgumentException("Resume confirmation must be 20..5000 milliseconds");
    }

    public long pollIntervalNanos() { return pollIntervalMicros * 1000L; }
}
