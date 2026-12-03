package io.github.falconts50.racelogger.configuration;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("race-logger.desktop")
public record DesktopSettings(boolean enabled, int closeGraceSeconds, int startupTimeoutSeconds) {
    public DesktopSettings {
        if (closeGraceSeconds < 1 || closeGraceSeconds > 300)
            throw new IllegalArgumentException("Desktop close grace must be 1..300 seconds");
        if (startupTimeoutSeconds < 1 || startupTimeoutSeconds > 600)
            throw new IllegalArgumentException("Desktop startup timeout must be 1..600 seconds");
    }
}
