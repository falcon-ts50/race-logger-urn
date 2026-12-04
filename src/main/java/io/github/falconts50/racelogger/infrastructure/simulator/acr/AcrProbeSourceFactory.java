package io.github.falconts50.racelogger.infrastructure.simulator.acr;

import io.github.falconts50.racelogger.application.measurement.ProbePage;
import io.github.falconts50.racelogger.application.measurement.ProbeSnapshot;
import io.github.falconts50.racelogger.application.measurement.ProbeSource;
import io.github.falconts50.racelogger.application.measurement.ProbeSourceFactory;
import io.github.falconts50.racelogger.infrastructure.simulator.WindowsMapping;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;

/**
 * Raw, candidate AC-compatible diagnostic prefixes. These lengths do not establish Rally support.
 * No native state is initialized until open() is called on Windows x64.
 */
@Component
@Profile("!evo")
public final class AcrProbeSourceFactory implements ProbeSourceFactory {
    private static final List<Request> REQUESTS = List.of(
            new Request("physics", "Local\\acpmf_physics", 800),
            new Request("graphics", "Local\\acpmf_graphics", 1588));

    @Override
    public ProbeSource open() throws IOException {
        String os = System.getProperty("os.name").toLowerCase(Locale.ROOT);
        String arch = System.getProperty("os.arch").toLowerCase(Locale.ROOT);
        if (!os.startsWith("windows") || !(arch.equals("amd64") || arch.equals("x86_64")))
            throw new IOException("Raw AC Rally diagnostic probing requires Windows x64");
        return open(REQUESTS);
    }

    static ProbeSource open(List<Request> requests) throws IOException {
        var opened = new ArrayList<Binding>();
        var pages = new ArrayList<ProbePage>();
        try {
            for (Request request : List.copyOf(requests)) {
                WindowsMapping mapping;
                try {
                    mapping = WindowsMapping.open(request.mapping(), request.bytes());
                } catch (Throwable failure) {
                    if (failure instanceof VirtualMachineError error) throw error;
                    if (failure instanceof ThreadDeath death) throw death;
                    if (failure instanceof InterruptedException) {
                        Thread.currentThread().interrupt();
                        throw new IOException("Interrupted opening diagnostic mappings", failure);
                    }
                    String detail = failure.getMessage() == null
                            ? failure.getClass().getSimpleName() : failure.getMessage();
                    pages.add(new ProbePage(request.page(), request.mapping(), request.bytes(), false, detail));
                    continue;
                }
                try {
                    var page = new ProbePage(request.page(), request.mapping(), request.bytes(), true, null);
                    opened.add(new Binding(page, mapping));
                    pages.add(page);
                } catch (RuntimeException | Error failure) {
                    try { mapping.close(); }
                    catch (Throwable cleanup) { failure.addSuppressed(cleanup); }
                    throw failure;
                }
            }
            return new Source(List.copyOf(pages), List.copyOf(opened));
        } catch (IOException | RuntimeException | Error failure) {
            for (Binding binding : opened) {
                try { binding.mapping().close(); }
                catch (Throwable cleanup) { failure.addSuppressed(cleanup); }
            }
            throw failure;
        }
    }

    record Request(String page, String mapping, int bytes) {
        Request {
            Objects.requireNonNull(page);
            Objects.requireNonNull(mapping);
            if (bytes < Integer.BYTES || bytes > RawProbePageReader.MAX_BYTES)
                throw new IllegalArgumentException("Invalid diagnostic mapping size");
        }
    }

    private record Binding(ProbePage page, WindowsMapping mapping) {}

    private static final class Source implements ProbeSource {
        private final Thread owner = Thread.currentThread();
        private final List<ProbePage> pages;
        private final List<Binding> bindings;
        private boolean closed;

        private Source(List<ProbePage> pages, List<Binding> bindings) {
            this.pages = pages;
            this.bindings = bindings;
        }

        @Override public List<ProbePage> pages() { return pages; }

        @Override public List<ProbeSnapshot> read() throws IOException {
            checkOwner();
            if (closed) throw new IOException("Diagnostic mappings are closed");
            var result = new ArrayList<ProbeSnapshot>(bindings.size());
            for (Binding binding : bindings) {
                result.add(RawProbePageReader.read(binding.page().page(), binding.mapping().data(),
                        Math.toIntExact(binding.page().requestedBytes())));
            }
            return List.copyOf(result);
        }

        @Override public void close() throws IOException {
            checkOwner();
            if (closed) return;
            closed = true;
            Throwable failure = null;
            for (int i = bindings.size() - 1; i >= 0; i--) {
                try { bindings.get(i).mapping().close(); }
                catch (Throwable error) {
                    if (failure == null) failure = error;
                    else failure.addSuppressed(error);
                }
            }
            if (failure instanceof IOException io) throw io;
            if (failure instanceof Error error) throw error;
            if (failure != null) throw new IOException("Diagnostic mapping cleanup failed", failure);
        }

        private void checkOwner() {
            if (Thread.currentThread() != owner)
                throw new IllegalStateException("Diagnostic mappings belong to the collector thread");
        }
    }
}
