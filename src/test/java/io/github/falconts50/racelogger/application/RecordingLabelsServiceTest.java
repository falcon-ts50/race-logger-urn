package io.github.falconts50.racelogger.application;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class RecordingLabelsServiceTest {
    @Test
    void normalizesExplicitOverridesAndKeepsExistingSnapshotsImmutable() {
        var service = new RecordingLabelsService();
        var original = service.current();
        service.update(new RecordingLabelsService.Labels("  Турини / СУ 1  ", "  Test car  "));
        assertThat(original.track()).isEmpty();
        assertThat(service.current()).isEqualTo(new RecordingLabelsService.Labels("Турини / СУ 1", "Test car"));
        assertThat(new RecordingLabelsService().current()).isEqualTo(original);
        service.update(new RecordingLabelsService.Labels(null, "  "));
        assertThat(service.current()).isEqualTo(original);
    }

    @Test
    void rejectsUnboundedOrInvisibleLabels() {
        assertThatThrownBy(() -> new RecordingLabelsService.Labels("x".repeat(129), ""))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new RecordingLabelsService.Labels("line\ntrack", ""))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new RecordingLabelsService.Labels("", "car\u202eexe"))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
