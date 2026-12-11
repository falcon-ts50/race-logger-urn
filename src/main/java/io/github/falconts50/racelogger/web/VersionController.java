package io.github.falconts50.racelogger.web;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.info.BuildProperties;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/** Reports the version actually packaged into this build, not a frontend constant. */
@RestController
public final class VersionController {
    private final String version;

    public VersionController(ObjectProvider<BuildProperties> build) {
        var properties = build.getIfAvailable();
        String detected = properties == null ? null : properties.getVersion();
        version = detected == null || detected.isBlank() ? "dev" : detected;
    }

    public record Version(String version) {}

    @GetMapping("/api/version")
    public Version version() {
        return new Version(version);
    }
}
