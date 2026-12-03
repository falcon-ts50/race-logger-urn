package io.github.falconts50.racelogger.configuration;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/** Opt-in exploratory acquisition. These limits do not change the main telemetry recorder. */
@ConfigurationProperties("race-logger.probe")
public record ProbeSettings(@DefaultValue("false") boolean enabled,
                            @DefaultValue("20") int intervalMillis,
                            @DefaultValue("300") int maxSeconds,
                            @DefaultValue("30000") int maxSnapshots) {
    public ProbeSettings {
        if (intervalMillis < 5 || intervalMillis > 1000)
            throw new IllegalArgumentException("Probe interval must be 5..1000 milliseconds");
        if (maxSeconds < 10 || maxSeconds > 1800)
            throw new IllegalArgumentException("Probe duration must be 10..1800 seconds");
        if (maxSnapshots < 2 || maxSnapshots > 200000)
            throw new IllegalArgumentException("Probe snapshot limit must be 2..200000");
    }
}
