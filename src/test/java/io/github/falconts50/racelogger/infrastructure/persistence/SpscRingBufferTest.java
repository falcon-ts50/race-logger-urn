package io.github.falconts50.racelogger.infrastructure.persistence;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;

class SpscRingBufferTest {
    @Test
    void rejectsNewestWhenFullAndReusesSlotsInOrder() {
        var queue = new SpscRingBuffer<Integer>(2);
        assertThat(queue.poll()).isNull();
        assertThat(queue.offer(1)).isEqualTo(1);
        assertThat(queue.offer(2)).isEqualTo(2);
        assertThat(queue.offer(3)).isEqualTo(-1);
        assertThat(queue.poll()).isEqualTo(1);
        assertThat(queue.offer(3)).isEqualTo(2);
        assertThat(queue.poll()).isEqualTo(2);
        assertThat(queue.poll()).isEqualTo(3);
        assertThat(queue.isEmpty()).isTrue();
    }

    @Test
    @Timeout(10)
    void passesValuesAcrossThreadsInOrderOverManyWraparounds() throws Exception {
        var queue = new SpscRingBuffer<Integer>(64);
        int count = 100_000;
        var failure = new AtomicReference<Throwable>();
        var producer = Thread.ofPlatform().daemon().start(() -> {
            try {
                for (int i = 0; i < count; i++) {
                    while (queue.offer(i) < 0) {
                        if (Thread.currentThread().isInterrupted()) return;
                        Thread.onSpinWait();
                    }
                }
            } catch (Throwable ex) { failure.set(ex); }
        });
        try {
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
            for (int i = 0; i < count; i++) {
                Integer value;
                while ((value = queue.poll()) == null) {
                    if (failure.get() != null || System.nanoTime() >= deadline)
                        throw new AssertionError("Producer failed or timed out", failure.get());
                    Thread.onSpinWait();
                }
                if (value != i) throw new AssertionError("Out of order: expected " + i + ", got " + value);
            }
            producer.join(1000);
            assertThat(producer.isAlive()).isFalse();
            assertThat(failure.get()).isNull();
            assertThat(queue.isEmpty()).isTrue();
        } finally {
            producer.interrupt();
            producer.join(1000);
        }
    }
}
