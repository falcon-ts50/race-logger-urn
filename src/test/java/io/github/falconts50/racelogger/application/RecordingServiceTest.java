package io.github.falconts50.racelogger.application;

import io.github.falconts50.racelogger.configuration.CaptureSettings;
import io.github.falconts50.racelogger.infrastructure.persistence.ProbeRecordingStore;
import io.github.falconts50.racelogger.application.measurement.ProbeSnapshot;
import io.github.falconts50.racelogger.application.measurement.ProbePage;
import io.github.falconts50.racelogger.application.measurement.ProbeSource;
import io.github.falconts50.racelogger.configuration.ProbeSettings;
import io.github.falconts50.racelogger.configuration.ChannelsSettings;
import io.github.falconts50.racelogger.application.measurement.ProbeRecorder;
import io.github.falconts50.racelogger.application.diagnostics.SessionDiagnostics;
import io.github.falconts50.racelogger.infrastructure.timing.JavaPollingTimer;
import io.github.falconts50.racelogger.domain.TelemetryFrame;
import io.github.falconts50.racelogger.domain.SessionMetadata;
import io.github.falconts50.racelogger.domain.TelemetrySource;
import io.github.falconts50.racelogger.domain.TelemetrySourceFactory;
import io.github.falconts50.racelogger.domain.TelemetryUnavailableException;
import io.github.falconts50.racelogger.infrastructure.persistence.CsvRecordingStore;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.spy;

class RecordingServiceTest {
    @TempDir Path temp;

    @Test
    void capturesAndFlushesCsvWithThreadConfinedSource() throws Exception {
        var closed = new AtomicBoolean();
        var metadataReads = new java.util.concurrent.atomic.AtomicInteger();
        TelemetrySourceFactory factory = new TelemetrySourceFactory() {
            @Override public boolean supported() { return true; }
            @Override public TelemetrySource open() {
                Thread owner = Thread.currentThread();
                return new TelemetrySource() {
                    private int id;
                    @Override public SessionMetadata metadata() {
                        assertThat(Thread.currentThread()).isSameAs(owner);
                        metadataReads.incrementAndGet();
                        return SessionMetadata.fromSimulator("Турини", "Test Car").withNickname("Game driver");
                    }
                    @Override public TelemetryFrame read() {
                        assertThat(Thread.currentThread()).isSameAs(owner);
                        assertThat(metadataReads.get()).isEqualTo(1);
                        return new TelemetryFrame(++id, .5f, .25f, 20f, 3, 5000, .1f, 100f);
                    }
                    @Override public void close() {
                        closed.set(Thread.currentThread() == owner);
                    }
                };
            }
        };
        var store = new CsvRecordingStore(temp.toString());
        var service = new RecordingService(List.of(factory), store, () -> new JavaPollingTimer(500_000), settings(), new RecordingLabelsService(), mock(ProbeRecorder.class));
        try {
            var start = service.start();
            UUID id = UUID.fromString(start.recordingId());
            await(() -> service.status().samples() >= 5);
            assertThat(service.active(id)).isTrue();
            assertThatThrownBy(service::start).isInstanceOf(IllegalStateException.class);
            service.stop();
            await(() -> service.status().state() == RecordingStatus.State.COMPLETED);
            assertThat(service.active(id)).isFalse();
            assertThat(service.liveStatus()).isEqualTo(new RecordingService.LiveStatus(service.status(), 3600, false));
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
            var persisted = store.readDiagnostics(id);
            assertThat(persisted.recording()).isEqualTo(service.status());
            assertThat(persisted.trigger()).isEqualTo(SessionDiagnostics.Trigger.MANUAL);
            assertThat(persisted.terminationReason()).isEqualTo(SessionDiagnostics.TerminationReason.MANUAL_STOP);
            assertThat(persisted.settings()).isEqualTo(settings());
            assertThat(persisted.schemaVersion()).isEqualTo(2);
            assertThat(persisted.recordingFile().metadata().track()).isEqualTo("Турини");
            assertThat(persisted.recordingFile().metadata().nickname()).isEqualTo("Game driver");
            assertThat(persisted.recordingFile().metadata().carOrigin()).isEqualTo(SessionMetadata.Origin.SIMULATOR);
            assertThat(persisted.recordingFile().fileName()).isEqualTo(store.path(id).getFileName().toString());
            assertThat(persisted.recordingFile().fileName()).contains("Турини", "Test-Car").doesNotContain(id.toString());
            assertThat(metadataReads.get()).isEqualTo(1);
            assertThat(persisted.startedAt()).isAfterOrEqualTo(persisted.requestedAt());
            assertThat(persisted.endedAt()).isAfterOrEqualTo(persisted.startedAt());
        } finally {
            service.shutdown();
        }
    }

