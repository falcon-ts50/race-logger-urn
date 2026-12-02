package io.github.falconts50.racelogger.infrastructure.browser;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.URI;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

class BrowserOpenerTest {
    private static final URI URL = URI.create("http://127.0.0.1:49152/");

    @Test
    void prefersExplicitExecutableAndSupportsBothWindowsInstallScopesWithoutDuplicates() {
        var paths = BrowserOpener.chromeCandidates("Windows 11", Map.of(
                "localappdata", "user data", "ProgramW6432", "program files",
                "ProgramFiles", "program files", "ProgramFiles(x86)", "program files x86"),
                "custom chrome/chrome.exe");
        assertThat(paths).containsExactly(Path.of("custom chrome/chrome.exe"),
                Path.of("user data", "Google", "Chrome", "Application", "chrome.exe"),
                Path.of("program files", "Google", "Chrome", "Application", "chrome.exe"),
                Path.of("program files x86", "Google", "Chrome", "Application", "chrome.exe"));
    }

    @Test
    void keepsExecutableWithSpacesAndActualServerPortAsSeparateArguments() {
        Path executable = Path.of("Program Files", "Google", "Chrome", "Application", "chrome.exe");
        assertThat(BrowserOpener.chromeCommand(executable, URL))
                .containsExactly(executable.toString(), "--new-tab", "http://127.0.0.1:49152/");
    }

    @Test
    void opensFirstUsableChromeAndDoesNotAlsoOpenDefaultBrowser() {
        Path first = Path.of("missing.exe");
        Path second = Path.of("chrome.exe");
        var attempted = new ArrayList<Path>();
        var platform = new BrowserOpener.BrowserPlatform() {
            @Override
            public boolean openChrome(Path executable, URI url) {
                assertThat(url).isEqualTo(URL);
                attempted.add(executable);
                return executable.equals(second);
            }
            @Override
            public boolean openDefault(URI url) {
                throw new AssertionError("Chrome opened; a second browser must not open");
            }
        };
        new BrowserOpener(platform).open(URL, List.of(first, second));
        assertThat(attempted).containsExactly(first, second);
    }

    @Test
    void chromeFailureFallsBackAndMissingDesktopDoesNotPreventServerStartup() {
        Path chrome = Path.of("chrome.exe");
        var fallbackAttempted = new AtomicBoolean();
        var platform = new BrowserOpener.BrowserPlatform() {
            @Override
            public boolean openChrome(Path executable, URI url) throws IOException {
                throw new IOException("Launch denied");
            }
            @Override
            public boolean openDefault(URI url) {
                fallbackAttempted.set(true);
                throw new UnsupportedOperationException("Headless");
            }
        };
        assertThatCode(() -> new BrowserOpener(platform).open(URL, List.of(chrome))).doesNotThrowAnyException();
        assertThat(fallbackAttempted).isTrue();
    }

    @Test
    void otherPlatformsUseDefaultBrowserUnlessExecutableIsConfigured() {
        assertThat(BrowserOpener.chromeCandidates("Linux", Map.of("ProgramFiles", "unexpected"), ""))
                .isEmpty();
        assertThat(BrowserOpener.chromeCandidates("Linux", Map.of(), "/opt/google/chrome/chrome"))
                .containsExactly(Path.of("/opt/google/chrome/chrome"));
    }
}
