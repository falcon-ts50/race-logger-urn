package io.github.falconts50.racelogger.infrastructure.simulator.acr;

import io.github.falconts50.racelogger.infrastructure.simulator.PhysicsPrefix;
import org.junit.jupiter.api.Test;
import java.lang.foreign.Arena;
import java.lang.foreign.ValueLayout;
import java.nio.ByteOrder;
import static org.assertj.core.api.Assertions.assertThat;

class PhysicsPrefixTest {
    @Test
    void decodesCandidateLittleEndianLayout() {
        var ints = ValueLayout.JAVA_INT.withOrder(ByteOrder.LITTLE_ENDIAN);
        var floats = ValueLayout.JAVA_FLOAT.withOrder(ByteOrder.LITTLE_ENDIAN);
        try (Arena arena = Arena.ofConfined()) {
            var m = arena.allocate(PhysicsPrefix.SIZE, 4);
            m.set(ints, 0, 42);
            m.set(floats, 4, .75f);
            m.set(floats, 8, .25f);
            m.set(floats, 12, 12.5f);
            m.set(ints, 16, 3);
            m.set(ints, 20, 6000);
            m.set(floats, 24, -.25f);
            m.set(floats, 28, 123.5f);
            var f = PhysicsPrefix.read(m, PhysicsPrefix.packetId(m));
            assertThat(f.packetId()).isEqualTo(42);
            assertThat(f.gas()).isEqualTo(.75f);
            assertThat(f.brake()).isEqualTo(.25f);
            assertThat(f.fuel()).isEqualTo(12.5f);
            assertThat(f.gearRaw()).isEqualTo(3);
            assertThat(f.rpm()).isEqualTo(6000);
            assertThat(f.steeringRaw()).isEqualTo(-.25f);
            assertThat(f.speedKmh()).isEqualTo(123.5f);
        }
    }
}
