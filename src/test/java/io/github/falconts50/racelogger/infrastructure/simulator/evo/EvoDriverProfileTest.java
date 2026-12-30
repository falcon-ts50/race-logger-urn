package io.github.falconts50.racelogger.infrastructure.simulator.evo;

import io.github.falconts50.racelogger.domain.SessionMetadata;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;

class EvoDriverProfileTest {
    @TempDir Path home;

    private Path profile(String location) throws IOException {
        return Files.createDirectories(home.resolve(location).resolve("ACE")).resolve("local.driverdescriptor.json");
    }

    @Test void usesGameDisplayNameBeforeNicknameAndRespectsProfileMigration() throws IOException {
        assertEquals("", EvoDriverProfile.nickname(home));
        Files.writeString(profile("Documents"), "{\"nickname\":\"old\"}");
        assertEquals("old", EvoDriverProfile.nickname(home));
        Path current = profile("Saved Games");
        assertEquals("", EvoDriverProfile.nickname(home));
        Files.writeString(current, """
                {"first_name":"Example","last_name":"Surname","nickname":"Пилот 17","player_id":42}
                """);
        assertEquals("Example Surname", EvoDriverProfile.nickname(home));
        var live = SessionMetadata.fromSimulator("Imola", "Porsche").withNickname("Active Driver");
        assertEquals(live, EvoDriverProfile.fillMissingDriver(live, home));
        assertEquals("Example Surname", EvoDriverProfile.fillMissingDriver(live.withNickname(""), home).nickname());
        Files.writeString(current, "{\"first_name\":\"   \",\"nickname\":\"Пилот 17\"}");
        assertEquals("Пилот 17", EvoDriverProfile.nickname(home));
        Files.writeString(current, "{\"last_name\":\" Pilot \",\"player_id\":42}");
        assertEquals("Pilot", EvoDriverProfile.nickname(home));
        Files.writeString(current, "{\"nickname\":\"\"}");
        assertEquals("", EvoDriverProfile.nickname(home));
    }

    @Test void noSubstitutionOrCoercionForMissingMalformedOrPrivateData() throws IOException {
        Path current = profile("Saved Games");
        for (String data : new String[] {"", "{", "null", "{\"nickname\":42}", "{\"nickname\":null}",
                "{\"first_name\":42,\"last_name\":false,\"player_id\":\"C\"}",
                "{\"opponent\":{\"nickname\":\"D\"}}", "{\"nickname\":\"x\"} {}",
                "{\"nickname\":\"a\",\"nickname\":\"b\"}",
                "{\"nickname\":\"x\",\"pad\":\"" + "a".repeat(65536) + "\"}"}) {
            Files.writeString(current, data);
            assertEquals("", EvoDriverProfile.nickname(home));
        }
        Files.writeString(current, "{\"nickname\":\"one\\ntwo\"}");
        assertEquals("", SessionMetadata.unknown().withNickname(EvoDriverProfile.nickname(home)).nickname());
    }
}
