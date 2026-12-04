package io.github.falconts50.racelogger;

import io.github.falconts50.racelogger.configuration.CaptureSettings;
import io.github.falconts50.racelogger.configuration.ChannelsSettings;
import io.github.falconts50.racelogger.configuration.ProbeSettings;
import io.github.falconts50.racelogger.configuration.AutoRecordingSettings;
import io.github.falconts50.racelogger.configuration.BrowserSettings;
import io.github.falconts50.racelogger.configuration.DesktopSettings;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.autoconfigure.SpringBootApplication;

@SpringBootApplication
@EnableConfigurationProperties({CaptureSettings.class, AutoRecordingSettings.class, DesktopSettings.class, BrowserSettings.class, ProbeSettings.class, ChannelsSettings.class})
public class RaceLoggerApplication {
    public static void main(String[] args) {
        SpringApplication.run(RaceLoggerApplication.class, args);
    }
}
