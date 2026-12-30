package io.github.falconts50.racelogger.application;

import io.github.falconts50.racelogger.application.RecordingLabelsService.Labels;
import io.github.falconts50.racelogger.infrastructure.persistence.NicknameStore;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tools.jackson.databind.json.JsonMapper;

import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class RecordingLabelsServiceTest {
    @Test
    void normalizesExplicitOverridesAndKeepsExistingSnapshotsImmutable() {
        var service = new RecordingLabelsService();
        var original = service.current();
        service.update(new Labels("  Турини / СУ 1  ", "  Test car  "));
        assertThat(original.track()).isEmpty();
        assertThat(service.current()).isEqualTo(new Labels("Турини / СУ 1", "Test car", ""));
        assertThat(new RecordingLabelsService().current()).isEqualTo(original);
        service.update(new Labels(null, "  "));
        assertThat(service.current()).isEqualTo(original);
    }

    @Test
    void nicknameAlonePersistsAndLegacyClientsLeaveItUnchanged(@TempDir Path temp) throws Exception {
        var mapper = JsonMapper.builder().build();
        var store = new NicknameStore(temp.toString());
        var service = new RecordingLabelsService(store);
        assertThat(service.current().nickname()).isEmpty();
        var update = mapper.readValue("""
                {"track":"Imola","car":"Rennsport","nickname":"  Пилот 27  "}
                """, Labels.class);
        assertThat(service.update(update).nickname()).isEqualTo("Пилот 27");
        assertThat(mapper.writeValueAsString(service.current())).contains("\"nickname\":\"Пилот 27\"");
        var restarted = new RecordingLabelsService(store);
        assertThat(restarted.current()).isEqualTo(new Labels("", "", "Пилот 27"));
        var legacy = mapper.readValue("""
                {"track":"Spa","car":"Porsche"}
                """, Labels.class);
        assertThat(restarted.update(legacy)).isEqualTo(new Labels("Spa", "Porsche", "Пилот 27"));
        restarted.update(new Labels("", "", "Другой"));
        assertThat(new RecordingLabelsService(store).current().nickname()).isEqualTo("Другой");
        restarted.update(new Labels("", "", "  "));
        assertThat(new RecordingLabelsService(store).current().nickname()).isEmpty();
    }

    @Test
    void anUnavailablePreferenceDoesNotPreventTrackAndCarOverrides(@TempDir Path temp) throws Exception {
        Path file = temp.resolve(".race-logger-nickname");
        Files.writeString(file, "x".repeat(1024));
        var service = new RecordingLabelsService(new NicknameStore(temp.toString()));
        var saved = service.update(new Labels("Test track", "Test car", ""));
        assertThat(saved.nickname()).isEmpty();
        assertThatThrownBy(() -> service.update(new Labels("Other track", "", "Driver")))
                .isInstanceOf(UncheckedIOException.class);
        assertThat(service.current()).isEqualTo(saved);
        assertThat(Files.readString(file)).isEqualTo("x".repeat(1024));
    }

    @Test
    void nicknameUsesPrintableTextWithin32Utf16Units() {
        String limit = "🏁".repeat(16);
        assertThat(new Labels("", "", limit).nickname()).isEqualTo(limit);
        for (String invalid : new String[]{limit + "!", "bad\nname", "name\u202eexe", "\ud800"}) {
            assertThatThrownBy(() -> new Labels("", "", invalid)).isInstanceOf(IllegalArgumentException.class);
        }
    }

    @Test
    void rejectsUnboundedOrInvisibleLabels() {
        assertThatThrownBy(() -> new Labels("x".repeat(129), ""))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new Labels("line\ntrack", ""))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new Labels("", "car\u202eexe"))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
