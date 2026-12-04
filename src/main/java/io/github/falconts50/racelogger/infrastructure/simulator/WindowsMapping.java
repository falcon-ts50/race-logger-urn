package io.github.falconts50.racelogger.infrastructure.simulator;

import io.github.falconts50.racelogger.domain.TelemetryUnavailableException;

import java.io.IOException;
import java.lang.foreign.Arena;
import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.Linker;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.SymbolLookup;
import java.lang.foreign.StructLayout;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.VarHandle;
import java.nio.charset.StandardCharsets;

import static java.lang.foreign.ValueLayout.*;
import static java.lang.foreign.MemoryLayout.PathElement.groupElement;

public final class WindowsMapping implements AutoCloseable {
    private static final int FILE_MAP_READ = 0x0004;
    private static final int ERROR_FILE_NOT_FOUND = 2;
    private static final Linker LINKER = Linker.nativeLinker();
    private static final SymbolLookup KERNEL = SymbolLookup.libraryLookup("Kernel32.dll", Arena.global());
    private static final StructLayout CALL_STATE = Linker.Option.captureStateLayout();
    private static final VarHandle LAST_ERROR = CALL_STATE.varHandle(groupElement("GetLastError"));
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
    private final MemorySegment callState;
    private boolean closed;

    private WindowsMapping(Arena arena, MemorySegment handle, MemorySegment address,
                           MemorySegment callState, long size) {
        this.arena = arena;
        this.handle = handle;
        this.address = address;
        this.callState = callState;
        this.data = address.reinterpret(size, arena, null).asReadOnly();
    }

    private static MethodHandle bind(String name, FunctionDescriptor descriptor) {
        // Capture at the downcall boundary: a separate GetLastError call can observe JVM-overwritten state.
        return LINKER.downcallHandle(KERNEL.find(name).orElseThrow(), descriptor,
                Linker.Option.captureCallState("GetLastError"));
    }

    public static WindowsMapping open(String name, long size) throws Throwable {
        if (size <= 0) throw new IllegalArgumentException("Invalid mapping size");
        Arena arena = Arena.ofConfined();
        MemorySegment handle = MemorySegment.NULL;
        MemorySegment address = MemorySegment.NULL;
        MemorySegment callState = MemorySegment.NULL;
        try {
            callState = arena.allocate(CALL_STATE);
            byte[] utf16 = (name + "\0").getBytes(StandardCharsets.UTF_16LE);
            MemorySegment wideName = arena.allocate(utf16.length, 2);
            MemorySegment.copy(MemorySegment.ofArray(utf16), 0, wideName, 0, utf16.length);
            handle = (MemorySegment) OPEN.invokeExact(callState, FILE_MAP_READ, 0, wideName);
            if (handle.address() == 0) {
                int error = lastError(callState);
                String message = "OpenFileMappingW failed for " + name + " (Win32 error " + error + ")";
                if (error == ERROR_FILE_NOT_FOUND) throw new TelemetryUnavailableException(message);
                throw new IOException(message);
            }
            address = (MemorySegment) MAP.invokeExact(callState, handle, FILE_MAP_READ, 0, 0, size);
            if (address.address() == 0) throw nativeFailure("MapViewOfFile", callState);
            return new WindowsMapping(arena, handle, address, callState, size);
        } catch (Throwable failure) {
            try { release(arena, handle, address, callState); }
            catch (Throwable cleanup) { failure.addSuppressed(cleanup); }
            throw failure;
        }
    }

    public MemorySegment data() {
        if (closed) throw new IllegalStateException("Mapping closed");
        return data;
    }

    @Override
    public void close() throws IOException {
        if (closed) return;
        closed = true;
        try { release(arena, handle, address, callState); }
        catch (IOException failure) { throw failure; }
        catch (Error failure) { throw failure; }
        catch (Throwable failure) { throw new IOException("Native mapping cleanup failed", failure); }
    }

    private static void release(Arena arena, MemorySegment handle, MemorySegment address,
                                MemorySegment callState) throws Throwable {
        try {
            if (address.address() != 0 && (int) UNMAP.invokeExact(callState, address) == 0)
                throw nativeFailure("UnmapViewOfFile", callState);
        } finally {
            try {
                if (handle.address() != 0 && (int) CLOSE.invokeExact(callState, handle) == 0)
                    throw nativeFailure("CloseHandle", callState);
            } finally {
                arena.close();
            }
        }
    }

    private static int lastError(MemorySegment callState) {
        return (int) LAST_ERROR.get(callState, 0L);
    }

    private static IOException nativeFailure(String operation, MemorySegment callState) {
        return new IOException(operation + " failed (Win32 error " + lastError(callState) + ")");
    }
}
