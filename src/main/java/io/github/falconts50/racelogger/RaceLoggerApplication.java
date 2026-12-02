package io.github.falconts50.racelogger;

import io.github.falconts50.racelogger.configuration.CaptureSettings;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.autoconfigure.SpringBootApplication;

@SpringBootApplication
@EnableConfigurationProperties(CaptureSettings.class)
public class RaceLoggerApplication {
    public static void main(String[] args) {
        SpringApplication.run(RaceLoggerApplication.class, args);
    }
}
