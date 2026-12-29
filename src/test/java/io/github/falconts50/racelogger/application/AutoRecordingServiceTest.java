package io.github.falconts50.racelogger.application;

import io.github.falconts50.racelogger.application.timing.PollingTimer;
import io.github.falconts50.racelogger.application.diagnostics.SessionDiagnostics;
import io.github.falconts50.racelogger.application.timing.PollingTimerFactory;
import io.github.falconts50.racelogger.configuration.AutoRecordingSettings;
import io.github.falconts50.racelogger.configuration.CaptureSettings;
import io.github.falconts50.racelogger.application.measurement.ProbeRecorder;
import io.github.falconts50.racelogger.domain.TelemetryFrame;
import io.github.falconts50.racelogger.domain.Simulator;
import io.github.falconts50.racelogger.infrastructure.persistence.ProbeRecordingStore;
import io.github.falconts50.racelogger.infrastructure.persistence.RecordingArchive;
import io.github.falconts50.racelogger.infrastructure.persistence.RecordingCsvFormat;
import io.github.falconts50.racelogger.infrastructure.persistence.RecordingLibrary;
import io.github.falconts50.racelogger.domain.TelemetrySource;
import io.github.falconts50.racelogger.domain.TelemetrySourceFactory;
import io.github.falconts50.racelogger.domain.TelemetryUnavailableException;
import io.github.falconts50.racelogger.infrastructure.persistence.CsvRecordingStore;
import io.github.falconts50.racelogger.infrastructure.timing.JavaPollingTimer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.never;

@Timeout(15)
class AutoRecordingServiceTest {
    @TempDir Path temp;

    @Test
    void waitsWithoutCreatingFilesUntilFreshActiveTelemetryArrives() throws Exception {
        var source = new FakeSimulator(Mode.ABSENT);
        try (var fixture = fixture(source)) {
            fixture.automatic.ready();
            await(() -> source.attempts.get() > 0);
            assertThat(fixture.store.list()).isEmpty();
            assertThat(fixture.recordings.status().state()).isEqualTo(RecordingStatus.State.IDLE);

            source.mode.set(Mode.ZERO);
            await(() -> source.reads.get() >= 4);
            assertThat(fixture.automatic.status().state()).isEqualTo(AutoRecordingStatus.State.WAITING_FOR_SESSION);
            assertThat(fixture.store.list()).isEmpty();

            source.mode.set(Mode.ACTIVE_STATIONARY);
            await(() -> fixture.recordings.status().samples() >= 5);
            assertThat(fixture.automatic.status().state()).isEqualTo(AutoRecordingStatus.State.RECORDING);
            assertThat(fixture.recordings.status().latest().speedKmh()).isZero();
            assertThat(fixture.store.list()).hasSize(1);
            assertThat(source.closed.get()).isEqualTo(1); // The probe closes before the collector opens.
        }
        source.assertReleasedAndConfined();
    }

