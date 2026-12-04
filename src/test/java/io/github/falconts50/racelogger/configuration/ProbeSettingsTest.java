package io.github.falconts50.racelogger.configuration;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ProbeSettingsTest {
    @Test
    void boundsDurationCadenceAndVolumeEvenWhenDisabled() {
        assertThatThrownBy(() -> new ProbeSettings(false, 0, 300, 30000)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new ProbeSettings(true, 1001, 300, 30000)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new ProbeSettings(true, 20, 1801, 30000)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new ProbeSettings(true, 20, 300, 200001)).isInstanceOf(IllegalArgumentException.class);
    }
}
