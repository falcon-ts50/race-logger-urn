package io.github.falconts50.racelogger.infrastructure.simulator.evo;

import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;

/** Optional local player profile, sampled once before capture. See docs/RELEASE-1.0.2.md for sources. */
final class EvoDriverProfile {
    private static final JsonMapper JSON = JsonMapper.builder()
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
            .enable(DeserializationFeature.FAIL_ON_READING_DUP_TREE_KEY).build();
    private static final int MAX_BYTES = 64 * 1024;

    private EvoDriverProfile() {}

    static String nickname(Path home) {
        try {
            Path folder = home.resolve("Saved Games").resolve("ACE");
            // Do not fall back to a potentially stale identity after the game migrated its folder.
            if (Files.notExists(folder)) folder = home.resolve("Documents").resolve("ACE");
            Path profile = folder.resolve("local.driverdescriptor.json");
            if (!Files.isRegularFile(profile, LinkOption.NOFOLLOW_LINKS)) return "";
            try (var input = Files.newInputStream(profile, LinkOption.NOFOLLOW_LINKS)) {
                byte[] bytes = input.readNBytes(MAX_BYTES + 1);
                if (bytes.length > MAX_BYTES) return "";
                var value = JSON.readTree(bytes).get("nickname");
                // The public filename must never be inferred from real names or account identifiers.
                return value != null && value.isString() ? value.asString() : "";
            }
        } catch (IOException | RuntimeException ignored) {
            // Profile data and parser diagnostics may contain private information.
            return "";
        }
    }
}
