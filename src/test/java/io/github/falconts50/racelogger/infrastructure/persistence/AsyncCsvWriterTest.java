package io.github.falconts50.racelogger.infrastructure.persistence;

import io.github.falconts50.racelogger.domain.TelemetryFrame;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class AsyncCsvWriterTest {
    @TempDir Path temp;

    @Test
    void drainsAcceptedFramesInOrderAndAccountsForEveryDroppedFrame() throws Exception {
        var store = new CsvRecordingStore(temp.toString());
        var id = UUID.randomUUID();
        var writer = AsyncCsvWriter.open(store, id, 2);
        int offered = 10_000;
        try (writer) {
            for (int i = 0; i < offered; i++)
                writer.offer(i, new TelemetryFrame(i, .5f, 0, 20, 2, 3000, 0, 80));
        }
        var rows = Files.readAllLines(store.path(id));
        assertThat(writer.progress().written() + writer.drops()).isEqualTo(offered);
        assertThat(rows.size() - 1L).isEqualTo(writer.progress().written());
        assertThat(writer.progress().timing().count()).isEqualTo(writer.progress().written());
        assertThat(writer.highWater()).isBetween(1, 2);
        long previous = -1;
        for (int i = 1; i < rows.size(); i++) {
            long packet = Long.parseLong(rows.get(i).split(",")[1]);
            assertThat(packet).isGreaterThan(previous);
            previous = packet;
        }
    }
}
