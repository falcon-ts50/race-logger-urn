package io.github.falconts50.racelogger.configuration;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.ConstructorBinding;
import org.springframework.boot.context.properties.bind.DefaultValue;

@ConfigurationProperties("race-logger.auto-record")
public record AutoRecordingSettings(boolean enabled, int pollIntervalMillis, int startDelayMillis,
                                    @DefaultValue("AUTO") SimulatorSelection simulator) {
    public enum SimulatorSelection { AUTO, RALLY }

    public AutoRecordingSettings(boolean enabled, int pollIntervalMillis, int startDelayMillis) {
        this(enabled, pollIntervalMillis, startDelayMillis, SimulatorSelection.AUTO);
    }

    @ConstructorBinding
    public AutoRecordingSettings {
        if (pollIntervalMillis < 20 || pollIntervalMillis > 1000) {
            throw new IllegalArgumentException("Auto-record poll interval must be 20..1000 ms");
        }
        if (startDelayMillis < 100 || startDelayMillis > 5000) {
            throw new IllegalArgumentException("Auto-record start delay must be 100..5000 ms");
        }
    }
}
