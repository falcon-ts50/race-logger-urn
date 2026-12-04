package io.github.falconts50.racelogger;

import io.github.falconts50.racelogger.domain.Simulator;
import io.github.falconts50.racelogger.domain.TelemetrySourceFactory;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(properties = {"race-logger.auto-record.enabled=false", "race-logger.auto-record.simulator=rally"})
class MeasurementSimulatorSelectionTest {
    @Autowired List<TelemetrySourceFactory> factories;

    @Test
    void rallyMeasurementHarnessOnlyProbesRally() {
        assertThat(factories).extracting(TelemetrySourceFactory::simulator).containsExactly(Simulator.RALLY);
    }
}
