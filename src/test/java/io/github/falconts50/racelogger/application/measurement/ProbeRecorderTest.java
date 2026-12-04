package io.github.falconts50.racelogger.application.measurement;

import io.github.falconts50.racelogger.configuration.ProbeSettings;
import io.github.falconts50.racelogger.configuration.ChannelsSettings;
import io.github.falconts50.racelogger.infrastructure.simulator.acr.RallyChannelCsv;
import io.github.falconts50.racelogger.infrastructure.persistence.CsvRecordingStore;
import io.github.falconts50.racelogger.infrastructure.persistence.ProbeRecordingStore;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

class ProbeRecorderTest {
    @TempDir Path temp;

    @Test
    void disabledProfileDoesNotOpenAnySourceQueueOrFiles() throws Exception {
        var calls = new AtomicInteger();
        var primary = new CsvRecordingStore(temp.toString());
        var recorder = new ProbeRecorder(new ProbeSettings(false, 20, 300, 30000), new ChannelsSettings(false, 20, null),
                () -> { calls.incrementAndGet(); throw new IOException("Must not open"); },
                new ProbeRecordingStore(primary));
        assertThat(recorder.open(UUID.randomUUID())).isNull();
        assertThat(calls.get()).isZero();
        assertThat(recorder.status().state()).isEqualTo("DISABLED");
        try (var files = Files.list(temp)) { assertThat(files.toList()).isEmpty(); }
    }

    @Test
    void standardCaptureSpansTheRecordingAndKeepsIndependentClocksAndAvailability() throws Exception {
        var primary = new CsvRecordingStore(temp.toString());
        UUID id = UUID.randomUUID();
        try (var ignored = primary.create(id)) { }
        String primaryBefore = Files.readString(primary.path(id));
        long origin = 12345;
        var elapsed = new AtomicLong();
        var bytes = ByteBuffer.allocate(800).order(ByteOrder.LITTLE_ENDIAN);
        bytes.putFloat(28, 90).putFloat(104, 71.75f);
        ProbeSource physicsOnly = new ProbeSource() {
            public List<ProbePage> pages() {
                return List.of(new ProbePage("physics", "test", 800, true, null),
                        new ProbePage("graphics", "test", 1588, false, "mapping missing"));
            }

            public List<ProbeSnapshot> read() {
                long time = origin + elapsed.get();
                return List.of(new ProbeSnapshot("physics", time + 3, time + 8, 4, 4, true, bytes.array().clone()));
            }

            public void close() { }
        };
        var recorder = new ProbeRecorder(new ProbeSettings(false, 20, 10, 2),
                new ChannelsSettings(true, 20, " local build "), () -> physicsOnly, new ProbeRecordingStore(primary));
        try (var session = recorder.open(id)) {
            session.begin(origin, Instant.EPOCH);
            for (long tick : new long[]{0, 1, 20_000_000, 2_400_000_000_000L}) {
                elapsed.set(tick);
                session.sample(tick, null);
            }
        }

        var status = recorder.status();
        assertThat(status.state()).isEqualTo("COMPLETED");
        assertThat(status.fileName()).endsWith("-channels.csv");
        assertThat(status.observed()).isEqualTo(3);
        assertThat(status.written()).isEqualTo(3);
        var rows = Files.readAllLines(temp.resolve(status.fileName()));
        assertThat(rows).hasSize(4);
        assertThat(rows.getFirst()).isEqualTo(RallyChannelCsv.HEADER);
        assertThat(rows.getLast().split(",", -1)).hasSize(27)
                .containsSubsequence("2400000000003", "2400000000008", "physics", "4", "true", "90.0");
        assertThat(rows.getLast().split(",", -1)[21]).isEqualTo("71.75");
        String report = Files.readString(temp.resolve(status.fileName().replace(".csv", ".json")));
        assertThat(report).contains("AC_RALLY", "acr-0.7-candidate-v1", "local build", "mapping missing");
        assertThat(Files.readString(primary.path(id))).isEqualTo(primaryBefore);
        assertThat(primary.list()).containsExactly(id);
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
    void compactSourceLossRetainsOnlyASuccessfullyWrittenAndFinalizedPrefix() throws Exception {
        var primary = new CsvRecordingStore(temp.toString());
        var store = new ProbeRecordingStore(primary);
        for (boolean brokenOutput : new boolean[]{false, true}) {
            UUID id = UUID.randomUUID();
            try (var ignored = primary.create(id)) { }
            var source = new ProbeSource() {
                private boolean first = true;
                public List<ProbePage> pages() { return List.of(new ProbePage("graphics", "test", 1588, true, null)); }
                public List<ProbeSnapshot> read() throws IOException {
                    if (!first) throw new IOException("Graphics page lost");
                    first = false;
                    int bytes = brokenOutput ? 1 : 1588; // A malformed snapshot fails in the asynchronous writer.
                    return List.of(new ProbeSnapshot("graphics", 120, 125, 1, 1, true, new byte[bytes]));
                }
                public void close() { }
            };
            var recorder = new ProbeRecorder(new ProbeSettings(false, 20, 10, 2),
                    new ChannelsSettings(true, 20, null), () -> source, store);
            try (var session = recorder.open(id)) {
                session.begin(100, Instant.EPOCH);
                session.sample(0, 1);
                session.sample(20_000_000, 2);
            }
            var status = recorder.status();
            assertThat(status.state()).isEqualTo(brokenOutput ? "FAILED" : "PARTIAL");
            assertThat(status.message()).contains("Graphics page lost");
            assertThat(primary.exists(id)).isTrue();
            var finalized = store.finalizedCsv(id, Instant.EPOCH);
            if (brokenOutput) assertThat(finalized).isNull();
            else assertThat(finalized).isEqualTo(temp.resolve(status.fileName()));
        }
    }

    @Test
    void sourceOpenFailurePublishesFailureReportWithoutLosingThePrimaryCsv() throws Exception {
        var primary = new CsvRecordingStore(temp.toString());
        UUID id = UUID.randomUUID();
        try (var ignored = primary.create(id)) { }
        var recorder = new ProbeRecorder(new ProbeSettings(true, 20, 10, 100), new ChannelsSettings(false, 20, null),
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
        var recorder = new ProbeRecorder(settings, new ChannelsSettings(true, 20, null), () -> source, new ProbeRecordingStore(primary));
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