    @Test
    void finishesAnUndrivenSessionAndRecordsTheNextOneInAnotherFile() throws Exception {
        var source = new FakeSimulator(Mode.ACTIVE_STATIONARY);
        try (var fixture = fixture(source)) {
            fixture.automatic.ready();
            await(() -> fixture.recordings.status().samples() >= 5);
            UUID first = UUID.fromString(fixture.recordings.status().recordingId());

            source.mode.set(Mode.ZERO);
            await(() -> !fixture.recordings.busy()
                    && fixture.recordings.status().state() == RecordingStatus.State.COMPLETED
                    && fixture.automatic.status().state() == AutoRecordingStatus.State.WAITING_FOR_SESSION);
            long firstSamples = fixture.recordings.status().samples();
            assertThat(fixture.recordings.mayAutomaticallyRestart()).isTrue();
            assertThat(Files.readAllLines(fixture.store.path(first))).hasSize((int) firstSamples + 1);
            assertThat(fixture.store.list()).containsExactly(first);
            var diagnostics = fixture.store.readDiagnostics(first);
            assertThat(diagnostics.trigger()).isEqualTo(SessionDiagnostics.Trigger.AUTOMATIC);
            assertThat(diagnostics.terminationReason()).isEqualTo(SessionDiagnostics.TerminationReason.SESSION_ENDED);
            assertThat(diagnostics.recording().samples()).isEqualTo(firstSamples);

            source.mode.set(Mode.ACTIVE_STATIONARY);
            await(() -> fixture.recordings.status().state() == RecordingStatus.State.RECORDING
                    && !first.toString().equals(fixture.recordings.status().recordingId())
                    && fixture.recordings.status().samples() >= 5);
            UUID second = UUID.fromString(fixture.recordings.status().recordingId());
            assertThat(fixture.store.list()).containsExactlyInAnyOrder(first, second);

            fixture.automatic.stopManually();
            await(() -> !fixture.recordings.busy());
            assertThat(fixture.automatic.status().state()).isEqualTo(AutoRecordingStatus.State.PAUSED);
            int opensAfterStop = source.opened.get();
            assertRemains(() -> !fixture.recordings.busy() && source.opened.get() == opensAfterStop);
            assertThat(Files.readAllLines(fixture.store.path(second)))
                    .hasSize((int) fixture.recordings.status().samples() + 1);
        }
        source.assertReleasedAndConfined();
    }

    @Test
    void finishRejectsDuplicateAndRearmWhileSourceIsClosing() throws Exception {
        var source = new FakeSimulator(Mode.ACTIVE_STATIONARY);
        var gate = new CloseGate();
        source.firstCloseGate = gate;
        try (var fixture = new Fixture(source, temp, () -> new JavaPollingTimer(500_000), false)) {
            fixture.automatic.ready();
            var id = UUID.fromString(fixture.automatic.startManually().recordingId());
            try {
                await(() -> fixture.recordings.status().samples() >= 5);
                fixture.automatic.finishCurrent(id);
                assertThat(gate.entered.await(5, TimeUnit.SECONDS)).isTrue();
                assertThatThrownBy(() -> fixture.automatic.finishCurrent(id))
                        .isInstanceOf(IllegalStateException.class);
                assertThatThrownBy(() -> fixture.automatic.setEnabled(true))
                        .isInstanceOf(IllegalStateException.class).hasMessageContaining("Wait");
                assertThat(fixture.automatic.status().enabled()).isFalse();
            } finally {
                gate.release.countDown();
            }
            await(() -> !fixture.recordings.busy());
            assertThat(fixture.recordings.status().state()).isEqualTo(RecordingStatus.State.COMPLETED);
            fixture.automatic.setEnabled(true);
            await(() -> fixture.recordings.busy() && fixture.recordings.status().samples() >= 5);
            assertThatThrownBy(() -> fixture.automatic.finishCurrent(id)).isInstanceOf(IllegalStateException.class);
            assertThat(fixture.automatic.status().enabled()).isTrue();
            assertThat(fixture.recordings.status().recordingId()).isNotEqualTo(id.toString());
        }
        source.assertReleasedAndConfined();
    }

