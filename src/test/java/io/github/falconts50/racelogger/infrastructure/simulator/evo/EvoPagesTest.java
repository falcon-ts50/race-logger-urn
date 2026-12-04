package io.github.falconts50.racelogger.infrastructure.simulator.evo;

import io.github.falconts50.racelogger.domain.SessionMetadata;
import io.github.falconts50.racelogger.domain.TelemetryFrame;
import org.junit.jupiter.api.Test;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;

import static org.assertj.core.api.Assertions.assertThat;

class EvoPagesTest {
    private static final ValueLayout.OfInt INT = ValueLayout.JAVA_INT.withOrder(ByteOrder.LITTLE_ENDIAN);
    private static final ValueLayout.OfFloat FLOAT = ValueLayout.JAVA_FLOAT.withOrder(ByteOrder.LITTLE_ENDIAN);

    @Test
    void readsSignedPhysicsChannelsOnlyWhileGraphicsReportsLiveDriving() {
        try (var arena = Arena.ofConfined()) {
            var physics = arena.allocate(120, 4);
            physics.set(INT, 0, -2);
            physics.set(FLOAT, 4, .25f);
            physics.set(FLOAT, 8, .5f);
            physics.set(FLOAT, 12, 23);
            physics.set(INT, 16, 4);
            physics.set(INT, 20, 6500);
            physics.set(FLOAT, 24, -.5f);
            physics.set(FLOAT, 28, 138);
            physics.set(FLOAT, 104, -10);
            physics.set(FLOAT, 108, 20);
            physics.set(FLOAT, 112, 30);
            physics.set(FLOAT, 116, 40);

            var graphics = arena.allocate(8, 4);
            graphics.set(INT, 4, 2);
            assertThat(EvoPages.read(physics.asReadOnly(), graphics.asReadOnly())).isEqualTo(
                    new TelemetryFrame(-2, .25f, .5f, 23, 4, 6500, -.5f, 138,
                            new TelemetryFrame.WheelSpeeds(-10, 20, 30, 40)));
            for (int state : new int[]{0, 1, 3, 99}) {
                graphics.set(INT, 4, state);
                assertThat(EvoPages.read(physics, graphics)).as("graphics status %d", state).isNull();
            }
        }
    }

    @Test
    void acceptsTerminatedUtf8TrackAndRejectsIncompleteAndMalformedLabels() {
        byte[] bytes = new byte[169];
        byte[] track = "Nürburgring".getBytes(StandardCharsets.UTF_8);
        System.arraycopy(track, 0, bytes, 136, track.length);
        assertThat(EvoPages.metadata(MemorySegment.ofArray(bytes)))
                .isEqualTo(SessionMetadata.fromSimulator("Nürburgring", ""));
        assertThat(EvoPages.metadata(MemorySegment.ofArray(bytes).asSlice(0, 168)))
                .isEqualTo(SessionMetadata.unknown());
        Arrays.fill(bytes, 136, 169, (byte)'x');
        assertThat(EvoPages.metadata(MemorySegment.ofArray(bytes))).isEqualTo(SessionMetadata.unknown());
        bytes[137] = 0;
        bytes[136] = (byte) 0xff;
        assertThat(EvoPages.metadata(MemorySegment.ofArray(bytes))).isEqualTo(SessionMetadata.unknown());
    }
}
