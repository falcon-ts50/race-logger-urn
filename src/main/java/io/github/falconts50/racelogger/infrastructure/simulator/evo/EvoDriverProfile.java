package io.github.falconts50.racelogger.infrastructure.simulator.evo;

import io.github.falconts50.racelogger.domain.SessionMetadata;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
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

    static String displayName(String first, String last) {
        return (part(first) + " " + part(last)).strip();
    }

    private static String part(String value) {
        return value.length() <= SessionMetadata.MAX_NICKNAME_LENGTH ? value.strip() : "";
    }

    private static String field(JsonNode profile, String key) {
        var value = profile.get(key);
        return value != null && value.isString() ? part(value.asString()) : "";
    }

    static SessionMetadata fillMissingDriver(SessionMetadata labels, Path home) {
        return labels.nickname().isEmpty() ? labels.withNickname(nickname(home)) : labels;
    }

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
                var profile = JSON.readTree(bytes);
                String driver = displayName(field(profile, "first_name"), field(profile, "last_name"));
                return driver.isEmpty() ? field(profile, "nickname") : driver;
            }
        } catch (IOException | RuntimeException ignored) {
            // Profile data and parser diagnostics may contain private information.
            return "";
        }
    }
}
