package io.github.falconts50.racelogger.application;

import io.github.falconts50.racelogger.configuration.CaptureSettings;
import io.github.falconts50.racelogger.infrastructure.timing.JavaPollingTimer;
import io.github.falconts50.racelogger.domain.TelemetryFrame;
import io.github.falconts50.racelogger.domain.TelemetrySource;
import io.github.falconts50.racelogger.domain.TelemetrySourceFactory;
import io.github.falconts50.racelogger.domain.TelemetryUnavailableException;
import io.github.falconts50.racelogger.infrastructure.persistence.CsvRecordingStore;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BooleanSupplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class RecordingServiceTest {
    @TempDir Path temp;

    @Test
    void capturesAndFlushesCsvWithThreadConfinedSource() throws Exception {
        var closed = new AtomicBoolean();
        TelemetrySourceFactory factory = new TelemetrySourceFactory() {
            @Override public boolean supported() { return true; }
            @Override public TelemetrySource open() {
                Thread owner = Thread.currentThread();
                return new TelemetrySource() {
                    private int id;
                    @Override public TelemetryFrame read() {
                        assertThat(Thread.currentThread()).isSameAs(owner);
                        return new TelemetryFrame(++id, .5f, .25f, 20f, 3, 5000, .1f, 100f);
                    }
                    @Override public void close() {
                        closed.set(Thread.currentThread() == owner);
                    }
                };
            }
        };
        var store = new CsvRecordingStore(temp.toString());
        var service = new RecordingService(factory, store, () -> new JavaPollingTimer(500_000), settings());
        try {
            var start = service.start();
            UUID id = UUID.fromString(start.recordingId());
            await(() -> service.status().samples() >= 5);
            assertThat(service.active(id)).isTrue();
            assertThatThrownBy(service::start).isInstanceOf(IllegalStateException.class);
            service.stop();
            await(() -> service.status().state() == RecordingStatus.State.COMPLETED);
            assertThat(service.active(id)).isFalse();
            assertThat(closed).isTrue();
            assertThat(store.list()).containsExactly(id);
            var lines = Files.readAllLines(store.path(id));
            assertThat(lines).hasSize((int) service.status().samples() + 1);
            assertThat(lines.get(0)).startsWith("elapsed_ns,packet_id");
            assertThat(lines.get(1)).endsWith(",0.5,0.25,20.0,3,5000,0.1,100.0");
            assertThat(service.status().estimatedGaps()).isZero();
            var diagnostics = service.status().diagnostics();
            assertThat(diagnostics.timerMode()).isEqualTo("JAVA_PARK");
            assertThat(diagnostics.queueDrops()).isZero();
            assertThat(diagnostics.capturedSamples()).isEqualTo(service.status().samples());
            assertThat(diagnostics.readTiming().count()).isGreaterThanOrEqualTo(diagnostics.capturedSamples());
            assertThat(diagnostics.writeTiming().count()).isEqualTo(service.status().samples());
            assertThat(diagnostics.sampleIntervalTiming().count()).isEqualTo(diagnostics.capturedSamples() - 1);
        } finally {
            service.shutdown();
        }
    }

    @Test
    void missingSimulatorDoesNotCreateRecording() throws Exception {
        var store = new CsvRecordingStore(temp.toString());
        var service = new RecordingService(new TelemetrySourceFactory() {
            @Override public boolean supported() { return true; }
            @Override public TelemetrySource open() throws IOException { throw new TelemetryUnavailableException("Game not running"); }
        }, store, () -> new JavaPollingTimer(500_000), settings());
        try {
            service.start();
            await(() -> service.status().state() == RecordingStatus.State.FAILED);
            assertThat(service.status().message()).isEqualTo("Game not running");
            assertThat(service.mayAutomaticallyRestart()).isFalse();
            assertThat(store.list()).isEmpty();
        } finally {
            service.shutdown();
        }
    }

    private static CaptureSettings settings() {
        return new CaptureSettings(CaptureSettings.TimerMode.JAVA_PARK, 500, 8192, 0);
    }

    private static void await(BooleanSupplier condition) throws InterruptedException {
        long deadline = System.nanoTime() + Duration.ofSeconds(5).toNanos();
        while (!condition.getAsBoolean() && System.nanoTime() < deadline) Thread.sleep(10);
        assertThat(condition.getAsBoolean()).isTrue();
    }
}
