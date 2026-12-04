package io.github.falconts50.racelogger.configuration;

import io.github.falconts50.racelogger.infrastructure.browser.BrowserOpener;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.boot.web.server.context.WebServerApplicationContext;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

import java.net.URI;

@Component
@Slf4j
@RequiredArgsConstructor
public final class BrowserLauncher {
    private final BrowserOpener browser;
    private final BrowserSettings settings;

    @EventListener
    public void ready(ApplicationReadyEvent event) {
        if (!(event.getApplicationContext() instanceof WebServerApplicationContext webContext)) return;
        var server = webContext.getWebServer();
        if (server == null) return;

        // The bound port can differ from server.port when the OS chooses it.
        URI url = URI.create("http://127.0.0.1:" + server.getPort() + "/");
        log.info("race-logger-urn UI: {}", url);
        if (!settings.openBrowser()) return;
        Thread.ofPlatform().daemon().name("browser-launcher").start(() -> {
            try {
                browser.open(url, settings.chromeExecutable());
            } catch (Exception failure) {
                log.warn("Cannot open browser automatically; open {}", url, failure);
            }
        });
    }
}