    @Test
    void finishCurrentClosesCsvAndDiagnosticsWithoutExitingAppOrInstantlyRestarting() throws Exception {
        var source = new FakeSimulator(Mode.ACTIVE_STATIONARY);
        try (var fixture = fixture(source)) {
            fixture.automatic.ready();
            await(() -> fixture.recordings.status().samples() >= 5);
            var activeId = UUID.fromString(fixture.recordings.status().recordingId());
            assertThatThrownBy(() -> fixture.automatic.finishCurrent(UUID.randomUUID()))
                    .isInstanceOf(IllegalStateException.class);
            assertThat(fixture.automatic.status().enabled()).isTrue();
            assertThat(fixture.recordings.active(activeId)).isTrue();
            var stop = fixture.automatic.finishCurrent(activeId);
            assertThat(stop.state()).isEqualTo(RecordingStatus.State.STOPPING);
            await(() -> !fixture.recordings.busy());
            assertThat(fixture.recordings.status().state()).isEqualTo(RecordingStatus.State.COMPLETED);
            assertThat(fixture.automatic.status().enabled()).isFalse();
            assertThat(fixture.automatic.status().state()).isEqualTo(AutoRecordingStatus.State.PAUSED);
            assertThat(fixture.store.list()).containsExactly(activeId);
            assertThat(fixture.store.readDiagnostics(activeId).terminationReason())
                    .isEqualTo(SessionDiagnostics.TerminationReason.MANUAL_STOP);
            int opened = source.opened.get();
            assertRemains(() -> !fixture.recordings.busy() && source.opened.get() == opened);
            assertThatThrownBy(() -> fixture.automatic.finishCurrent(activeId))
                    .isInstanceOf(IllegalStateException.class).hasMessageContaining("No recording");

            // The application is still alive: re-enable detection for a different outing.
            source.mode.set(Mode.ABSENT);
            fixture.automatic.setEnabled(true);
            await(() -> fixture.automatic.status().enabled());
            assertThat(fixture.automatic.status().state()).isNotEqualTo(AutoRecordingStatus.State.PAUSED);
        }
        source.assertReleasedAndConfined();
    }

    @Test
    void sessionAbortedDuringHandoffStillFinishesWhenTheCollectorOnlySeesZeros() throws Exception {
        var source = new FakeSimulator(Mode.ACTIVE_STATIONARY);
        var gate = new CloseGate();
        source.firstCloseGate = gate;
        try (var fixture = fixture(source)) {
            fixture.automatic.ready();
            assertThat(gate.entered.await(5, TimeUnit.SECONDS)).isTrue();
            source.mode.set(Mode.ZERO);
            gate.release.countDown();

            await(() -> !fixture.recordings.busy()
                    && fixture.recordings.status().state() == RecordingStatus.State.COMPLETED
                    && fixture.automatic.status().state() == AutoRecordingStatus.State.WAITING_FOR_SESSION);
            var completed = fixture.recordings.status();
            assertThat(completed.message()).contains("Session ended");
            assertThat(completed.samples()).isPositive();
            assertThat(completed.latest().rpm()).isZero();
            assertThat(completed.latest().speedKmh()).isZero();
            assertThat(fixture.recordings.mayAutomaticallyRestart()).isTrue();
            assertThat(fixture.automatic.status().enabled()).isTrue();
            assertThat(fixture.store.list()).containsExactly(UUID.fromString(completed.recordingId()));
            assertRemains(() -> !fixture.recordings.busy());
        } finally {
            gate.release.countDown();
        }
        source.assertReleasedAndConfined();
    }

    @Test
    void gameDisappearingDuringHandoffReturnsToWaitingAndRecoversAutomatically() throws Exception {
        var source = new FakeSimulator(Mode.ACTIVE_STATIONARY);
        var gate = new CloseGate();
        source.firstCloseGate = gate;
        try (var fixture = fixture(source)) {
            fixture.automatic.ready();
            assertThat(gate.entered.await(5, TimeUnit.SECONDS)).isTrue();
            source.mode.set(Mode.ABSENT);
            gate.release.countDown();

            await(() -> !fixture.recordings.busy()
                    && fixture.recordings.status().state() == RecordingStatus.State.COMPLETED
                    && fixture.automatic.status().state() == AutoRecordingStatus.State.WAITING_FOR_GAME);
            assertThat(fixture.recordings.status().recordingId()).isNull();
            assertThat(fixture.recordings.mayAutomaticallyRestart()).isTrue();
            assertThat(fixture.automatic.status().enabled()).isTrue();
            assertThat(fixture.store.list()).isEmpty();

            source.mode.set(Mode.ACTIVE_STATIONARY);
            await(() -> fixture.recordings.status().samples() >= 5);
            assertThat(fixture.automatic.status().state()).isEqualTo(AutoRecordingStatus.State.RECORDING);
            assertThat(fixture.store.list()).hasSize(1);
        } finally {
            gate.release.countDown();
        }
        source.assertReleasedAndConfined();
    }

