package io.github.falconts50.racelogger.infrastructure.simulator.acr;

import java.lang.foreign.Arena;
import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.Linker;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.SymbolLookup;
import java.lang.invoke.MethodHandle;
import java.nio.charset.StandardCharsets;

import static java.lang.foreign.ValueLayout.*;

final class WindowsMapping implements AutoCloseable {
    private static final int FILE_MAP_READ = 0x0004;
    private static final Linker LINKER = Linker.nativeLinker();
    private static final SymbolLookup KERNEL = SymbolLookup.libraryLookup("Kernel32.dll", Arena.global());
    private static final MethodHandle OPEN = bind("OpenFileMappingW",
            FunctionDescriptor.of(ADDRESS, JAVA_INT, JAVA_INT, ADDRESS));
    private static final MethodHandle MAP = bind("MapViewOfFile",
            FunctionDescriptor.of(ADDRESS, ADDRESS, JAVA_INT, JAVA_INT, JAVA_INT, JAVA_LONG));
    private static final MethodHandle UNMAP = bind("UnmapViewOfFile",
            FunctionDescriptor.of(JAVA_INT, ADDRESS));
    private static final MethodHandle CLOSE = bind("CloseHandle",
            FunctionDescriptor.of(JAVA_INT, ADDRESS));

    private final Arena arena;
    private final MemorySegment handle;
    private final MemorySegment address;
    private final MemorySegment data;
    private boolean closed;

    private WindowsMapping(Arena arena, MemorySegment handle, MemorySegment address, long size) {
        this.arena = arena;
        this.handle = handle;
        this.address = address;
        this.data = address.reinterpret(size, arena, null);
    }

    private static MethodHandle bind(String name, FunctionDescriptor descriptor) {
        return LINKER.downcallHandle(KERNEL.find(name).orElseThrow(), descriptor);
    }

    static WindowsMapping open(String name, long size) throws Throwable {
        if (size <= 0) throw new IllegalArgumentException("Invalid mapping size");
        Arena arena = Arena.ofConfined();
        MemorySegment handle = MemorySegment.NULL;
        MemorySegment address = MemorySegment.NULL;
        try {
            byte[] utf16 = (name + "\0").getBytes(StandardCharsets.UTF_16LE);
            MemorySegment wideName = arena.allocate(utf16.length, 2);
            MemorySegment.copy(MemorySegment.ofArray(utf16), 0, wideName, 0, utf16.length);
            handle = (MemorySegment) OPEN.invokeExact(FILE_MAP_READ, 0, wideName);
            if (handle.address() == 0) {
                throw new IllegalStateException("Cannot open " + name + "; enter an active game session");
            }
            address = (MemorySegment) MAP.invokeExact(handle, FILE_MAP_READ, 0, 0, size);
            if (address.address() == 0) throw new IllegalStateException("MapViewOfFile failed");
            return new WindowsMapping(arena, handle, address, size);
        } catch (Throwable failure) {
            try { release(arena, handle, address); }
            catch (Throwable cleanup) { failure.addSuppressed(cleanup); }
            throw failure;
        }
    }

    MemorySegment data() {
        if (closed) throw new IllegalStateException("Mapping closed");
        return data;
    }

    @Override
    public void close() {
        if (closed) return;
        closed = true;
        try { release(arena, handle, address); }
        catch (Throwable failure) { throw new IllegalStateException("Native cleanup failed", failure); }
    }

    private static void release(Arena arena, MemorySegment handle, MemorySegment address) throws Throwable {
        try {
            if (address.address() != 0 && (int) UNMAP.invokeExact(address) == 0)
                throw new IllegalStateException("UnmapViewOfFile failed");
        } finally {
            try {
                if (handle.address() != 0 && (int) CLOSE.invokeExact(handle) == 0)
                    throw new IllegalStateException("CloseHandle failed");
            } finally {
                arena.close();
            }
        }
    }
}
