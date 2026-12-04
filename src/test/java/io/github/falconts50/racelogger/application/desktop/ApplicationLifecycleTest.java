package io.github.falconts50.racelogger.application.desktop;

import io.github.falconts50.racelogger.application.AutoRecordingService;
import io.github.falconts50.racelogger.application.RecordingService;
import io.github.falconts50.racelogger.application.RecordingStatus;
import io.github.falconts50.racelogger.application.desktop.ApplicationStatus.ShutdownResult;
import io.github.falconts50.racelogger.configuration.DesktopSettings;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.context.ConfigurableApplicationContext;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

class ApplicationLifecycleTest {
    @ParameterizedTest
    @EnumSource(value = RecordingStatus.State.class, names = {"COMPLETED", "FAILED"})
    void reportsRecordingOutcomeOnlyAfterFilesAreClosed(RecordingStatus.State state) throws Exception {
        var automatic = mock(AutoRecordingService.class);
        var recordings = mock(RecordingService.class);
        var context = mock(ConfigurableApplicationContext.class);
        var flushing = new AtomicBoolean(true);
        var stopRequested = new CountDownLatch(1);
        var serverClosed = new CountDownLatch(1);
        var saved = mock(RecordingStatus.class);
        when(saved.state()).thenReturn(state);
        when(recordings.status()).thenReturn(saved);
        when(recordings.busy()).thenAnswer(ignored -> flushing.get());
        doAnswer(ignored -> { stopRequested.countDown(); return null; }).when(recordings).shutdown();
        doAnswer(ignored -> { serverClosed.countDown(); return null; }).when(context).close();
        var lifecycle = new ApplicationLifecycle(automatic, recordings, context,
                new DesktopSettings(true, 10, 120), false);
        try {
            assertThat(lifecycle.requestShutdown().shuttingDown()).isTrue();
            assertThat(lifecycle.requestShutdown().shutdownReason()).isEqualTo("USER_REQUEST");
            assertThat(lifecycle.connect("late-page")).isFalse();
            assertThat(stopRequested.await(3, TimeUnit.SECONDS)).isTrue();
            var waitingPage = lifecycle.awaitShutdownResult().toCompletableFuture();
            assertThat(waitingPage.isDone()).isFalse();
            verify(context, never()).close();
            flushing.set(false);
            assertThat(serverClosed.await(3, TimeUnit.SECONDS)).isTrue();
            var finalStatus = waitingPage.get(1, TimeUnit.SECONDS);
            assertThat(finalStatus.shutdownResult()).isEqualTo(state == RecordingStatus.State.FAILED
                    ? ShutdownResult.RECORDING_FAILED : ShutdownResult.FINISHED);
            assertThat(lifecycle.status()).isEqualTo(finalStatus);
            var order = inOrder(automatic, recordings, context);
            order.verify(automatic).shutdown();
            order.verify(recordings).shutdown();
            order.verify(context).publishEvent(new ApplicationLifecycle.ShutdownChanged(finalStatus));
            order.verify(context).close();
            verify(automatic, times(1)).shutdown();
        } finally {
            flushing.set(false);
            lifecycle.close();
        }
    }
}
