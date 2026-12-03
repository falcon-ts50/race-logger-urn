package io.github.falconts50.racelogger.application.desktop;

import io.github.falconts50.racelogger.application.AutoRecordingService;
import io.github.falconts50.racelogger.application.RecordingService;
import io.github.falconts50.racelogger.configuration.DesktopSettings;
import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;

import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.LockSupport;

import static io.github.falconts50.racelogger.application.desktop.DesktopLifetime.ShutdownReason.*;

/** The desktop page owns the server, while the recorder owns flushing its final files. */
@Service
@Slf4j
public final class ApplicationLifecycle {
    public record ShutdownRequested(ApplicationStatus status) {}
    public record PresencePing() {}

    private final AutoRecordingService automatic;
    private final RecordingService recordings;
    private final ConfigurableApplicationContext context;
    private final DesktopSettings settings;
    private final boolean debugControls;
    private final DesktopLifetime lifetime;
    private final ScheduledThreadPoolExecutor scheduler = new ScheduledThreadPoolExecutor(1,
            Thread.ofPlatform().daemon().name("desktop-lifetime").factory());
    private int ticks;

    public ApplicationLifecycle(AutoRecordingService automatic, RecordingService recordings,
                                ConfigurableApplicationContext context, DesktopSettings settings,
                                @Value("${race-logger.debug-controls:false}") boolean debugControls) {
        this.automatic = automatic;
        this.recordings = recordings;
        this.context = context;
        this.settings = settings;
        this.debugControls = debugControls;
        lifetime = new DesktopLifetime(settings);
        scheduler.setExecuteExistingDelayedTasksAfterShutdownPolicy(false);
    }

    @EventListener(ApplicationReadyEvent.class)
    public void ready() {
        if (lifetime.start(System.nanoTime())) scheduler.scheduleWithFixedDelay(this::check, 1, 1, TimeUnit.SECONDS);
    }

    public boolean connect(String id) { return lifetime.connect(id); }
    public void disconnect(String id) { lifetime.disconnect(id, System.nanoTime()); }
    public boolean debugControls() { return debugControls; }

    public ApplicationStatus status() {
        var reason = lifetime.reason();
        return new ApplicationStatus(settings.enabled(), debugControls, reason != null,
                settings.closeGraceSeconds(), settings.startupTimeoutSeconds(), lifetime.openPages(),
                reason == null ? null : reason.name());
    }

    public ApplicationStatus requestShutdown() {
        if (lifetime.requestShutdown(USER_REQUEST)) beginShutdown();
        return status();
    }

    private void check() {
        try {
            if (lifetime.expire(System.nanoTime()) != null) beginShutdown();
            // Ping is answered by the browser's WebSocket implementation, without JS timers.
            // A sleeping computer or delayed pong never counts as a closed page.
            if (++ticks % 30 == 0 && !status().shuttingDown()) context.publishEvent(new PresencePing());
        } catch (RuntimeException failure) {
            log.warn("Desktop lifetime check failed", failure);
        }
    }

    private void beginShutdown() {
        log.info("Application shutdown requested: {}", lifetime.reason());
        try { context.publishEvent(new ShutdownRequested(status())); }
        finally {
            // Allow the POST acknowledgement to reach the page before closing HTTP connections.
            scheduler.schedule(this::finishShutdown, 250, TimeUnit.MILLISECONDS);
        }
    }

    private void finishShutdown() {
        try {
            automatic.shutdown();
            recordings.shutdown();
            if (recordings.busy()) log.warn("Waiting for the recording to finish flushing before application exit");
            // Preserve a recording if a filesystem is slow. Never terminate the writer mid-file.
            while (recordings.busy()) LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(100));
            log.info("Recording files closed; stopping the local server");
        } finally {
            context.close();
        }
    }

    @PreDestroy
    public void close() {
        lifetime.requestShutdown(APPLICATION_STOPPING);
        scheduler.shutdown();
    }
}
