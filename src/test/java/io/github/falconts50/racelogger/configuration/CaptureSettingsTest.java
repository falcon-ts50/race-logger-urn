package io.github.falconts50.racelogger.configuration;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class CaptureSettingsTest {
    @Test
    void suppliesTheDefaultResumeConfirmationForExistingCallers() {
        assertThat(new CaptureSettings(CaptureSettings.TimerMode.AUTO, 500, 8192, 5)
                .resumeConfirmationMillis()).isEqualTo(300);
    }

    @Test
    void boundsResumeConfirmationIndependentlyOfWhetherEndDetectionIsEnabled() {
        assertThat(new CaptureSettings(CaptureSettings.TimerMode.AUTO, 500, 8192, 5, 20)
                .resumeConfirmationMillis()).isEqualTo(20);
        assertThat(new CaptureSettings(CaptureSettings.TimerMode.AUTO, 500, 8192, 0, 5000)
                .resumeConfirmationMillis()).isEqualTo(5000);
        for (int invalid : new int[] {0, 19, 5001}) {
            assertThatThrownBy(() -> new CaptureSettings(CaptureSettings.TimerMode.AUTO, 500, 8192, 0, invalid))
                    .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("Resume confirmation");
        }
    }
}
