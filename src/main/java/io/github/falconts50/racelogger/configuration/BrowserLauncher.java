package io.github.falconts50.racelogger.configuration;

import io.github.falconts50.racelogger.infrastructure.browser.BrowserOpener;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

import java.net.URI;

@Component
@Slf4j
@RequiredArgsConstructor
public final class BrowserLauncher {
    private final BrowserOpener browser;

    @EventListener
    public void ready(ApplicationReadyEvent event) {
        var env = event.getApplicationContext().getEnvironment();
        String port = env.getProperty("local.server.port", env.getProperty("server.port", "8080"));
        String url = "http://127.0.0.1:" + port + "/";
        log.info("Race Logger UI: {}", url);
        if (!env.getProperty("race-logger.open-browser", Boolean.class, false)) return;
        String chromeExecutable = env.getProperty("race-logger.chrome-executable", "");
        Thread.ofPlatform().daemon().name("browser-launcher").start(() -> {
            try {
                browser.open(URI.create(url), chromeExecutable);
            } catch (Exception failure) {
                log.warn("Cannot open browser automatically; open {}", url, failure);
            }
        });
    }
}
