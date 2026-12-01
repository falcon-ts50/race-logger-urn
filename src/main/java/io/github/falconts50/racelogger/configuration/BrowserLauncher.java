package io.github.falconts50.racelogger.configuration;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

import java.awt.Desktop;
import java.net.URI;

@Component
public final class BrowserLauncher {
    private static final Logger log = LoggerFactory.getLogger(BrowserLauncher.class);

    @EventListener
    public void ready(ApplicationReadyEvent event) {
        var env = event.getApplicationContext().getEnvironment();
        String port = env.getProperty("local.server.port", env.getProperty("server.port", "8080"));
        String url = "http://127.0.0.1:" + port + "/";
        log.info("Race Logger UI: {}", url);
        if (!env.getProperty("race-logger.open-browser", Boolean.class, false)) return;
        Thread.ofPlatform().daemon().name("browser-launcher").start(() -> {
            try {
                if (Desktop.isDesktopSupported() && Desktop.getDesktop().isSupported(Desktop.Action.BROWSE)) {
                    Desktop.getDesktop().browse(URI.create(url));
                } else {
                    log.info("Open the UI manually: {}", url);
                }
            } catch (Exception failure) {
                log.warn("Cannot open browser automatically; open {}", url, failure);
            }
        });
    }
}
