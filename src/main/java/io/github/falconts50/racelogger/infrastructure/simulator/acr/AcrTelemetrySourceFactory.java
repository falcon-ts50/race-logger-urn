package io.github.falconts50.racelogger.infrastructure.simulator.acr;

import io.github.falconts50.racelogger.domain.SessionMetadata;
import io.github.falconts50.racelogger.domain.TelemetryFrame;
import io.github.falconts50.racelogger.domain.TelemetrySource;
import io.github.falconts50.racelogger.domain.TelemetrySourceFactory;
import io.github.falconts50.racelogger.infrastructure.simulator.PhysicsPrefix;
import io.github.falconts50.racelogger.infrastructure.simulator.WindowsMapping;
import io.github.falconts50.racelogger.infrastructure.simulator.WindowsPlatform;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.lang.foreign.MemorySegment;
import java.lang.invoke.VarHandle;

@Component
@Slf4j
public final class AcrTelemetrySourceFactory implements TelemetrySourceFactory {
    @Override
    public boolean supported() {
        return WindowsPlatform.isX64();
    }

    @Override
    public TelemetrySource open() throws IOException {
        if (!supported()) throw new IOException("AC Rally shared memory requires Windows x64");
        try {
            return new AcrSource(WindowsMapping.open("Local\\acpmf_physics", PhysicsPrefix.SIZE));
        } catch (IOException failure) {
            // Preserve temporary source absence separately from permission, ABI and other failures.
            throw failure;
        } catch (Throwable failure) {
            if (failure instanceof VirtualMachineError error) throw error;
            if (failure instanceof ThreadDeath death) throw death;
            throw new IOException("Cannot initialize AC Rally physics mapping", failure);
        }
    }

    private record AcrSource(WindowsMapping mapping) implements TelemetrySource {
        @Override public SessionMetadata metadata() {
            var labels = staticLabels().withSimulatorSteering(RallySteeringSettings.current());
            try (var graphics = WindowsMapping.open("Local\\acpmf_graphics", StaticMetadataPrefix.GRAPHICS_SIZE)) {
                return labels.withTyres(StaticMetadataPrefix.tyreName(graphics.data()), "", "");
            } catch (VirtualMachineError | ThreadDeath fatal) {
                throw fatal;
            } catch (Throwable unavailable) {
                log.debug("Optional Rally tyre name unavailable", unavailable);
                return labels;
            }
        }

        private static WindowsMapping openStaticMapping() throws Throwable {
            try {
                return WindowsMapping.open("Local\\acpmf_static", StaticMetadataPrefix.SIZE_WITH_NICKNAME);
            } catch (IOException unavailable) {
                // Older or shorter pages may still expose the track and car prefix.
                return WindowsMapping.open("Local\\acpmf_static", StaticMetadataPrefix.SIZE);
            }
        }

        private SessionMetadata staticLabels() {
            // Optional and owner-thread-only: do not retain this mapping or touch it in read().
            try (WindowsMapping metadata = openStaticMapping()) {
                SessionMetadata labels = StaticMetadataPrefix.read(metadata.data());
                if (labels.track().isEmpty() || labels.car().isEmpty())
                    log.debug("AC Rally static labels are absent, incomplete or invalid; using configured labels or unknown");
                return labels;
            } catch (Throwable failure) {
                if (failure instanceof VirtualMachineError error) throw error;
                if (failure instanceof ThreadDeath death) throw death;
                log.debug("Optional AC Rally static metadata is unavailable; continuing physics capture", failure);
                return SessionMetadata.unknown();
            }
        }

        @Override public TelemetryFrame read() {
            MemorySegment memory = mapping.data();
            int id = PhysicsPrefix.packetId(memory);
            TelemetryFrame frame = PhysicsPrefix.read(memory, id);
            VarHandle.fullFence();
            return PhysicsPrefix.packetId(memory) == id ? frame : null;
        }
        @Override public void close() throws IOException { mapping.close(); }
    }
}
