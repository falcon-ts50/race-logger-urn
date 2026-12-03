package io.github.falconts50.racelogger.configuration;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("race-logger")
public record BrowserSettings(boolean openBrowser, String chromeExecutable) {}
