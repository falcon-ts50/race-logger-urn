package io.github.falconts50.racelogger.infrastructure.persistence;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.*;

class RecordingLibraryTest {
    @TempDir Path home;

    private RecordingLibrary library(Path output) {
        var store = new CsvRecordingStore(output.toString());
        return new RecordingLibrary(store, new ProbeRecordingStore(store), output.toString(), home.toString());
    }

    @Test
    void discoversRallyEvoAndMeasurementRecordingsWithoutMovingFilesOrCreatingMetadata() throws Exception {
        var standard = Files.createDirectories(home.resolve("RaceLogger/recordings"));
        var evo = Files.createDirectories(home.resolve("RaceLogger/evo/recordings"));
        var run = Files.createDirectories(home.resolve("RaceLogger/measurements/run-1/recordings"));
        var id = UUID.randomUUID();
        Files.writeString(standard.resolve(id + ".csv"), "standard");
        Files.writeString(evo.resolve(id + ".csv"), "evo");
        Files.writeString(run.resolve(id + ".csv"), "measurement");
        var contents = Map.of(standard.toRealPath(), "standard", evo.toRealPath(), "evo", run.toRealPath(), "measurement");
        // Configured output is already one of the discovered sources; no duplicate row.
        var library = library(run);
        var entries = library.history().recordings();
        assertThat(entries).hasSize(3);
        assertThat(entries).noneMatch(RecordingLibrary.Entry::imported);
        assertThat(entries).extracting(RecordingLibrary.Entry::source).doesNotHaveDuplicates();
        assertThat(entries).allMatch(e -> !e.analysisAvailable() && !e.diagnosticsAvailable());
        for (var entry : entries) {
            var source = library.resolve(entry.source());
            assertThat(Files.readString(source.recordings().path(id)))
                    .isEqualTo(contents.get(source.directory().toRealPath()));
        }
        assertThat(Files.exists(standard.resolve(".sessions"))).isFalse();
        assertThat(Files.exists(run.resolve(".sessions"))).isFalse();
        assertThat(Files.exists(evo.resolve(".sessions"))).isFalse();
        assertThat(library.snapshot().sources()).hasSize(3);
    }

    @Test
    void additionalRunWithSpacesAndUnicodeIsSessionOnlyAndDoesNotRedirectWriter() throws Exception {
        var configured = home.resolve("new-output");
        var run = Files.createDirectories(home.resolve("Архив заезда/recordings"));
        var id = UUID.randomUUID();
        Files.writeString(run.resolve(id + ".csv"), "archived");
        var library = library(configured);
        var source = library.open(run.getParent().toString());
        assertThat(source.directory()).isEqualTo(run.toRealPath());
        assertThat(library.open(run.toString()).id()).isEqualTo(source.id());
        assertThat(library.history().recordings()).hasSize(1);
        assertThat(library.history().recordings().getFirst().imported()).isTrue();
        assertThat(library.resolve(null).directory()).isEqualTo(configured);
        assertThat(Files.exists(configured)).isFalse();
        assertThat(library(configured).history().recordings()).isEmpty();
    }

    @Test
    void rejectsMalformedNetworkRelativeMissingAndUnknownSourcePaths() {
        var library = library(home.resolve("out"));
        for (String invalid : new String[]{"", "  ", "relative/recordings", "//host/share", "\\\\host\\share", "C:/a\nrecordings", "C:/a\rrecordings"})
            assertThatThrownBy(() -> library.open(invalid)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> library.open(home.resolve("missing").toString())).isInstanceOf(java.io.IOException.class);
        assertThatThrownBy(() -> library.resolve("../../etc")).isInstanceOf(java.io.IOException.class);
    }

    @Test
    void historyStopsReadingMetadataWhenCaptureResumes() throws Exception {
        var standard = Files.createDirectories(home.resolve("RaceLogger/recordings"));
        Files.writeString(standard.resolve(UUID.randomUUID() + ".csv"), "first");
        Files.writeString(standard.resolve(UUID.randomUUID() + ".csv"), "second");
        var checks = new java.util.concurrent.atomic.AtomicInteger();
        assertThatThrownBy(() -> library(standard).history(() -> checks.incrementAndGet() >= 3))
                .isInstanceOf(java.util.concurrent.CancellationException.class);
    }

    @Test
    void discoveryIsShallowAndWarnsAtItsBound() throws Exception {
        var measurements = Files.createDirectories(home.resolve("RaceLogger/measurements"));
        for (int i = 0; i < 257; i++) Files.createDirectories(measurements.resolve("run-" + i).resolve("recordings"));
        var snapshot = library(home.resolve("out")).snapshot();
        assertThat(snapshot.sources()).hasSize(257); // 256 runs plus current output.
        assertThat(snapshot.warnings()).anyMatch(w -> w.contains("limit"));
    }
}
