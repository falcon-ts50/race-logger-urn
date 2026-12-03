package io.github.falconts50.racelogger.application;

import io.github.falconts50.racelogger.infrastructure.browser.BrowserOpener;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import java.net.URI;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "race-logger.open-browser=true",
        "race-logger.chrome-executable=custom chrome/chrome.exe",
        "race-logger.auto-record.enabled=false"
})
class BrowserLauncherIntegrationTest {
    @LocalServerPort int actualPort;
    @MockitoBean BrowserOpener browser;

    @Test
    void launchesWithTheBoundServerPortAndConfiguredExecutable() {
        assertThat(actualPort).isPositive();
        verify(browser, timeout(5_000))
                .open(URI.create("http://127.0.0.1:" + actualPort + "/"), "custom chrome/chrome.exe");
    }
}
