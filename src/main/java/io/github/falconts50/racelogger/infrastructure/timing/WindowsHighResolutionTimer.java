package io.github.falconts50.racelogger.infrastructure.timing;

import io.github.falconts50.racelogger.application.timing.PollingTimer;

import java.io.IOException;
import java.lang.foreign.Arena;
import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.Linker;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.SymbolLookup;
import java.lang.invoke.MethodHandle;

import static java.lang.foreign.ValueLayout.*;

/**
 * Windows 10 1803+ one-shot high resolution synchronization timer.
 * All FFM resources and calls belong to the collector thread.
 */
public final class WindowsHighResolutionTimer implements PollingTimer {
    private static final int CREATE_WAITABLE_TIMER_HIGH_RESOLUTION = 0x00000002;
    private static final int SYNCHRONIZE = 0x00100000;
    private static final int TIMER_MODIFY_STATE = 0x0002;
    private static final int WAIT_OBJECT_0 = 0;
    private static final int WAIT_TIMEOUT_MILLIS = 1000;

    private static final Linker LINKER = Linker.nativeLinker();
    private static final SymbolLookup KERNEL = SymbolLookup.libraryLookup("Kernel32.dll", Arena.global());
    private static final MethodHandle CREATE = bind("CreateWaitableTimerExW",
            FunctionDescriptor.of(ADDRESS, ADDRESS, ADDRESS, JAVA_INT, JAVA_INT));
    private static final MethodHandle SET = bind("SetWaitableTimerEx",
            FunctionDescriptor.of(JAVA_INT, ADDRESS, ADDRESS, JAVA_INT, ADDRESS, ADDRESS, ADDRESS, JAVA_INT));
    private static final MethodHandle WAIT = bind("WaitForSingleObject",
            FunctionDescriptor.of(JAVA_INT, ADDRESS, JAVA_INT));
    private static final MethodHandle CLOSE = bind("CloseHandle",
            FunctionDescriptor.of(JAVA_INT, ADDRESS));

    private final Arena arena;
    private final MemorySegment handle;
    private final MemorySegment dueTime;
    private final long requestedNanos;
    private boolean closed;

    private WindowsHighResolutionTimer(Arena arena, MemorySegment handle, MemorySegment dueTime,
                                       long requestedNanos) {
        this.arena = arena;
        this.handle = handle;
        this.dueTime = dueTime;
        this.requestedNanos = requestedNanos;
    }

    public static WindowsHighResolutionTimer open(long requestedNanos) throws IOException {
        if (requestedNanos < 100 || requestedNanos > 10_000_000)
            throw new IllegalArgumentException("Wait must be 100 ns..10 ms");
        Arena arena = Arena.ofConfined();
        MemorySegment handle = MemorySegment.NULL;
        try {
            MemorySegment dueTime = arena.allocate(JAVA_LONG);
            // Negative relative delay, measured in 100 ns units; round up.
            dueTime.set(JAVA_LONG, 0, -((requestedNanos + 99) / 100));
            handle = (MemorySegment) CREATE.invokeExact(MemorySegment.NULL, MemorySegment.NULL,
                    CREATE_WAITABLE_TIMER_HIGH_RESOLUTION, SYNCHRONIZE | TIMER_MODIFY_STATE);
            if (handle.address() == 0) throw new IOException("CreateWaitableTimerExW failed; Windows 10 1803+ required");
            return new WindowsHighResolutionTimer(arena, handle, dueTime, requestedNanos);
        } catch (Throwable failure) {
            try { release(arena, handle); }
            catch (Throwable cleanup) { failure.addSuppressed(cleanup); }
            throw asIOException("Open high resolution timer", failure);
        }
    }

    private static MethodHandle bind(String name, FunctionDescriptor descriptor) {
        return LINKER.downcallHandle(KERNEL.find(name).orElseThrow(), descriptor);
    }

    @Override public String mode() { return "WINDOWS_HIGH_RES"; }
    @Override public long requestedNanos() { return requestedNanos; }

    @Override
    public void awaitNextPoll() throws IOException {
        if (closed) throw new IllegalStateException("Timer is closed");
        try {
            // Period zero means one shot; no callback, no wake context, zero tolerable delay.
            int set = (int) SET.invokeExact(handle, dueTime, 0, MemorySegment.NULL,
                    MemorySegment.NULL, MemorySegment.NULL, 0);
            if (set == 0) throw new IOException("SetWaitableTimerEx failed");
            int wait = (int) WAIT.invokeExact(handle, WAIT_TIMEOUT_MILLIS);
            if (wait != WAIT_OBJECT_0)
                throw new IOException("WaitForSingleObject returned 0x" + Integer.toHexString(wait));
        } catch (Throwable failure) {
            throw asIOException("Wait for high resolution timer", failure);
        }
    }

    @Override
    public void close() throws IOException {
        if (closed) return;
        closed = true;
        try { release(arena, handle); }
        catch (Throwable failure) { throw asIOException("Close high resolution timer", failure); }
    }

    private static void release(Arena arena, MemorySegment handle) throws Throwable {
        try {
            if (handle.address() != 0 && (int) CLOSE.invokeExact(handle) == 0)
                throw new IOException("CloseHandle(timer) failed");
        } finally {
            arena.close();
        }
    }

    private static IOException asIOException(String operation, Throwable failure) {
        if (failure instanceof Error error) throw error;
        if (failure instanceof IOException io) return io;
        return new IOException(operation, failure);
    }
}
