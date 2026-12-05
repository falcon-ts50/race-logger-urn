package io.github.falconts50.racelogger.infrastructure.simulator.acr;

import io.github.falconts50.racelogger.domain.TelemetryUnavailableException;
import io.github.falconts50.racelogger.infrastructure.simulator.PhysicsPrefix;
import io.github.falconts50.racelogger.infrastructure.simulator.WindowsMapping;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;

import java.io.IOException;
import java.lang.foreign.Arena;
import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.Linker;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.SymbolLookup;
import java.lang.invoke.MethodHandle;
import java.nio.charset.StandardCharsets;
import java.util.UUID;

import static java.lang.foreign.ValueLayout.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@EnabledOnOs(OS.WINDOWS)
@Timeout(10)
class WindowsMappingTest {
    @Test
    void absentMappingHasRecoverableTypeAndCapturedFileNotFoundCode() {
        assertUnavailable(uniqueName());
    }

    @Test
    void existingObjectOfWrongTypeRemainsAFatalIoFailure() throws Throwable {
        String name = uniqueName();
        try (Arena arena = Arena.ofConfined()) {
            var kernel = SymbolLookup.libraryLookup("Kernel32.dll", arena);
            var create = bind(kernel, "CreateEventW", FunctionDescriptor.of(ADDRESS, ADDRESS, JAVA_INT, JAVA_INT, ADDRESS));
            var close = bind(kernel, "CloseHandle", FunctionDescriptor.of(JAVA_INT, ADDRESS));
            MemorySegment event = (MemorySegment) create.invokeExact(MemorySegment.NULL, 0, 0, wideName(arena, name));
            assertThat(event.address()).isNotZero();
            try {
                // Events and file mappings share the named-object namespace. Type mismatch is error 6.
                assertThatThrownBy(() -> WindowsMapping.open(name, PhysicsPrefix.SIZE))
                        .isExactlyInstanceOf(IOException.class).hasMessageContaining("Win32 error 6");
            } finally {
                assertThat((int) close.invokeExact(event)).isNotZero();
            }
        }
    }

    @Test
    void opensReadsAndReleasesARealMappingWithoutLeakingItsHandle() throws Throwable {
        String name = uniqueName();
        try (Arena arena = Arena.ofConfined()) {
            var kernel = SymbolLookup.libraryLookup("Kernel32.dll", arena);
            var create = bind(kernel, "CreateFileMappingW",
                    FunctionDescriptor.of(ADDRESS, ADDRESS, ADDRESS, JAVA_INT, JAVA_INT, JAVA_INT, ADDRESS));
            var close = bind(kernel, "CloseHandle", FunctionDescriptor.of(JAVA_INT, ADDRESS));
            // INVALID_HANDLE_VALUE + PAGE_READWRITE creates a zero-filled page-file-backed mapping.
            MemorySegment owner = (MemorySegment) create.invokeExact(MemorySegment.ofAddress(-1L),
                    MemorySegment.NULL, 0x04, 0, (int) PhysicsPrefix.SIZE, wideName(arena, name));
            assertThat(owner.address()).isNotZero();
            try {
                try (WindowsMapping mapping = WindowsMapping.open(name, PhysicsPrefix.SIZE)) {
                    assertThat(mapping.data().byteSize()).isEqualTo(PhysicsPrefix.SIZE);
                    assertThat(PhysicsPrefix.packetId(mapping.data())).isZero();
                }
            } finally {
                assertThat((int) close.invokeExact(owner)).isNotZero();
            }
            // Once both the owner and reader release their references, the named object must disappear.
            assertUnavailable(name);
        }
    }

    private static MethodHandle bind(SymbolLookup kernel, String name, FunctionDescriptor descriptor) {
        return Linker.nativeLinker().downcallHandle(kernel.find(name).orElseThrow(), descriptor);
    }

    private static MemorySegment wideName(Arena arena, String name) {
        byte[] utf16 = (name + "\0").getBytes(StandardCharsets.UTF_16LE);
        MemorySegment memory = arena.allocate(utf16.length, 2);
        MemorySegment.copy(MemorySegment.ofArray(utf16), 0, memory, 0, utf16.length);
        return memory;
    }

    private static void assertUnavailable(String name) {
        assertThatThrownBy(() -> WindowsMapping.open(name, PhysicsPrefix.SIZE))
                .isInstanceOf(TelemetryUnavailableException.class).hasMessageContaining("Win32 error 2");
    }

    private static String uniqueName() {
        return "Local\\RaceLogger-test-" + UUID.randomUUID();
    }
}
