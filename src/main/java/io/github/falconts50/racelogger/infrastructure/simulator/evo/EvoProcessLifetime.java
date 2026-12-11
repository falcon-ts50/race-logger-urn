package io.github.falconts50.racelogger.infrastructure.simulator.evo;

import lombok.extern.slf4j.Slf4j;

import java.time.Duration;
import java.util.function.LongSupplier;

/** Collector-owned identity of the game seen when the mappings are opened. */
@Slf4j
final class EvoProcessLifetime {
    private static final long CHECK_NANOS = Duration.ofMillis(500).toNanos();
    private final ProcessHandle process;
    private final LongSupplier clock;
    private boolean checked, ended;
    private long checkedAt;

    EvoProcessLifetime(ProcessHandle process, LongSupplier clock) {
        this.process = process;
        this.clock = clock;
    }

    static EvoProcessLifetime attach() {
        try (var processes = ProcessHandle.allProcesses()) {
            var matches = processes.filter(p -> p.info().command().map(EvoProcessLifetime::isGame).orElse(false))
                    .limit(2).toList();
            if (matches.size() == 1) {
                var process = matches.getFirst();
                log.debug("Tracking EVO process {} for shared-memory lifetime", process.pid());
                return new EvoProcessLifetime(process, System::nanoTime);
            }
        } catch (SecurityException unavailable) {
            log.debug("Cannot inspect EVO process identity", unavailable);
        }
        // Missing/ambiguous identity is not proof of exit (e.g. restricted process inspection).
        log.debug("No unambiguous EVO process identity available");
        return new EvoProcessLifetime(null, System::nanoTime);
    }

    static boolean isGame(String command) {
        int separator = Math.max(command.lastIndexOf('\\'), command.lastIndexOf('/'));
        return command.substring(separator + 1).equalsIgnoreCase("AssettoCorsaEVO.exe");
    }

    boolean tracked() { return process != null; }

    boolean ended() {
        if (ended || process == null) return ended;
        long now = clock.getAsLong();
        if (!checked || now - checkedAt >= CHECK_NANOS) {
            checked = true;
            checkedAt = now;
            // Retain the original handle, never adopt a newly launched game into old mappings.
            ended = !process.isAlive();
        }
        return ended;
    }
}
