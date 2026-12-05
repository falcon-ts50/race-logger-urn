package io.github.falconts50.racelogger.infrastructure.simulator.acr;

import io.github.falconts50.racelogger.infrastructure.simulator.PhysicsPrefix;
import org.junit.jupiter.api.Test;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.nio.ByteOrder;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class RawProbePageReaderTest {
    private static final ValueLayout.OfInt INT =
            ValueLayout.JAVA_INT.withOrder(ByteOrder.LITTLE_ENDIAN);

    @Test
    void keepsExactOwnedBytesAfterNativeMemoryChangesAndCloses() {
        byte[] expected = new byte[800];
        MemorySegment.ofArray(expected).set(ValueLayout.JAVA_INT_UNALIGNED.withOrder(ByteOrder.LITTLE_ENDIAN),
                0, -1);
        expected[799] = (byte) 0xA5;
        var clock = new AtomicLong(100);
        byte[] result;
        try (Arena arena = Arena.ofConfined()) {
            var memory = arena.allocate(804, 4);
            MemorySegment.copy(MemorySegment.ofArray(expected), 0, memory, 0, 800);
            memory.set(ValueLayout.JAVA_BYTE, 800, (byte) 0x7F);
            var snapshot = RawProbePageReader.read("physics", memory, 800,
                    () -> PhysicsPrefix.packetId(memory), clock::getAndIncrement);
            assertThat(snapshot.page()).isEqualTo("physics");
            assertThat(snapshot.packetBefore()).isEqualTo(-1);
            assertThat(snapshot.packetAfter()).isEqualTo(-1);
            assertThat(snapshot.packetStable()).isTrue();
            assertThat(snapshot.readStartedNanos()).isEqualTo(100);
            assertThat(snapshot.readFinishedNanos()).isEqualTo(101);
            result = snapshot.bytes();
            memory.fill((byte) 0);
        }
        assertThat(result).containsExactly(expected);
        assertThat(result).hasSize(800);
    }

    @Test
    void recordsUpdateDuringCopyWithoutRetryingOrClaimingStability() {
        try (Arena arena = Arena.ofConfined()) {
            var memory = arena.allocate(800, 4);
            memory.set(INT, 0, 41);
            var reads = new AtomicInteger();
            var snapshot = RawProbePageReader.read("physics", memory, 800, () -> {
                if (reads.incrementAndGet() == 2) memory.set(INT, 0, 42);
                return PhysicsPrefix.packetId(memory);
            }, System::nanoTime);
            assertThat(snapshot.packetBefore()).isEqualTo(41);
            assertThat(snapshot.packetAfter()).isEqualTo(42);
            assertThat(snapshot.packetStable()).isFalse();
            assertThat(reads.get()).isEqualTo(2);
            assertThat(MemorySegment.ofArray(snapshot.bytes())
                    .get(ValueLayout.JAVA_INT_UNALIGNED.withOrder(ByteOrder.LITTLE_ENDIAN), 0)).isEqualTo(41);
        }
    }

    @Test
    void equalSurroundingCountersDoNotValidateADifferentCounterInsideTheCopy() {
        try (Arena arena = Arena.ofConfined()) {
            var memory = arena.allocate(800, 4);
            memory.set(INT, 0, 17);
            var snapshot = RawProbePageReader.read("physics", memory, 800, () -> 18, System::nanoTime);
            assertThat(snapshot.packetBefore()).isEqualTo(snapshot.packetAfter());
            assertThat(snapshot.packetStable()).isFalse();
        }
    }

    @Test
    void validatesBoundsBeforeAccessingOrAllocatingTheRequestedPrefix() {
        try (Arena arena = Arena.ofConfined()) {
            var memory = arena.allocate(800, 4);
            assertThatThrownBy(() -> RawProbePageReader.read("graphics", memory, 1588))
                    .isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> RawProbePageReader.read("physics", memory, 3))
                    .isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> RawProbePageReader.read("physics", memory, 4097))
                    .isInstanceOf(IllegalArgumentException.class);
        }
    }
}
