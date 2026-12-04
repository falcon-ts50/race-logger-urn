package io.github.falconts50.racelogger.infrastructure.simulator.evo;

import io.github.falconts50.racelogger.domain.SessionMetadata;
import io.github.falconts50.racelogger.domain.TelemetryFrame;
import io.github.falconts50.racelogger.domain.TelemetrySource;
import io.github.falconts50.racelogger.domain.TelemetrySourceFactory;
import io.github.falconts50.racelogger.domain.TelemetryUnavailableException;
import io.github.falconts50.racelogger.infrastructure.simulator.WindowsMapping;
import io.github.falconts50.racelogger.infrastructure.simulator.WindowsPlatform;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

import java.io.IOException;

@Component
@Profile("evo")
@Slf4j
public final class EvoTelemetrySourceFactory implements TelemetrySourceFactory {
    @Override public String simulatorName() { return "Assetto Corsa EVO"; }
    @Override public boolean supported() { return WindowsPlatform.isX64(); }

    @Override public TelemetrySource open() throws IOException {
        if (!supported()) throw new IOException("Assetto Corsa EVO shared memory requires Windows x64");
        try {
            var graphics = WindowsMapping.open("Local\\acevo_pmf_graphics", EvoPages.GRAPHICS_SIZE);
            try {
                if (!EvoPages.live(graphics.data()))
                    throw new TelemetryUnavailableException("Waiting for a live Assetto Corsa EVO session");
                return new EvoSource(WindowsMapping.open("Local\\acevo_pmf_physics", EvoPages.PHYSICS_SIZE), graphics);
            } catch (Throwable failure) {
                try { graphics.close(); }
                catch (Throwable cleanup) { failure.addSuppressed(cleanup); }
                throw failure;
            }
        } catch (IOException | Error failure) {
            throw failure;
        } catch (Throwable failure) {
            throw new IOException("Cannot initialize Assetto Corsa EVO telemetry mappings", failure);
        }
    }

    private record EvoSource(WindowsMapping physics, WindowsMapping graphics) implements TelemetrySource {
        @Override public SessionState sessionState() {
            return EvoPages.live(graphics.data()) ? SessionState.LIVE : SessionState.INACTIVE;
        }

        @Override public TelemetryFrame read() { return EvoPages.read(physics.data(), graphics.data()); }

        @Override public SessionMetadata metadata() {
            try (var metadata = WindowsMapping.open("Local\\acevo_pmf_static", EvoPages.STATIC_SIZE)) {
                return EvoPages.metadata(metadata.data());
            } catch (VirtualMachineError | ThreadDeath fatal) {
                throw fatal;
            } catch (Throwable unavailable) {
                log.debug("Optional Assetto Corsa EVO track name is unavailable", unavailable);
                return SessionMetadata.unknown();
            }
        }

        @Override public void close() throws IOException {
            try (graphics) {
                physics.close();
            }
        }
    }
}
