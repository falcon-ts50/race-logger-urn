package io.github.falconts50.racelogger.infrastructure.simulator.acr;

import io.github.falconts50.racelogger.domain.TelemetryFrame;
import io.github.falconts50.racelogger.domain.TelemetrySource;
import io.github.falconts50.racelogger.domain.TelemetrySourceFactory;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.lang.foreign.MemorySegment;
import java.lang.invoke.VarHandle;
import java.util.Locale;

@Component
public final class AcrTelemetrySourceFactory implements TelemetrySourceFactory {
    @Override
    public boolean supported() {
        String os = System.getProperty("os.name").toLowerCase(Locale.ROOT);
        String arch = System.getProperty("os.arch").toLowerCase(Locale.ROOT);
        return os.startsWith("windows") && (arch.equals("amd64") || arch.equals("x86_64"));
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