    @Test
    void userLabelsAreSnapshottedAtStartBeforeOptionalMetadataIsRead() throws Exception {
        var labels = new RecordingLabelsService();
        labels.update(new RecordingLabelsService.Labels("First track", "", "First driver"));
        var entered = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var factory = new TelemetrySourceFactory() {
            @Override public boolean supported() { return true; }
            @Override public TelemetrySource open() {
                return new TelemetrySource() {
                    private int id;
                    @Override public SessionMetadata metadata() {
                        entered.countDown();
                        try {
                            if (!release.await(5, TimeUnit.SECONDS)) throw new IllegalStateException("Metadata gate timed out");
                        } catch (InterruptedException interrupted) {
                            Thread.currentThread().interrupt();
                            throw new IllegalStateException(interrupted);
                        }
                        return SessionMetadata.fromSimulator("Game track", "Game car")
                                .withTyres("", "Front", "Rear").withNickname("Game driver");
                    }
                    @Override public TelemetryFrame read() {
                        return new TelemetryFrame(++id, .5f, 0, 20, 3, 5000, 0, 50);
                    }
                    @Override public void close() {}
                };
            }
        };
        var store = new CsvRecordingStore(temp.toString());
        var service = new RecordingService(List.of(factory), store, () -> new JavaPollingTimer(500_000), settings(), labels, mock(ProbeRecorder.class));
        try {
            var id = UUID.fromString(service.start().recordingId());
            assertThat(entered.await(3, TimeUnit.SECONDS)).isTrue();
            labels.update(new RecordingLabelsService.Labels("Next track", "Next car", "Next driver"));
            release.countDown();
            await(() -> service.status().samples() >= 5);
            service.stop();
            await(() -> !service.busy());
            assertThat(service.status().state()).isEqualTo(RecordingStatus.State.COMPLETED);
            var metadata = store.readDiagnostics(id).recordingFile().metadata();
            assertThat(metadata.tyres()).isEqualTo(new SessionMetadata.TyreLabels("", "Front", "Rear"));
            assertThat(metadata.track()).isEqualTo("First track");
            assertThat(metadata.nickname()).isEqualTo("First driver");
            assertThat(metadata.trackOrigin()).isEqualTo(SessionMetadata.Origin.USER);
            assertThat(metadata.car()).isEqualTo("Game car");
            assertThat(metadata.carOrigin()).isEqualTo(SessionMetadata.Origin.SIMULATOR);
        } finally {
            release.countDown();
            service.shutdown();
        }
    }

    @Test
    void optionalMetadataFailureDoesNotFailPhysicsCapture() throws Exception {
        var factory = new TelemetrySourceFactory() {
            @Override public boolean supported() { return true; }
            @Override public TelemetrySource open() {
                return new TelemetrySource() {
                    private int id;
                    @Override public SessionMetadata metadata() { throw new IllegalStateException("No static metadata"); }
                    @Override public TelemetryFrame read() {
                        return new TelemetryFrame(++id, .5f, 0, 20, 3, 5000, 0, 50);
                    }
                    @Override public void close() {}
                };
            }
        };
        var store = new CsvRecordingStore(temp.toString());
        var service = new RecordingService(List.of(factory), store, () -> new JavaPollingTimer(500_000), settings(), new RecordingLabelsService(), mock(ProbeRecorder.class));
        try {
            var id = UUID.fromString(service.start().recordingId());
            await(() -> service.status().samples() >= 5);
            service.stop();
            await(() -> !service.busy());
            assertThat(service.status().state()).isEqualTo(RecordingStatus.State.COMPLETED);
            assertThat(store.readDiagnostics(id).recordingFile().metadata()).isEqualTo(SessionMetadata.unknown());
            assertThat(store.path(id).getFileName().toString()).endsWith("_unknown-track_unknown-car.csv");
        } finally {
            service.shutdown();
        }
    }