    @Test
    void unexpectedProbeIoFailurePausesInsteadOfPretendingTheGameIsAbsent() throws Exception {
        var source = new FakeSimulator(Mode.ACTIVE_STATIONARY);
        source.openFailure = new IOException("Mapping access denied");
        try (var fixture = fixture(source)) {
            fixture.automatic.ready();
            await(() -> fixture.automatic.status().state() == AutoRecordingStatus.State.PAUSED);
            assertThat(fixture.automatic.status().message()).contains("Mapping access denied");
            assertThat(fixture.automatic.status().enabled()).isFalse();
            assertThat(fixture.store.list()).isEmpty();
            assertThat(source.opened.get()).isZero();
            assertRemains(() -> source.attempts.get() == 1);
        }
    }

    @Test
    void unexpectedCaptureOpenFailureDuringHandoffStillPausesAutomation() throws Exception {
        var source = new FakeSimulator(Mode.ACTIVE_STATIONARY);
        var gate = new CloseGate();
        source.firstCloseGate = gate;
        try (var fixture = fixture(source)) {
            fixture.automatic.ready();
            assertThat(gate.entered.await(5, TimeUnit.SECONDS)).isTrue();
            source.openFailure = new IOException("Mapping access denied");
            gate.release.countDown();

            await(() -> fixture.automatic.status().state() == AutoRecordingStatus.State.PAUSED);
            assertThat(fixture.recordings.status().state()).isEqualTo(RecordingStatus.State.FAILED);
            assertThat(fixture.recordings.status().message()).isEqualTo("Mapping access denied");
            assertThat(fixture.recordings.mayAutomaticallyRestart()).isFalse();
            assertThat(fixture.store.list()).isEmpty();
            assertRemains(() -> source.attempts.get() == 2);
        } finally {
            gate.release.countDown();
        }
        source.assertReleasedAndConfined();
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void stopOrDisableDuringProbeClosePreventsThePendingAutomaticStart(boolean manualStop) throws Exception {
        var source = new FakeSimulator(Mode.ACTIVE_STATIONARY);
        var gate = new CloseGate();
        source.firstCloseGate = gate;
        try (var fixture = fixture(source)) {
            fixture.automatic.ready();
            assertThat(gate.entered.await(5, TimeUnit.SECONDS)).isTrue();
            if (manualStop) fixture.automatic.stopManually();
            else fixture.automatic.setEnabled(false);
            gate.release.countDown();
            await(() -> source.closed.get() == 1);

            assertRemains(() -> source.opened.get() == 1 && !fixture.recordings.busy());
            assertThat(fixture.store.list()).isEmpty();
            assertThat(fixture.automatic.status().enabled()).isFalse();
            assertThat(fixture.automatic.status().state()).isEqualTo(manualStop
                    ? AutoRecordingStatus.State.PAUSED : AutoRecordingStatus.State.DISABLED);
        } finally {
            gate.release.countDown();
        }
        source.assertReleasedAndConfined();
    }

    @Test
    void timerFailurePausesAutomationInsteadOfRepeatedlyStartingRecordings() throws Exception {
        var source = new FakeSimulator(Mode.ACTIVE_STATIONARY);
        var timerAttempts = new AtomicInteger();
        PollingTimerFactory failingTimer = () -> {
            timerAttempts.incrementAndGet();
            throw new IOException("Test timer unavailable");
        };
        try (var fixture = new Fixture(source, temp, failingTimer)) {
            fixture.automatic.ready();
            await(() -> fixture.automatic.status().state() == AutoRecordingStatus.State.PAUSED);
            assertThat(fixture.recordings.status().state()).isEqualTo(RecordingStatus.State.FAILED);
            assertThat(fixture.recordings.status().message()).isEqualTo("Test timer unavailable");
            assertThat(fixture.store.list()).isEmpty();
            assertRemains(() -> timerAttempts.get() == 1 && source.opened.get() == 2);

            fixture.automatic.setEnabled(true);
            await(() -> timerAttempts.get() == 2
                    && fixture.automatic.status().state() == AutoRecordingStatus.State.PAUSED);
            assertThat(fixture.store.list()).isEmpty();
            assertRemains(() -> timerAttempts.get() == 2 && source.opened.get() == 4);
        }
        source.assertReleasedAndConfined();
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void enablingDuringAnExistingRecordingStillPausesAfterItsTimerFails(boolean automaticStart) throws Exception {
        var source = new FakeSimulator(Mode.ACTIVE_STATIONARY);
        var failWait = new AtomicBoolean();
        var timerAttempts = new AtomicInteger();
        var timersClosed = new AtomicInteger();
        PollingTimerFactory timers = () -> {
            timerAttempts.incrementAndGet();
            return new PollingTimer() {
                private final JavaPollingTimer delegate = new JavaPollingTimer(500_000);

                @Override public String mode() { return delegate.mode(); }
                @Override public long requestedNanos() { return delegate.requestedNanos(); }
                @Override public void awaitNextPoll() throws IOException {
                    if (failWait.get()) throw new IOException("Test timer failed during recording");
                    delegate.awaitNextPoll();
                }
                @Override public void close() {
                    delegate.close();
                    timersClosed.incrementAndGet();
                }
            };
        };
        try (var fixture = new Fixture(source, temp, timers, automaticStart)) {
            fixture.automatic.ready();
            if (!automaticStart) fixture.automatic.startManually();
            await(() -> fixture.recordings.status().samples() >= 5);
            UUID id = UUID.fromString(fixture.recordings.status().recordingId());

            fixture.automatic.setEnabled(true); // Enable mid-manual-run, or redundantly enable an automatic run.
            failWait.set(true);
            await(() -> fixture.automatic.status().state() == AutoRecordingStatus.State.PAUSED);
            assertThat(fixture.recordings.status().state()).isEqualTo(RecordingStatus.State.FAILED);
            assertThat(fixture.recordings.status().message()).isEqualTo("Test timer failed during recording");
            assertThat(fixture.store.list()).containsExactly(id);
            assertThat(Files.readAllLines(fixture.store.path(id)))
                    .hasSize((int) fixture.recordings.status().samples() + 1);
            assertThat(timersClosed.get()).isEqualTo(1);
            int opensAfterFailure = source.opened.get();
            assertRemains(() -> timerAttempts.get() == 1 && source.opened.get() == opensAfterFailure
                    && !fixture.recordings.busy() && !fixture.automatic.status().enabled());
        }
        source.assertReleasedAndConfined();
    }

    @Test
    void unwritableRecordingDirectoryPausesAutomationInsteadOfRetrying() throws Exception {
        var source = new FakeSimulator(Mode.ACTIVE_STATIONARY);
        Path occupied = temp.resolve("regular-file");
        Files.writeString(occupied, "A file cannot be used as the recording directory");
        try (var fixture = new Fixture(source, occupied, () -> new JavaPollingTimer(500_000))) {
            fixture.automatic.ready();
            await(() -> fixture.automatic.status().state() == AutoRecordingStatus.State.PAUSED);
            assertThat(fixture.recordings.status().state()).isEqualTo(RecordingStatus.State.FAILED);
            assertThat(fixture.recordings.status().recordingId()).isNull();
            assertThat(Files.readString(occupied)).isEqualTo("A file cannot be used as the recording directory");
            assertRemains(() -> source.opened.get() == 2 && !fixture.recordings.busy());
        }
        source.assertReleasedAndConfined();
    }

    @Test
    void staleProbeReopensAndDisableAndShutdownReleaseMappingsOnTheirOwner() throws Exception {
        var source = new FakeSimulator(Mode.FROZEN);
        try (var fixture = fixture(source)) {
            fixture.automatic.ready();
            await(() -> source.opened.get() >= 2);
            assertThat(fixture.store.list()).isEmpty();
            assertThat(source.closed.get()).isGreaterThanOrEqualTo(1);

            fixture.automatic.setEnabled(false);
            await(() -> source.active.get() == 0);
            int opensWhileDisabled = source.opened.get();
            assertRemains(() -> source.opened.get() == opensWhileDisabled);

            fixture.automatic.setEnabled(true);
            await(() -> source.opened.get() > opensWhileDisabled && source.active.get() == 1);
            fixture.automatic.shutdown();
            assertThat(source.active.get()).isZero();
            assertThat(fixture.store.list()).isEmpty();
        }
        source.assertReleasedAndConfined();
    }

    @Test
    void capturesTwoGamesInOneProcessWithoutSharingSchemaOrPollingTheOtherGameDuringCapture() throws Exception {
        var evo = new FakeSimulator(Simulator.EVO, Mode.ZERO);
        var rally = new FakeSimulator(Mode.ACTIVE_STATIONARY);
        var factories = List.<TelemetrySourceFactory>of(evo, rally);
        var store = new CsvRecordingStore(temp.toString());
        var probes = mock(ProbeRecorder.class);
        var recordings = new RecordingService(factories, store, () -> new JavaPollingTimer(500_000),
                new CaptureSettings(CaptureSettings.TimerMode.JAVA_PARK, 500, 8192, 1),
                new RecordingLabelsService(), probes);
        var automatic = new AutoRecordingService(recordings, factories, new AutoRecordingSettings(true, 20, 100));
        try {
            automatic.ready();
            await(() -> recordings.activeSimulator() == Simulator.RALLY && recordings.status().samples() >= 5);
            UUID rallyId = UUID.fromString(recordings.status().recordingId());
            assertThat(automatic.simulatorName()).isEqualTo("Assetto Corsa Rally");
            int evoProbeAttempts = evo.attempts.get();
            evo.mode.set(Mode.ACTIVE_STATIONARY);
            assertRemains(() -> recordings.activeSimulator() == Simulator.RALLY && evo.attempts.get() == evoProbeAttempts);

            rally.mode.set(Mode.ZERO);
            await(() -> {
                // The selected simulator can change before the new recording status is published.
                var current = recordings.status();
                return current.state() == RecordingStatus.State.RECORDING
                        && current.samples() >= 5
                        && !rallyId.toString().equals(current.recordingId())
                        && recordings.activeSimulator() == Simulator.EVO;
            });
            UUID evoId = UUID.fromString(recordings.status().recordingId());
            assertThat(automatic.simulatorName()).isEqualTo("Assetto Corsa EVO");
            evo.mode.set(Mode.ZERO);
            await(() -> !recordings.busy() && automatic.status().state() == AutoRecordingStatus.State.WAITING_FOR_SESSION);
            assertThat(store.list()).containsExactlyInAnyOrder(rallyId, evoId);
            var rallyRows = Files.readAllLines(store.path(rallyId));
            var evoRows = Files.readAllLines(store.path(evoId));
            assertThat(rallyRows.getFirst()).isEqualTo(RecordingCsvFormat.RALLY.header());
            assertThat(rallyRows.get(1).split(",")).hasSize(9);
            assertThat(evoRows.getFirst()).isEqualTo(RecordingCsvFormat.EVO_STEERING.header());
            assertThat(evoRows.get(1).split(",", -1)).hasSize(46).endsWith("-90");
            assertThat(evoRows.get(1)).contains(",1.0,-2.0,3.0,4.0,");
            verify(probes).open(rallyId);
            verify(probes, never()).open(evoId);
            verify(probes).skipUnsupported(evoId);

            var library = new RecordingLibrary(store, new ProbeRecordingStore(store), temp.toString(), temp.toString());
            var zip = new ByteArrayOutputStream();
            RecordingArchive.prepare(library.resolve(null), evoId).write(zip);
            var imported = library.archives().save(new ByteArrayInputStream(zip.toByteArray()), () -> false);
            var copy = new CsvRecordingStore(imported.directory().toString());
            assertThat(Files.mismatch(store.path(evoId), copy.path(evoId))).isEqualTo(-1L);
        } finally {
            automatic.shutdown();
            recordings.shutdown();
        }
        evo.assertReleasedAndConfined();
        rally.assertReleasedAndConfined();
    }

    @Test
    void confirmedLiveEvoWinsIfBothGamesStartTogether() throws Exception {
        var evo = new FakeSimulator(Simulator.EVO, Mode.ACTIVE_STATIONARY);
        var rally = new FakeSimulator(Mode.ACTIVE_STATIONARY);
        var factories = List.<TelemetrySourceFactory>of(evo, rally);
        var store = new CsvRecordingStore(temp.toString());
        var recordings = new RecordingService(factories, store, () -> new JavaPollingTimer(500_000),
                new CaptureSettings(CaptureSettings.TimerMode.JAVA_PARK, 500, 8192, 1),
                new RecordingLabelsService(), mock(ProbeRecorder.class));
        var automatic = new AutoRecordingService(recordings, factories, new AutoRecordingSettings(true, 20, 100));
        try {
            automatic.ready();
            await(() -> recordings.status().samples() >= 5);
            assertThat(recordings.activeSimulator()).isEqualTo(Simulator.EVO);
            assertThat(rally.opened.get()).isEqualTo(1);
            assertThat(rally.active.get()).isZero();
            assertThat(store.list()).hasSize(1);
        } finally {
            automatic.shutdown();
            recordings.shutdown();
        }
        evo.assertReleasedAndConfined();
        rally.assertReleasedAndConfined();
    }

    private Fixture fixture(FakeSimulator source) {
        return new Fixture(source, temp, () -> new JavaPollingTimer(500_000));
    }

    private static void await(BooleanSupplier condition) throws InterruptedException {
        long deadline = System.nanoTime() + Duration.ofSeconds(6).toNanos();
        while (!condition.getAsBoolean() && System.nanoTime() < deadline) Thread.sleep(5);
        assertThat(condition.getAsBoolean()).as("condition reached before deadline").isTrue();
    }

    private static void assertRemains(BooleanSupplier condition) throws InterruptedException {
        long deadline = System.nanoTime() + Duration.ofMillis(250).toNanos();
        do {
            assertThat(condition.getAsBoolean()).isTrue();
            Thread.sleep(5);
        } while (System.nanoTime() < deadline);
    }

    private static final class Fixture implements AutoCloseable {
        final CsvRecordingStore store;
        final RecordingService recordings;
        final AutoRecordingService automatic;

        Fixture(FakeSimulator source, Path directory, PollingTimerFactory timers) {
            this(source, directory, timers, true);
        }

        Fixture(FakeSimulator source, Path directory, PollingTimerFactory timers, boolean automaticEnabled) {
            store = new CsvRecordingStore(directory.toString());
            recordings = new RecordingService(List.of(source), store, timers,
                    new CaptureSettings(CaptureSettings.TimerMode.JAVA_PARK, 500, 8192, 1), new RecordingLabelsService(), mock(ProbeRecorder.class));
            automatic = new AutoRecordingService(recordings, List.of(source),
                    new AutoRecordingSettings(automaticEnabled, 20, 100));
        }

        @Override public void close() {
            automatic.shutdown();
            recordings.shutdown();
        }
    }

    private enum Mode { ABSENT, ZERO, ACTIVE_STATIONARY, FROZEN }

    private static final class CloseGate {
        final CountDownLatch entered = new CountDownLatch(1);
        final CountDownLatch release = new CountDownLatch(1);
    }

    private static final class FakeSimulator implements TelemetrySourceFactory {
        final Simulator simulator;
        final AtomicReference<Mode> mode;
        final AtomicInteger attempts = new AtomicInteger();
        final AtomicInteger opened = new AtomicInteger();
        final AtomicInteger closed = new AtomicInteger();
        final AtomicInteger active = new AtomicInteger();
        final AtomicInteger peakActive = new AtomicInteger();
        final AtomicInteger reads = new AtomicInteger();
        final AtomicInteger packet = new AtomicInteger();
        final AtomicReference<String> ownershipViolation = new AtomicReference<>();
        volatile CloseGate firstCloseGate;
        volatile IOException openFailure;

        FakeSimulator(Mode mode) { this(Simulator.RALLY, mode); }

        FakeSimulator(Simulator simulator, Mode mode) {
            this.simulator = simulator;
            this.mode = new AtomicReference<>(mode);
        }

        @Override public Simulator simulator() { return simulator; }

        @Override public boolean supported() { return true; }

        @Override public TelemetrySource open() throws IOException {
            attempts.incrementAndGet();
            if (openFailure != null) throw openFailure;
            if (mode.get() == Mode.ABSENT) throw new TelemetryUnavailableException("Game not running");
            Thread owner = Thread.currentThread();
            int number = opened.incrementAndGet();
            peakActive.accumulateAndGet(active.incrementAndGet(), Math::max);
            return new TelemetrySource() {
                private boolean released;

                @Override public SessionState sessionState() {
                    if (simulator == Simulator.RALLY) return SessionState.UNKNOWN;
                    return mode.get() == Mode.ACTIVE_STATIONARY ? SessionState.LIVE : SessionState.INACTIVE;
                }

                @Override public TelemetryFrame read() {
                    checkOwner(owner, "read");
                    reads.incrementAndGet();
                    Mode current = mode.get();
                    int id = current == Mode.FROZEN ? 123 : packet.incrementAndGet();
                    if (current == Mode.ZERO || current == Mode.ABSENT)
                        return new TelemetryFrame(id, 0, 0, 0, 0, 0, 0, 0);
                    if (simulator == Simulator.EVO)
                        return new TelemetryFrame(id, 0, 0, 20, 0, 1200, -.25f, 0,
                                new TelemetryFrame.WheelSpeeds(1, -2, 3, 4), null, null, -90);
                    return new TelemetryFrame(id, 0, 0, 20, 0, 1200, 0, 0);
                }

                @Override public void close() throws IOException {
                    checkOwner(owner, "close");
                    if (released) throw new IOException("Source closed twice");
                    released = true;
                    try {
                        CloseGate gate = firstCloseGate;
                        if (number == 1 && gate != null) {
                            gate.entered.countDown();
                            if (!gate.release.await(5, TimeUnit.SECONDS)) throw new IOException("Probe close gate timed out");
                        }
                    } catch (InterruptedException interrupted) {
                        Thread.currentThread().interrupt();
                        throw new IOException(interrupted);
                    } finally {
                        closed.incrementAndGet();
                        active.decrementAndGet();
                    }
                }
            };
        }

        private void checkOwner(Thread owner, String operation) {
            if (Thread.currentThread() != owner) ownershipViolation.compareAndSet(null, operation + " used a foreign thread");
        }

        void assertReleasedAndConfined() {
            assertThat(ownershipViolation.get()).isNull();
            assertThat(active.get()).isZero();
            assertThat(closed.get()).isEqualTo(opened.get());
            assertThat(peakActive.get()).isEqualTo(1);
        }
    }
}
