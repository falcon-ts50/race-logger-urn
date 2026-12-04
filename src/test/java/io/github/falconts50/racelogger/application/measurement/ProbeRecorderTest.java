package io.github.falconts50.racelogger.application.measurement;

import io.github.falconts50.racelogger.configuration.ProbeSettings;
import io.github.falconts50.racelogger.infrastructure.persistence.CsvRecordingStore;
import io.github.falconts50.racelogger.infrastructure.persistence.ProbeRecordingStore;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

class ProbeRecorderTest {
    @TempDir Path temp;

    @Test
    void disabledProfileDoesNotOpenAnySourceQueueOrFiles() throws Exception {
        var calls = new AtomicInteger();
        var primary = new CsvRecordingStore(temp.toString());
        var recorder = new ProbeRecorder(new ProbeSettings(false, 20, 300, 30000),
                () -> { calls.incrementAndGet(); throw new IOException("Must not open"); },
                new ProbeRecordingStore(primary));
        assertThat(recorder.open(UUID.randomUUID())).isNull();
        assertThat(calls.get()).isZero();
        assertThat(recorder.status().state()).isEqualTo("DISABLED");
        try (var files = Files.list(temp)) { assertThat(files.toList()).isEmpty(); }
    }

    @Test
    void limitsCadenceAndCountClosesOnOwnerThreadAndKeepsPrimaryCsvUntouched() throws Exception {
        var fixture = fixture(new ProbeSettings(true, 20, 10, 2), new FakeSource(false));
        String primaryBefore = Files.readString(fixture.primary.path(fixture.id));
        try (var session = openProbe(fixture)) {
            assertThat(session).isNotNull();
            session.sample(0, 100);
            session.sample(19_999_999, 101);
            assertThat(fixture.source.reads).isEqualTo(1);
            session.sample(20_000_000, 102);
            session.sample(40_000_000, 103);
            assertThat(fixture.source.reads).isEqualTo(2);
            assertThat(fixture.source.closes).isEqualTo(1);
            assertThat(fixture.recorder.status().state()).isEqualTo("LIMIT_REACHED");
        }
        assertThat(fixture.source.closes).isEqualTo(1);
        var status = fixture.recorder.status();
        assertThat(status.observed()).isEqualTo(2);
        assertThat(status.written()).isEqualTo(2);
        assertThat(status.dropped()).isZero();
        var rows = Files.readAllLines(temp.resolve(status.fileName()));
        assertThat(rows).hasSize(3);
        String[] first = rows.get(1).split(",");
        assertThat(first[0]).isEqualTo("0");
        assertThat(first[1]).isEqualTo("100");
        assertThat(first[2]).isEqualTo("physics");
        assertThat(first[3]).isEqualTo("10");
        assertThat(first[4]).isEqualTo("20");
        assertThat(Base64.getDecoder().decode(first[9])).containsExactly((byte) 1, (byte) 2, (byte) 3, (byte) 4);
        assertThat(Files.readString(fixture.primary.path(fixture.id))).isEqualTo(primaryBefore);
        assertThat(fixture.primary.list()).containsExactly(fixture.id);
        String report = Files.readString(temp.resolve(status.fileName().replace(".csv", ".json")));
        assertThat(report).contains("LIMIT_REACHED", "graphics", "Test page missing", "1970-01-01T00:00:00Z");
    }

    @Test
    void durationLimitStopsProbeWhilePrimaryRecordingCanContinue() throws Exception {
        var fixture = fixture(new ProbeSettings(true, 20, 10, 100), new FakeSource(false));
        try (var session = openProbe(fixture)) {
            session.sample(0, 1);
            session.sample(10_000_000_000L, 2);
            session.sample(11_000_000_000L, 3);
            assertThat(fixture.source.reads).isEqualTo(1);
            assertThat(fixture.source.closes).isEqualTo(1);
        }
        assertThat(fixture.recorder.status().state()).isEqualTo("LIMIT_REACHED");
        assertThat(fixture.recorder.status().written()).isEqualTo(1);
    }