    @Test
    void missingSimulatorDoesNotCreateRecording() throws Exception {
        var store = new CsvRecordingStore(temp.toString());
        var service = new RecordingService(List.of(new TelemetrySourceFactory() {
            @Override public boolean supported() { return true; }
            @Override public TelemetrySource open() throws IOException { throw new TelemetryUnavailableException("Game not running"); }
        }), store, () -> new JavaPollingTimer(500_000), settings(), new RecordingLabelsService(), mock(ProbeRecorder.class));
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

    @Test
    void remainsActiveUntilDiagnosticsAreSavedAfterTheCsvIsDrained() throws Exception {
        var store = spy(new CsvRecordingStore(temp.toString()));
        var entered = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var pending = new AtomicReference<SessionDiagnostics>();
        doAnswer(invocation -> {
            pending.set(invocation.getArgument(1));
            entered.countDown();
            if (!release.await(5, TimeUnit.SECONDS)) throw new IOException("Diagnostics gate timed out");
            return invocation.callRealMethod();
        }).when(store).saveDiagnostics(any(UUID.class), any(SessionDiagnostics.class));
        var service = new RecordingService(List.of(advancingSource(0)), store, () -> new JavaPollingTimer(500_000), settings(), new RecordingLabelsService(), mock(ProbeRecorder.class));
        try {
            var beforeCapture = service.analysisCancellation();
            assertThat(beforeCapture.getAsBoolean()).isFalse();
            UUID id = UUID.fromString(service.start().recordingId());
            assertThat(beforeCapture.getAsBoolean()).isTrue();
            await(() -> service.status().samples() >= 5);
            service.stop();
            assertThat(entered.await(5, TimeUnit.SECONDS)).isTrue();
            assertThat(service.active(id)).isTrue();
            assertThat(service.busy()).isTrue();
            assertThat(service.analysisCancellation().getAsBoolean()).isTrue();
            assertThat(service.status().state()).isEqualTo(RecordingStatus.State.STOPPING);
            assertThat(Files.readAllLines(store.path(id)))
                    .hasSize((int) pending.get().recording().samples() + 1);
            assertThat(Files.exists(store.diagnosticsPath(id))).isFalse();

            release.countDown();
            await(() -> !service.busy());
            assertThat(service.status().state()).isEqualTo(RecordingStatus.State.COMPLETED);
            assertThat(store.readDiagnostics(id)).isEqualTo(pending.get());
            assertThat(beforeCapture.getAsBoolean()).isTrue();
            assertThat(service.analysisCancellation().getAsBoolean()).isFalse();
        } finally {
            release.countDown();
            service.shutdown();
        }
    }

    @Test
    void savesFailureReasonAndFinalCountersForAPartialCapture() throws Exception {
        var store = new CsvRecordingStore(temp.toString());
        var service = new RecordingService(List.of(advancingSource(10)), store, () -> new JavaPollingTimer(500_000), settings(), new RecordingLabelsService(), mock(ProbeRecorder.class));
        try {
            UUID id = UUID.fromString(service.start().recordingId());
            await(() -> !service.busy());
            var persisted = store.readDiagnostics(id);
            assertThat(persisted.terminationReason()).isEqualTo(SessionDiagnostics.TerminationReason.CAPTURE_FAILED);
            assertThat(persisted.recording().state()).isEqualTo(RecordingStatus.State.FAILED);
            assertThat(persisted.recording().message()).isEqualTo("Read failed after 10 samples");
            assertThat(persisted.recording().samples()).isEqualTo(10);
            assertThat(persisted.recording().diagnostics().capturedSamples()).isEqualTo(10);
            assertThat(Files.readAllLines(store.path(id))).hasSize(11);
        } finally {
            service.shutdown();
        }
    }

    @Test
    void evoMenuDoesNotSplitTheRecordingFileAndResumesWithTheSameIdentity() throws Exception {
        var phase = new AtomicReference<>(TelemetrySource.SessionState.LIVE);
        var enterMenu = new java.util.concurrent.atomic.AtomicBoolean();
        var store = new CsvRecordingStore(temp.toString());
        var factory = new TelemetrySourceFactory() {
            @Override public io.github.falconts50.racelogger.domain.Simulator simulator() {
                return io.github.falconts50.racelogger.domain.Simulator.EVO;
            }
            @Override public boolean supported() { return true; }
            @Override public TelemetrySource open() {
                return new TelemetrySource() {
                    private int packet;
                    @Override public SessionState sessionState() { return phase.get(); }
                    @Override public TelemetryFrame read() {
                        if (enterMenu.getAndSet(false)) {
                            phase.set(SessionState.MENU);
                            return new TelemetryFrame(1_000_000, .4f, .1f, 20, 2, 4000, 0, 65);
                        }
                        return phase.get() == SessionState.LIVE
                                ? new TelemetryFrame(++packet, .4f, .1f, 20, 2, 4000, 0, 65)
                                : null;
                    }
                    @Override public void close() { }
                };
            }
        };
        var service = new RecordingService(List.of(factory), store, () -> new JavaPollingTimer(500_000),
                settings(), new RecordingLabelsService(), mock(ProbeRecorder.class));
        try {
            UUID id = UUID.fromString(service.start().recordingId());
            await(() -> service.status().samples() >= 5);
            enterMenu.set(true);
            await(() -> service.status().message().contains("EVO main menu"));
            long before = service.status().samples();
            assertThat(service.status().latest().packetId()).isNotEqualTo(1_000_000);
            assertThat(service.active(id)).isTrue();
            assertThat(store.list()).containsExactly(id);
            Thread.sleep(250);
            assertThat(service.status().samples()).isEqualTo(before);

            phase.set(TelemetrySource.SessionState.LIVE);
            await(() -> service.status().samples() >= before + 5);
            assertThat(service.status().recordingId()).isEqualTo(id.toString());
            assertThat(store.list()).containsExactly(id);
            service.stop();
            await(() -> !service.busy());
            assertThat(service.status().state()).isEqualTo(RecordingStatus.State.COMPLETED);
            assertThat(service.status().discontinuities()).isPositive();
            var lines = Files.readAllLines(store.path(id));
            assertThat(lines).hasSize((int) service.status().samples() + 1);
            // The recording clock includes the menu gap. It is not stitched into car movement.
            assertThat(lines.getLast()).doesNotStartWith("elapsed_ns");
            var timestamps = lines.stream().skip(1).map(l -> Long.parseLong(l.split(",", 2)[0])).toList();
            long widest = 0;
            for (int i = 1; i < timestamps.size(); i++)
                widest = Math.max(widest, timestamps.get(i) - timestamps.get(i - 1));
            assertThat(widest).isGreaterThan(200_000_000L);
        } finally {
            service.shutdown();
        }
    }

    @Test
    void inactiveSessionClosesAndRearmsWithoutWritingTheLastFrame() throws Exception {
        var store = new CsvRecordingStore(temp.toString());
        var factory = new TelemetrySourceFactory() {
            @Override public boolean supported() { return true; }
            @Override public TelemetrySource open() {
                return new TelemetrySource() {
                    private int packet;
                    @Override public SessionState sessionState() {
                        return packet < 4 ? SessionState.LIVE : SessionState.INACTIVE;
                    }
                    @Override public TelemetryFrame read() {
                        return new TelemetryFrame(++packet, .5f, 0, 20, 3, 5000, 0, 100);
                    }
                    @Override public void close() {}
                };
            }
        };
        var service = new RecordingService(List.of(factory), store, () -> new JavaPollingTimer(500_000),
                settings(), new RecordingLabelsService(), mock(ProbeRecorder.class));
        try {
            UUID id = UUID.fromString(service.start().recordingId());
            await(() -> !service.busy());
            var diagnostics = store.readDiagnostics(id);
            assertThat(diagnostics.terminationReason()).isEqualTo(SessionDiagnostics.TerminationReason.SESSION_ENDED);
            assertThat(diagnostics.recording().state()).isEqualTo(RecordingStatus.State.COMPLETED);
            assertThat(diagnostics.recording().samples()).isEqualTo(3);
            assertThat(service.mayAutomaticallyRestart()).isTrue();
        } finally {
            service.shutdown();
        }
    }

    @Test
    void shutdownDrainsTheRecordingAndPersistsApplicationShutdownAsItsReason() throws Exception {
        var store = new CsvRecordingStore(temp.toString());
        var service = new RecordingService(List.of(advancingSource(0)), store, () -> new JavaPollingTimer(500_000), settings(), new RecordingLabelsService(), mock(ProbeRecorder.class));
        UUID id = UUID.fromString(service.start().recordingId());
        try {
            await(() -> service.status().samples() >= 5);
        } finally {
            service.shutdown();
        }
        assertThat(service.busy()).isFalse();
        var persisted = store.readDiagnostics(id);
        assertThat(persisted.terminationReason()).isEqualTo(SessionDiagnostics.TerminationReason.APPLICATION_SHUTDOWN);
        assertThat(persisted.recording().state()).isEqualTo(RecordingStatus.State.COMPLETED);
        assertThat(Files.readAllLines(store.path(id))).hasSize((int) persisted.recording().samples() + 1);
    }

    @Test
    void diagnosticsWriteFailureIsVisibleAndPreservesTheCaptureCounters() throws Exception {
        var store = spy(new CsvRecordingStore(temp.toString()));
        doThrow(new IOException("Test diagnostics storage failure")).when(store)
                .saveDiagnostics(any(UUID.class), any(SessionDiagnostics.class));
        var service = new RecordingService(List.of(advancingSource(0)), store, () -> new JavaPollingTimer(500_000), settings(), new RecordingLabelsService(), mock(ProbeRecorder.class));
        try {
            UUID id = UUID.fromString(service.start().recordingId());
            await(() -> service.status().samples() >= 5);
            service.stop();
            await(() -> !service.busy());
            assertThat(service.status().state()).isEqualTo(RecordingStatus.State.FAILED);
            assertThat(service.status().message()).contains("Recording stopped", "could not save session diagnostics",
                    "Test diagnostics storage failure");
            assertThat(service.mayAutomaticallyRestart()).isFalse();
            assertThat(service.status().samples()).isPositive();
            assertThat(service.status().diagnostics().capturedSamples()).isEqualTo(service.status().samples());
            assertThat(Files.readAllLines(store.path(id))).hasSize((int) service.status().samples() + 1);
            assertThat(Files.exists(store.diagnosticsPath(id))).isFalse();
        } finally {
            service.shutdown();
        }
    }

    private static TelemetrySourceFactory advancingSource(int failAfterSamples) {
        return new TelemetrySourceFactory() {
            @Override public boolean supported() { return true; }
            @Override public TelemetrySource open() {
                return new TelemetrySource() {
                    private int id;
                    @Override public TelemetryFrame read() throws IOException {
                        if (failAfterSamples > 0 && id >= failAfterSamples)
                            throw new IOException("Read failed after " + failAfterSamples + " samples");
                        return new TelemetryFrame(++id, .5f, .25f, 20, 3, 5000, .1f, 100);
                    }
                    @Override public void close() { }
                };
            }
        };
    }

    private static CaptureSettings settings() {
        return new CaptureSettings(CaptureSettings.TimerMode.JAVA_PARK, 500, 8192, 0);
    }

    private static void await(BooleanSupplier condition) throws InterruptedException {
        long deadline = System.nanoTime() + Duration.ofSeconds(5).toNanos();
        while (!condition.getAsBoolean() && System.nanoTime() < deadline) Thread.sleep(10);
        assertThat(condition.getAsBoolean()).isTrue();
    }
    @Test
    void optionalProbeFailureDoesNotFailPrimaryCaptureAndClosesOnCollector() throws Exception {
        var store = new CsvRecordingStore(temp.toString());
        var probeClosed = new AtomicBoolean();
        var probeReads = new java.util.concurrent.atomic.AtomicInteger();
        var probes = new ProbeRecorder(
                new ProbeSettings(true, 20, 10, 100), new ChannelsSettings(false, 20, null),
                () -> {
                    Thread owner = Thread.currentThread();
                    return new ProbeSource() {
                        @Override public List<ProbePage> pages() {
                            return List.of(new ProbePage(
                                    "physics", "synthetic", 4, true, null));
                        }
                        @Override public List<ProbeSnapshot> read()
                                throws IOException {
                            assertThat(Thread.currentThread()).isSameAs(owner);
                            probeReads.incrementAndGet();
                            throw new IOException("Synthetic optional probe failure");
                        }
                        @Override public void close() {
                            assertThat(Thread.currentThread()).isSameAs(owner);
                            probeClosed.set(true);
                        }
                    };
                }, new ProbeRecordingStore(store));
        var service = new RecordingService(List.of(advancingSource(0)), store,
                () -> new JavaPollingTimer(500_000), settings(), new RecordingLabelsService(), probes);
        try {
            UUID id = UUID.fromString(service.start().recordingId());
            await(() -> service.status().samples() >= 5 && probeClosed.get());
            service.stop();
            await(() -> !service.busy());
            assertThat(service.status().state()).isEqualTo(RecordingStatus.State.COMPLETED);
            assertThat(probeReads.get()).isEqualTo(1);
            assertThat(probes.status().state()).isEqualTo("FAILED");
            assertThat(store.readDiagnostics(id).recording().state()).isEqualTo(RecordingStatus.State.COMPLETED);
            assertThat(Files.readAllLines(store.path(id)).size()).isGreaterThan(5);
            assertThat(Files.readString(temp.resolve(probes.status().fileName().replace(".csv", ".json"))))
                    .contains("Synthetic optional probe failure", "FAILED");
        } finally { service.shutdown(); }
    }


    @Test
    @Timeout(15)
    void optionalProbeStartupDoesNotConsumeThePrimaryStaleTimeout() throws Exception {
        var store = new CsvRecordingStore(temp.toString());
        var probes = mock(ProbeRecorder.class);
        var opened = new CountDownLatch(1);
        doAnswer(invocation -> {
            // Longer than the primary five-second stale-source limit.
            Thread.sleep(5100);
            opened.countDown();
            return null;
        }).when(probes).open(any(UUID.class));
        var service = new RecordingService(List.of(advancingSource(0)), store,
                () -> new JavaPollingTimer(500_000), settings(), new RecordingLabelsService(), probes);
        try {
            UUID id = UUID.fromString(service.start().recordingId());
            assertThat(opened.await(8, TimeUnit.SECONDS)).isTrue();
            await(() -> service.status().samples() >= 5);
            service.stop();
            await(() -> !service.busy());
            assertThat(service.status().state()).isEqualTo(RecordingStatus.State.COMPLETED);
            assertThat(store.readDiagnostics(id).recording().samples()).isGreaterThanOrEqualTo(5);
        } finally { service.shutdown(); }
    }

    @Test
    void primaryCsvIsFlushedBeforeWaitingForOptionalProbeOutput() throws Exception {
        var store = new CsvRecordingStore(temp.toString());
        var probes = mock(ProbeRecorder.class);
        var probe = mock(ProbeRecorder.Session.class);
        var entered = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        doReturn(probe).when(probes).open(any(UUID.class));
        doAnswer(invocation -> {
            entered.countDown();
            if (!release.await(5, TimeUnit.SECONDS)) throw new IOException("Probe drain gate timed out");
            return null;
        }).when(probe).close();
        var service = new RecordingService(List.of(advancingSource(0)), store,
                () -> new JavaPollingTimer(500_000), settings(), new RecordingLabelsService(), probes);
        try {
            UUID id = UUID.fromString(service.start().recordingId());
            await(() -> service.status().samples() >= 5);
            service.stop();
            assertThat(entered.await(5, TimeUnit.SECONDS)).isTrue();
            assertThat(service.active(id)).isTrue();
            assertThat(service.status().state()).isEqualTo(RecordingStatus.State.STOPPING);
            // STOPPING snapshots predate the writer drain; captured minus drops is the final row count.
            var capture = service.status().diagnostics();
            assertThat(Files.readAllLines(store.path(id)))
                    .hasSize((int) (capture.capturedSamples() - capture.queueDrops()) + 1);
            assertThat(Files.exists(store.diagnosticsPath(id))).isFalse();
            release.countDown();
            await(() -> !service.busy());
            assertThat(service.status().state()).isEqualTo(RecordingStatus.State.COMPLETED);
            assertThat(Files.exists(store.diagnosticsPath(id))).isTrue();
        } finally {
            release.countDown();
            service.shutdown();
        }
    }

    @Test
    void diagnosticGraphicsSamplingContinuesWhilePhysicsPacketIsFrozen() throws Exception {
        var store = new CsvRecordingStore(temp.toString());
        var reads = new java.util.concurrent.atomic.AtomicInteger();
        var closed = new AtomicBoolean();
        var probes = new ProbeRecorder(new ProbeSettings(true, 20, 10, 100), new ChannelsSettings(false, 20, null),
                () -> {
                    Thread owner = Thread.currentThread();
                    return new ProbeSource() {
                        @Override public List<ProbePage> pages() {
                            return List.of(new ProbePage("graphics", "synthetic", 4, true, null));
                        }
                        @Override public List<ProbeSnapshot> read() {
                            assertThat(Thread.currentThread()).isSameAs(owner);
                            int packet = reads.incrementAndGet();
                            long now = System.nanoTime();
                            return List.of(new ProbeSnapshot("graphics", now, now, packet, packet,
                                    true, new byte[] {(byte) packet, 0, 0, 0}));
                        }
                        @Override public void close() {
                            assertThat(Thread.currentThread()).isSameAs(owner);
                            closed.set(true);
                        }
                    };
                }, new ProbeRecordingStore(store));
        var frozenPhysics = new TelemetrySourceFactory() {
            @Override public boolean supported() { return true; }
            @Override public TelemetrySource open() {
                return new TelemetrySource() {
                    @Override public TelemetryFrame read() {
                        return new TelemetryFrame(42, 0, 0, 20, 1, 1000, 0, 0);
                    }
                    @Override public void close() { }
                };
            }
        };
        var service = new RecordingService(List.of(frozenPhysics), store,
                () -> new JavaPollingTimer(500_000), settings(), new RecordingLabelsService(), probes);
        try {
            service.start();
            await(() -> reads.get() >= 3);
            service.stop();
            await(() -> !service.busy());
            assertThat(service.status().state()).isEqualTo(RecordingStatus.State.COMPLETED);
            assertThat(service.status().samples()).isEqualTo(1);
            assertThat(probes.status().written()).isGreaterThanOrEqualTo(3);
            assertThat(probes.status().state()).isEqualTo("COMPLETED");
            assertThat(closed.get()).isTrue();
            assertThat(Files.readAllLines(temp.resolve(probes.status().fileName())))
                    .hasSize((int) probes.status().written() + 1);
        } finally { service.shutdown(); }
    }

}
