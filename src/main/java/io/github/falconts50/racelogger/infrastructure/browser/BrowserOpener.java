package io.github.falconts50.racelogger.infrastructure.browser;

import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.awt.Desktop;
import java.io.IOException;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Opens Chrome without a shell or changes to the user's default browser. */
@Component
@Slf4j
public final class BrowserOpener {
    private final BrowserPlatform platform;

    public BrowserOpener() {
        this(new DesktopPlatform());
    }

    BrowserOpener(BrowserPlatform platform) {
        this.platform = platform;
    }

    public void open(URI url, String configuredExecutable) {
        open(url, chromeCandidates(System.getProperty("os.name", ""), System.getenv(), configuredExecutable));
    }

    void open(URI url, List<Path> chromeCandidates) {
        for (Path executable : chromeCandidates) {
            try {
                if (platform.openChrome(executable, url)) {
                    log.info("Opened race-logger-urn in Google Chrome: {}", url);
                    return;
                }
            } catch (IOException | RuntimeException failure) {
                log.warn("Cannot launch Chrome at {}: {}", executable, failure.toString());
            }
        }
        try {
            if (platform.openDefault(url)) {
                log.info("Google Chrome unavailable; opened the system browser: {}", url);
                return;
            }
        } catch (IOException | RuntimeException failure) {
            log.warn("Cannot open the system browser: {}", failure.toString());
        }
        log.warn("Open the race-logger-urn UI manually: {}", url);
    }

    static List<Path> chromeCandidates(String osName, Map<String, String> environment,
                                       String configuredExecutable) {
        var candidates = new LinkedHashSet<Path>();
        if (configuredExecutable != null && !configuredExecutable.isBlank()) {
            addCandidate(candidates, configuredExecutable.strip());
        }
        if (osName.toLowerCase(Locale.ROOT).startsWith("windows")) {
            for (String variable : List.of("LOCALAPPDATA", "ProgramW6432", "ProgramFiles", "ProgramFiles(x86)")) {
                String root = environment.entrySet().stream()
                        .filter(entry -> entry.getKey().equalsIgnoreCase(variable))
                        .map(Map.Entry::getValue).findFirst().orElse("");
                if (!root.isBlank()) {
                    try {
                        candidates.add(Path.of(root, "Google", "Chrome", "Application", "chrome.exe"));
                    } catch (InvalidPathException invalid) {
                        log.warn("Ignoring invalid {} directory", variable);
                    }
                }
            }
        }
        return new ArrayList<>(candidates);
    }

    private static void addCandidate(LinkedHashSet<Path> candidates, String executable) {
        try {
            candidates.add(Path.of(executable));
        } catch (InvalidPathException invalid) {
            log.warn("Invalid race-logger.chrome-executable; trying installed browsers");
        }
    }

    static List<String> chromeCommand(Path executable, URI url) {
        // The executable path and URL are distinct arguments, including paths with spaces.
        return List.of(executable.toString(), "--new-tab", url.toASCIIString());
    }

    interface BrowserPlatform {
        boolean openChrome(Path executable, URI url) throws IOException;
        boolean openDefault(URI url) throws IOException;
    }

    private static final class DesktopPlatform implements BrowserPlatform {
        @Override
        public boolean openChrome(Path executable, URI url) throws IOException {
            if (!Files.isRegularFile(executable)) return false;
            new ProcessBuilder(chromeCommand(executable, url))
                    .redirectInput(ProcessBuilder.Redirect.INHERIT)
                    .redirectOutput(ProcessBuilder.Redirect.DISCARD)
                    .redirectError(ProcessBuilder.Redirect.DISCARD)
                    .start();
            return true;
        }

        @Override
        public boolean openDefault(URI url) throws IOException {
            if (!Desktop.isDesktopSupported() || !Desktop.getDesktop().isSupported(Desktop.Action.BROWSE)) {
                return false;
            }
            Desktop.getDesktop().browse(url);
            return true;
        }
    }
}
