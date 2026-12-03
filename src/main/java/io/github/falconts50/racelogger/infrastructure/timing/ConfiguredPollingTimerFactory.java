package io.github.falconts50.racelogger.infrastructure.timing;

import io.github.falconts50.racelogger.application.timing.PollingTimer;
import io.github.falconts50.racelogger.application.timing.PollingTimerFactory;
import io.github.falconts50.racelogger.configuration.CaptureSettings;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.util.Locale;

@Component
@RequiredArgsConstructor
public final class ConfiguredPollingTimerFactory implements PollingTimerFactory {
    private final CaptureSettings settings;

    @Override
    public PollingTimer open() throws IOException {
        boolean windows = System.getProperty("os.name").toLowerCase(Locale.ROOT).startsWith("windows");
        return switch (settings.timer()) {
            case JAVA_PARK -> new JavaPollingTimer(settings.pollIntervalNanos());
            case AUTO -> windows ? WindowsHighResolutionTimer.open(settings.pollIntervalNanos())
                    : new JavaPollingTimer(settings.pollIntervalNanos());
            case WINDOWS_HIGH_RES -> {
                if (!windows) throw new IOException("WINDOWS_HIGH_RES requires Windows");
                yield WindowsHighResolutionTimer.open(settings.pollIntervalNanos());
            }
        };
    }
}
