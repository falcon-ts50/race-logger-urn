package io.github.falconts50.racelogger.configuration;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/** Standard analytical sidecar. The game build label is supplied by the user when known. */
@ConfigurationProperties("race-logger.channels")
public record ChannelsSettings(@DefaultValue("true") boolean enabled, @DefaultValue("20") int intervalMillis,
                               String gameBuild) {
    public ChannelsSettings {
        if (intervalMillis < 5 || intervalMillis > 50)
            throw new IllegalArgumentException("Channel interval must be 5..50 milliseconds");
        gameBuild = gameBuild == null || gameBuild.isBlank() ? null : gameBuild.strip();
    }
}
