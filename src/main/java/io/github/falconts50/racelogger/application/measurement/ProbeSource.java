package io.github.falconts50.racelogger.application.measurement;

import java.io.IOException;
import java.util.List;

/** Open, read and close on the collector platform thread; snapshots own their heap bytes. */
public interface ProbeSource extends AutoCloseable {
    List<ProbePage> pages();
    List<ProbeSnapshot> read() throws IOException;
    @Override void close() throws IOException;
}