    @Test
    void sourceReadFailureIsVisibleAndDoesNotEscapeIntoPrimaryCapture() throws Exception {
        var fixture = fixture(new ProbeSettings(true, 20, 10, 100), new FakeSource(true));
        try (var session = openProbe(fixture)) {
            assertThatCode(() -> session.sample(0, 1)).doesNotThrowAnyException();
            assertThat(fixture.recorder.status().state()).isEqualTo("FAILED");
        }
        assertThat(fixture.source.closes).isEqualTo(1);
        assertThat(fixture.recorder.status().message()).contains("Synthetic read failure");
        String report = Files.readString(temp.resolve(fixture.recorder.status().fileName().replace(".csv", ".json")));
        assertThat(report).contains("FAILED", "Synthetic read failure");
        assertThat(fixture.primary.exists(fixture.id)).isTrue();
    }

    @Test
    void sourceOpenFailurePublishesFailureReportWithoutLosingThePrimaryCsv() throws Exception {
        var primary = new CsvRecordingStore(temp.toString());
        UUID id = UUID.randomUUID();
        try (var ignored = primary.create(id)) { }
        var recorder = new ProbeRecorder(new ProbeSettings(true, 20, 10, 100),
                () -> { throw new IOException("Synthetic open failure"); }, new ProbeRecordingStore(primary));
        assertThat(recorder.open(id)).isNull();
        assertThat(recorder.status().state()).isEqualTo("FAILED");
        assertThat(recorder.status().message()).contains("Synthetic open failure");
        assertThat(primary.exists(id)).isTrue();
        assertThat(Files.readString(temp.resolve(recorder.status().fileName().replace(".csv", ".json"))))
                .contains("Synthetic open failure");
    }

    @Test
    void preexistingSidecarIsNotClaimedOrOverwritten() throws Exception {
        var fixture = fixture(new ProbeSettings(true, 20, 10, 100), new FakeSource(false));
        Path summary = fixture.primary.path(fixture.id).resolveSibling(
                fixture.primary.path(fixture.id).getFileName().toString().replace(".csv", "-probe.json"));
        Files.writeString(summary, "unrelated existing report");
        assertThat(openProbe(fixture)).isNull();
        assertThat(Files.readString(summary)).isEqualTo("unrelated existing report");
        assertThat(fixture.recorder.status().state()).isEqualTo("FAILED");
        assertThat(fixture.source.reads).isZero();
        assertThat(Files.exists(summary.resolveSibling(summary.getFileName().toString().replace(".json", ".csv")))).isFalse();
    }

    private ProbeRecorder.Session openProbe(Fixture fixture) {
        var session = fixture.recorder.open(fixture.id);
        if (session != null) session.begin(100, Instant.EPOCH);
        return session;
    }

    private Fixture fixture(ProbeSettings settings, FakeSource source) throws IOException {
        var primary = new CsvRecordingStore(temp.toString());
        UUID id = UUID.randomUUID();
        try (var ignored = primary.create(id)) { }
        var recorder = new ProbeRecorder(settings, () -> source, new ProbeRecordingStore(primary));
        return new Fixture(id, primary, recorder, source);
    }

    private record Fixture(UUID id, CsvRecordingStore primary, ProbeRecorder recorder, FakeSource source) { }

    private static final class FakeSource implements ProbeSource {
        private final Thread owner = Thread.currentThread();
        private final boolean fail;
        private int reads, closes;
        FakeSource(boolean fail) { this.fail = fail; }
        @Override public List<ProbePage> pages() {
            return List.of(new ProbePage("physics", "synthetic-physics", 4, true, null),
                    new ProbePage("graphics", "synthetic-graphics", 4, false, "Test page missing"));
        }
        @Override public List<ProbeSnapshot> read() throws IOException {
            assertThat(Thread.currentThread()).isSameAs(owner);
            reads++;
            if (fail) throw new IOException("Synthetic read failure");
            return List.of(new ProbeSnapshot("physics", 110, 120, reads, reads, true, new byte[] {1, 2, 3, 4}));
        }
        @Override public void close() {
            assertThat(Thread.currentThread()).isSameAs(owner);
            closes++;
        }
    }
}
