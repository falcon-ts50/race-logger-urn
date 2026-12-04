package io.github.falconts50.racelogger.web;

import io.github.falconts50.racelogger.application.measurement.ProbeRecorder;
import io.github.falconts50.racelogger.application.RecordingService;
import io.github.falconts50.racelogger.domain.Simulator;
import io.github.falconts50.racelogger.configuration.ChannelsSettings;
import io.github.falconts50.racelogger.configuration.ProbeSettings;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequiredArgsConstructor
public final class MeasurementController {
    private final ProbeSettings settings;
    private final ChannelsSettings channels;
    private final ProbeRecorder probes;
    private final RecordingService recordings;

    public record Measurement(long processId, boolean probeEnabled, ProbeSettings settings, ProbeRecorder.Status status,
                              boolean compactEnabled, ChannelsSettings channelSettings) { }

    /** Lets the local harness verify the exact process before collecting metrics or requesting its shutdown. */
    @GetMapping("/api/measurement")
    public Measurement status() {
        boolean rallyChannels = recordings.activeSimulator() != Simulator.EVO;
        return new Measurement(ProcessHandle.current().pid(), rallyChannels && probes.rawEnabled(), settings,
                probes.status(), rallyChannels && probes.compactEnabled(), channels);
    }
}
