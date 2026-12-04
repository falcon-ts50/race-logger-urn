package io.github.falconts50.racelogger.infrastructure.persistence;

import io.github.falconts50.racelogger.application.measurement.ProbeSnapshot;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.io.BufferedWriter;
import java.io.IOException;
import java.io.StringWriter;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@Timeout(10)
class AsyncProbeWriterTest {
    @Test
    void blockedDiskCannotBlockProducerAndEveryDroppedSnapshotIsCounted() throws Exception {
        var entered = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var text = new StringWriter();
        var output = new BufferedWriter(text) {
            @Override public void write(String value) throws IOException {
                entered.countDown();
                try {
                    if (!release.await(5, TimeUnit.SECONDS)) throw new IOException("Synthetic blocked writer timeout");
                } catch (InterruptedException failure) {
                    Thread.currentThread().interrupt();
                    throw new IOException(failure);
                }
                super.write(value);
            }
        };
        var writer = AsyncProbeWriter.start(output, 2, false);
        try {
            assertThat(entered.await(3, TimeUnit.SECONDS)).isTrue();
            for (int i = 0; i < 1000; i++)
                writer.offer(i, i == 1 ? null : i, 100, new ProbeSnapshot("physics", 110, 120, i, i, true, new byte[] {1, 2, 3, 4}));
            assertThat(writer.drops()).isEqualTo(998);
            assertThat(writer.highWater()).isEqualTo(2);
        } finally {
            release.countDown();
            writer.close();
        }
        assertThat(writer.written()).isEqualTo(2);
        assertThat(writer.written() + writer.drops()).isEqualTo(1000);
        assertThat(text.toString().lines().toList()).hasSize(3);
        assertThat(text.toString()).contains("0,0,physics,10,20,0,0,true,4,AQIDBA==",
                "1,,physics,10,20,1,1,true,4,AQIDBA==");
    }

    @Test
    void compactQueueGapsBreakEachAffectedStreamBeforeItsNextAcceptedSample() throws Exception {
        var header = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var text = new StringWriter();
        var output = new BufferedWriter(text) {
            @Override public void write(String value) throws IOException {
                if (header.getCount() > 0) {
                    header.countDown();
                    try {
                        if (!release.await(3, TimeUnit.SECONDS)) throw new IOException("header timeout");
                    } catch (InterruptedException failure) {
                        Thread.currentThread().interrupt();
                        throw new IOException(failure);
                    }
                }
                super.write(value);
            }
        };
        try (var writer = AsyncProbeWriter.start(output, 2, true)) {
            try {
                assertThat(header.await(3, TimeUnit.SECONDS)).isTrue();
                for (int i = 1; i <= 4; i++) offerCompact(writer, i);
                assertThat(writer.drops()).isEqualTo(2);
            } finally {
                release.countDown();
            }
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(3);
            while (writer.written() != 2 && System.nanoTime() < deadline) Thread.sleep(1);
            assertThat(writer.written()).isEqualTo(2);
            offerCompact(writer, 5);
            offerCompact(writer, 6);
        }
        var rows = text.toString().lines().skip(1).map(s -> String.join(",",
                java.util.Arrays.copyOf(s.split(",", -1), 5))).toList();
        assertThat(rows).containsExactly("10,11,physics,1,true", "20,21,graphics,2,true",
                "50,50,physics,5,false", "50,51,physics,5,true", "60,60,graphics,6,false",
                "60,61,graphics,6,true");
    }

    private static void offerCompact(AsyncProbeWriter writer, int id) throws IOException {
        boolean physics = (id % 2) == 1;
        byte[] raw = new byte[physics ? 800 : 1588];
        raw[28] = 1;
        writer.offer(10L * id, id, 0, new ProbeSnapshot(physics ? "physics" : "graphics",
                10L * id, 10L * id + 1, id, id, true, raw));
    }

    @Test
    void flushFailurePreventsAFalseSuccessfulClose() throws Exception {
        var output = new BufferedWriter(new StringWriter()) {
            @Override public void flush() throws IOException { throw new IOException("Synthetic flush failure"); }
        };
        var writer = AsyncProbeWriter.start(output, 2, false);
        writer.offer(0, -1, 0, new ProbeSnapshot("graphics", 1, 2, -1, -1, false, new byte[] {1, 2, 3, 4}));
        assertThatThrownBy(writer::close).isInstanceOf(IOException.class).hasMessageContaining("Synthetic flush failure");
    }
}
