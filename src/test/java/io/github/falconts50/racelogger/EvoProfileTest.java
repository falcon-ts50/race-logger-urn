package io.github.falconts50.racelogger;

import io.github.falconts50.racelogger.application.RecordingService;
import io.github.falconts50.racelogger.application.measurement.ProbeRecorder;
import io.github.falconts50.racelogger.web.MeasurementController;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

@ActiveProfiles("evo")
@SpringBootTest(properties = {"race-logger.auto-record.enabled=false",
        "race-logger.probe.enabled=true", "race-logger.channels.enabled=true"})
class EvoProfileTest {
    @Autowired RecordingService recording;
    @Autowired MeasurementController measurements;
    @Autowired ProbeRecorder probes;

    @Test
    void evoNeverOpensRallyPagesEvenWhenMeasurementFlagsArePassed() {
        assertThat(recording.simulatorName()).isEqualTo("Assetto Corsa EVO");
        assertThat(measurements.status().probeEnabled()).isFalse();
        assertThat(measurements.status().compactEnabled()).isFalse();
        assertThat(probes.status().state()).isEqualTo("DISABLED");
        assertThat(probes.open(UUID.randomUUID())).isNull();
    }
}
