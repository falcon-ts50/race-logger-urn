package io.github.falconts50.racelogger.infrastructure.simulator.acr;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.DisabledOnOs;
import org.junit.jupiter.api.condition.OS;

import java.io.IOException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AcrProbeSourceFactoryTest {
    @Test
    void constructingTheSpringComponentDoesNotRequireKernel32() {
        assertThat(new AcrProbeSourceFactory()).isNotNull();
    }

    @Test
    @DisabledOnOs(OS.WINDOWS)
    void unsupportedOperatingSystemFailsBeforeLoadingWindowsNativeCode() {
        assertThatThrownBy(() -> new AcrProbeSourceFactory().open())
                .isExactlyInstanceOf(IOException.class).hasMessageContaining("Windows x64");
    }
}
