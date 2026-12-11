package io.github.falconts50.racelogger.infrastructure.simulator.evo;

import org.junit.jupiter.api.Test;

import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

class EvoProcessLifetimeTest {
    @Test
    void detectsExitWithoutPollingTheOperatingSystemAtPhysicsFrequency() {
        var process = mock(ProcessHandle.class);
        when(process.isAlive()).thenReturn(true, false);
        var clock = new AtomicLong();
        var lifetime = new EvoProcessLifetime(process, clock::get);
        assertThat(lifetime.ended()).isFalse();
        for (int i = 0; i < 1000; i++) assertThat(lifetime.ended()).isFalse();
        verify(process, times(1)).isAlive();
        clock.set(500_000_000L);
        assertThat(lifetime.ended()).isTrue();
        // Exit is latched even if another game is started, or a PID is reused.
        when(process.isAlive()).thenReturn(true);
        clock.set(1_000_000_000L);
        assertThat(lifetime.ended()).isTrue();
        verify(process, times(2)).isAlive();
    }

    @Test
    void livingGameSurvivesALongFrozenPauseAndUnavailableIdentityIsNotAnExit() {
        var process = mock(ProcessHandle.class);
        when(process.isAlive()).thenReturn(true);
        var clock = new AtomicLong();
        var lifetime = new EvoProcessLifetime(process, clock::get);
        assertThat(lifetime.ended()).isFalse();
        clock.set(600_000_000_000L);
        assertThat(lifetime.ended()).isFalse();
        assertThat(new EvoProcessLifetime(null, clock::get).ended()).isFalse();
    }

    @Test
    void matchesTheExecutableNotItsParentDirectoryOrASimilarName() {
        assertThat(EvoProcessLifetime.isGame("C:\\Games\\Assetto Corsa EVO\\AssettoCorsaEVO.exe")).isTrue();
        assertThat(EvoProcessLifetime.isGame("C:/Games/ASSETTOCORSAEVO.EXE")).isTrue();
        assertThat(EvoProcessLifetime.isGame("AssettoCorsaEVO.exe")).isTrue();
        assertThat(EvoProcessLifetime.isGame("C:/AssettoCorsaEVO.exe/launcher.exe")).isFalse();
        assertThat(EvoProcessLifetime.isGame("AssettoCorsaEVO-server.exe")).isFalse();
        assertThat(EvoProcessLifetime.isGame("RaceLogger.exe")).isFalse();
    }
}
