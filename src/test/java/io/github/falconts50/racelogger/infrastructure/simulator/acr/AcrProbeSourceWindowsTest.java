package io.github.falconts50.racelogger.infrastructure.simulator.acr;

import io.github.falconts50.racelogger.domain.TelemetryUnavailableException;
import io.github.falconts50.racelogger.infrastructure.simulator.WindowsMapping;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;

import java.lang.foreign.Arena;
import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.Linker;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.SymbolLookup;
import java.lang.invoke.MethodHandle;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

import static java.lang.foreign.ValueLayout.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@EnabledOnOs(OS.WINDOWS)
@Timeout(10)
class AcrProbeSourceWindowsTest {
    @Test
    void readsBothMappingsAndReleasesEveryNativeReference() throws Throwable {
        String physics = uniqueName(), graphics = uniqueName();
        try (var physicsOwner = Owner.open(physics, 800); var graphicsOwner = Owner.open(graphics, 1588)) {
            physicsOwner.data.set(JAVA_INT.withOrder(ByteOrder.LITTLE_ENDIAN), 0, 101);
            physicsOwner.data.set(JAVA_BYTE, 799, (byte) 0xA5);
            graphicsOwner.data.set(JAVA_INT.withOrder(ByteOrder.LITTLE_ENDIAN), 0, 13);
            graphicsOwner.data.set(JAVA_BYTE, 1587, (byte) 0x5A);
            try (var source = AcrProbeSourceFactory.open(List.of(
                    new AcrProbeSourceFactory.Request("physics", physics, 800),
                    new AcrProbeSourceFactory.Request("graphics", graphics, 1588)))) {
                assertThat(source.pages()).hasSize(2).allMatch(page -> page.available());
                var snapshots = source.read();
                assertThat(snapshots).hasSize(2);
                assertThat(snapshots.get(0).packetBefore()).isEqualTo(101);
                assertThat(snapshots.get(0).bytes()).hasSize(800);
                assertThat(snapshots.get(0).bytes()[799]).isEqualTo((byte) 0xA5);
                assertThat(snapshots.get(1).packetBefore()).isEqualTo(13);
                assertThat(snapshots.get(1).bytes()).hasSize(1588);
                assertThat(snapshots.get(1).bytes()[1587]).isEqualTo((byte) 0x5A);
                assertThat(snapshots).allMatch(snapshot -> snapshot.packetStable());
            }
        }
        assertUnavailable(physics);
        assertUnavailable(graphics);
    }

    @Test
    void missingOptionalPageIsReportedWithoutLosingTheAvailablePage() throws Throwable {
        String physics = uniqueName(), missing = uniqueName();
        try (var owner = Owner.open(physics, 800);
             var source = AcrProbeSourceFactory.open(List.of(
                     new AcrProbeSourceFactory.Request("physics", physics, 800),
                     new AcrProbeSourceFactory.Request("graphics", missing, 1588)))) {
            assertThat(source.pages()).hasSize(2);
            assertThat(source.pages().get(0).available()).isTrue();
            assertThat(source.pages().get(1).available()).isFalse();
            assertThat(source.pages().get(1).requestedBytes()).isEqualTo(1588);
            assertThat(source.pages().get(1).error()).contains("Win32 error 2");
            assertThat(source.read()).hasSize(1);
        }
        assertUnavailable(physics);
    }

    @Test
    void anotherThreadCannotReadOrInvalidateTheCollectorsMappings() throws Throwable {
        String name = uniqueName();
        try (var owner = Owner.open(name, 800);
             var source = AcrProbeSourceFactory.open(List.of(
                     new AcrProbeSourceFactory.Request("physics", name, 800)))) {
            var readFailure = new AtomicReference<Throwable>();
            var closeFailure = new AtomicReference<Throwable>();
            var other = Thread.ofPlatform().start(() -> {
                try { source.read(); } catch (Throwable failure) { readFailure.set(failure); }
                try { source.close(); } catch (Throwable failure) { closeFailure.set(failure); }
            });
            other.join();
            assertThat(readFailure.get()).isInstanceOf(IllegalStateException.class);
            assertThat(closeFailure.get()).isInstanceOf(IllegalStateException.class);
            assertThat(source.read()).hasSize(1);
        }
        assertUnavailable(name);
    }

    private static void assertUnavailable(String name) {
        assertThatThrownBy(() -> WindowsMapping.open(name, 4))
                .isInstanceOf(TelemetryUnavailableException.class);
    }

    private static String uniqueName() { return "Local\\RaceLogger-probe-test-" + UUID.randomUUID(); }

    private static MethodHandle bind(SymbolLookup kernel, String name, FunctionDescriptor descriptor) {
        return Linker.nativeLinker().downcallHandle(kernel.find(name).orElseThrow(), descriptor);
    }

    private static final class Owner implements AutoCloseable {
        private final Arena arena;
        private final MemorySegment handle, address, data;
        private final MethodHandle unmap, close;

        private Owner(Arena arena, MemorySegment handle, MemorySegment address, int size,
                      MethodHandle unmap, MethodHandle close) {
            this.arena = arena;
            this.handle = handle;
            this.address = address;
            this.data = address.reinterpret(size, arena, null);
            this.unmap = unmap;
            this.close = close;
        }

        static Owner open(String name, int size) throws Throwable {
            Arena arena = Arena.ofConfined();
            MemorySegment handle = MemorySegment.NULL, address = MemorySegment.NULL;
            MethodHandle close = null, unmap = null;
            try {
                var kernel = SymbolLookup.libraryLookup("Kernel32.dll", arena);
                var create = bind(kernel, "CreateFileMappingW",
                        FunctionDescriptor.of(ADDRESS, ADDRESS, ADDRESS, JAVA_INT, JAVA_INT, JAVA_INT, ADDRESS));
                var map = bind(kernel, "MapViewOfFile",
                        FunctionDescriptor.of(ADDRESS, ADDRESS, JAVA_INT, JAVA_INT, JAVA_INT, JAVA_LONG));
                close = bind(kernel, "CloseHandle", FunctionDescriptor.of(JAVA_INT, ADDRESS));
                unmap = bind(kernel, "UnmapViewOfFile", FunctionDescriptor.of(JAVA_INT, ADDRESS));
                byte[] utf16 = (name + "\0").getBytes(StandardCharsets.UTF_16LE);
                var wide = arena.allocate(utf16.length, 2);
                MemorySegment.copy(MemorySegment.ofArray(utf16), 0, wide, 0, utf16.length);
                handle = (MemorySegment) create.invokeExact(MemorySegment.ofAddress(-1L),
                        MemorySegment.NULL, 0x04, 0, size, wide);
                assertThat(handle.address()).isNotZero();
                address = (MemorySegment) map.invokeExact(handle, 0x02, 0, 0, (long) size);
                assertThat(address.address()).isNotZero();
                return new Owner(arena, handle, address, size, unmap, close);
            } catch (Throwable failure) {
                try { if (address.address() != 0 && unmap != null) { int ignored = (int) unmap.invokeExact(address); } }
                finally {
                    try { if (handle.address() != 0 && close != null) { int ignored = (int) close.invokeExact(handle); } }
                    finally { arena.close(); }
                }
                throw failure;
            }
        }

        @Override public void close() throws Exception {
            try {
                try { assertThat((int) unmap.invokeExact(address)).isNotZero(); }
                finally { assertThat((int) close.invokeExact(handle)).isNotZero(); }
            } catch (RuntimeException | Error failure) {
                throw failure;
            } catch (Throwable failure) {
                throw new Exception("Test mapping cleanup failed", failure);
            } finally { arena.close(); }
        }
    }
}
