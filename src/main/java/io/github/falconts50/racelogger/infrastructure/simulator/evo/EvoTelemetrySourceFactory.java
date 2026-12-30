package io.github.falconts50.racelogger.infrastructure.simulator.evo;

import io.github.falconts50.racelogger.domain.SessionMetadata;
import io.github.falconts50.racelogger.domain.TelemetryFrame;
import io.github.falconts50.racelogger.domain.TelemetrySource;
import io.github.falconts50.racelogger.domain.TelemetrySourceFactory;
import io.github.falconts50.racelogger.domain.TelemetryUnavailableException;
import io.github.falconts50.racelogger.infrastructure.simulator.WindowsMapping;
import io.github.falconts50.racelogger.infrastructure.simulator.WindowsPlatform;
import lombok.extern.slf4j.Slf4j;
import io.github.falconts50.racelogger.domain.Simulator;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.file.Path;

@Component
@ConditionalOnProperty(name = "race-logger.auto-record.simulator", havingValue = "auto", matchIfMissing = true)
@Order(0) // An explicit LIVE session wins a simultaneous confirmation.
@Slf4j
public final class EvoTelemetrySourceFactory implements TelemetrySourceFactory {
    @Override public Simulator simulator() { return Simulator.EVO; }
    @Override public boolean supported() { return WindowsPlatform.isX64(); }

    @Override public TelemetrySource open() throws IOException { return open(true); }

    @Override public TelemetrySource openProbe() throws IOException { return open(false); }

    private TelemetrySource open(boolean requireLive) throws IOException {
        if (!supported()) throw new IOException("Assetto Corsa EVO shared memory requires Windows x64");
        try {
            var graphics = openGraphics();
            try {
                var lifetime = EvoProcessLifetime.attach();
                if (requireLive && !EvoPages.live(graphics.data()))
                    throw new TelemetryUnavailableException("Waiting for a live Assetto Corsa EVO session");
                if (requireLive && !lifetime.tracked())
                    log.warn("EVO process identity unavailable; exit detection uses telemetry watchdogs only");
                return new EvoSource(WindowsMapping.open("Local\\acevo_pmf_physics", EvoPages.PHYSICS_SIZE), graphics, lifetime);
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

    private static WindowsMapping openGraphics() throws Throwable {
        String name = "Local\\acevo_pmf_graphics";
        try {
            return WindowsMapping.open(name, EvoPages.GRAPHICS_SIZE);
        } catch (TelemetryUnavailableException absent) {
            throw absent;
        } catch (IOException extended) {
            // Older builds publish a shorter page. Request a bounded view of the known prefix.
            try {
                return WindowsMapping.open(name, EvoPages.LEGACY_GRAPHICS_SIZE);
            } catch (IOException legacy) {
                legacy.addSuppressed(extended);
                throw legacy;
            }
        }
    }

    private record EvoSource(WindowsMapping physics, WindowsMapping graphics, EvoProcessLifetime lifetime) implements TelemetrySource {
        @Override public SessionState sessionState() {
            // Our reader keeps the mapping alive after the publisher exits. Status bytes can remain
            // OFF, PAUSE or even LIVE forever; process exit takes precedence over those stale bytes.
            if (lifetime.ended()) return SessionState.INACTIVE;
            int state = EvoPages.graphicsStatus(graphics.data());
            return switch (state) {
                case 2 -> SessionState.LIVE;
                case 0, 1 -> SessionState.MENU;
                case 3 -> SessionState.SUSPENDED;
                default -> SessionState.INACTIVE; // Unknown status: do not hang forever.
            };
        }

        @Override public TelemetryFrame read() { return lifetime.ended() ? null : EvoPages.read(physics.data(), graphics.data()); }

        @Override public SessionMetadata metadata() {
            String home = System.getProperty("user.home");
            var labels = vehicleMetadata();
            return home == null || home.isBlank() ? labels : labels.withNickname(EvoDriverProfile.nickname(Path.of(home)));
        }

        private SessionMetadata vehicleMetadata() {
            try (var metadata = WindowsMapping.open("Local\\acevo_pmf_static", EvoPages.STATIC_SIZE)) {
                return EvoPages.metadata(metadata.data(), graphics.data());
            } catch (VirtualMachineError | ThreadDeath fatal) {
                throw fatal;
            } catch (Throwable unavailable) {
                log.debug("Optional Assetto Corsa EVO track name is unavailable", unavailable);
                return EvoPages.metadata(null, graphics.data());
            }
        }

        @Override public void close() throws IOException {
            try (graphics) {
                physics.close();
            }
        }
    }
}
