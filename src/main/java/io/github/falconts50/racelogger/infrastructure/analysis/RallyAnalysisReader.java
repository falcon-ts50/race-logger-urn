package io.github.falconts50.racelogger.infrastructure.analysis;

import io.github.falconts50.racelogger.domain.SessionMetadata;
import io.github.falconts50.racelogger.infrastructure.persistence.RecordingCsvFormat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.nio.file.attribute.FileTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.concurrent.CancellationException;
import java.util.function.BooleanSupplier;

/** Reads finalized files. Callers serialize access to the small cache of seek checkpoints. */
public final class RallyAnalysisReader {
    static final double GAP_SECONDS = 0.25;
    static final double NANOS_PER_SECOND = 1_000_000_000.0;
    static final int CHART_BUCKETS = 1024;

    private final LinkedHashMap<FilesKey, RallyTrajectoryReader.Index> indexes = new LinkedHashMap<>(4, .75f, true);

    private final LinkedHashMap<FileStamp, PrimaryAnalysisRows.Index> primaryIndexes = new LinkedHashMap<>(4, .75f, true);
    private final LinkedHashMap<FileStamp, EvoAnalysisReader.Result> evoIndexes = new LinkedHashMap<>(4, .75f, true);

    public record PedalWindow(double fromSeconds, double toSeconds, List<double[]> samples, boolean reduced) {}

    public record TrajectoryWindow(double fromSeconds, double toSeconds, List<AnalysisData.TrackPoint> trajectory,
                                   List<AnalysisData.WheelPoint> wheels) {}

    private record FileStamp(Path path, long size, FileTime modified, FileTime created, Object key) {
        static FileStamp read(Path path) throws IOException {
            var attributes = Files.readAttributes(path, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
            if (!attributes.isRegularFile()) throw new IOException("Expected a regular recording file.");
            return new FileStamp(path, attributes.size(), attributes.lastModifiedTime(),
                    attributes.creationTime(), attributes.fileKey());
        }
    }

    private record FilesKey(FileStamp primary, FileStamp channels) {
        static FilesKey read(Path csv, Path probeCsv) throws IOException {
            return new FilesKey(FileStamp.read(csv), FileStamp.read(probeCsv));
        }
    }

    public record HistoryChannels(Boolean hasTrajectory, boolean nativeWheelSpeeds) {}

    public static HistoryChannels historyChannels(Path primary, Path probe, BooleanSupplier cancelled) {
        checkCancelled(cancelled);
        try (var csv = new RecordingCsv(primary)) {
            var format = PrimaryAnalysisRows.format(csv.readLine());
            if (format.hasDiagnostics()) return new HistoryChannels(true, true);
            if (format == RecordingCsvFormat.EVO) return new HistoryChannels(false, true);
            if (format == RecordingCsvFormat.RALLY)
                return new HistoryChannels(RallyTrajectoryReader.hasTrajectory(probe, cancelled), false);
        } catch (IOException unreadable) { /* Library entries may outlive their primary CSV. */ }
        return new HistoryChannels(null, false);
    }

    public static AnalysisData read(Path csv, Path probeCsv, BooleanSupplier cancelled) throws IOException {
        return new RallyAnalysisReader().overview(csv, probeCsv, cancelled);
    }

    public AnalysisData overview(Path csv, Path probeCsv, BooleanSupplier cancelled) throws IOException {
        return overview(csv, probeCsv, cancelled, SessionMetadata.unknown());
    }

    public AnalysisData overview(Path csv, Path probeCsv, BooleanSupplier cancelled, SessionMetadata metadata) throws IOException {
        checkCancelled(cancelled);
        var primaryStamp = FileStamp.read(csv);
        var primary = primaryIndex(primaryStamp, cancelled);
        double duration = primary.duration();
        var samples = primary.overview();
        boolean evo = primary.format() != RecordingCsvFormat.RALLY;
        // The range belongs to this recording, including when a different driver opens the ZIP.
        Integer range = !evo && metadata.simulatorSteering() != null ? metadata.simulatorSteering().rangeDegrees() : null;
        if (primary.format().hasDiagnostics()) {
            var diagnostic = evoIndex(primaryStamp, duration, cancelled);
            return new AnalysisData(duration, samples, diagnostic.trajectory(),
                    diagnostic.trajectory().isEmpty() ? "No usable EVO positions in this segment." : null,
                    diagnostic.instruments(), true, diagnostic.laps(), diagnostic.progress(), diagnostic.aids(),
                    primary.gearChanges(), primary.engineRpm(), primary.steering(), primary.steeringDegrees(), range);
        }
        if (evo || probeCsv == null || samples.isEmpty())
            return new AnalysisData(duration, samples, List.of(), null, List.of(), evo,
                    List.of(), List.of(), List.of(), primary.gearChanges(), primary.engineRpm(),
                    primary.steering(), primary.steeringDegrees(), range);

        try {
            var files = new FilesKey(primaryStamp, FileStamp.read(probeCsv));
            var channels = RallyTrajectoryReader.read(probeCsv, csv, primary, cancelled);
            if (!files.equals(FilesKey.read(csv, probeCsv))) throw new IOException("Recording changed during analysis.");
            indexes.put(files, channels.index());
            if (indexes.size() > 2) indexes.pollFirstEntry();
            var trajectory = channels.trajectory();
            double end = trajectory.isEmpty() ? duration : Math.max(duration, trajectory.getLast().seconds());
            if (!channels.instruments().isEmpty()) end = Math.max(end, channels.instruments().getLast().seconds());
            return new AnalysisData(end, samples, trajectory,
                    trajectory.isEmpty() ? "No usable positions in the channel capture." : null, channels.instruments(), false,
                    List.of(), List.of(), List.of(), primary.gearChanges(), primary.engineRpm(),
                    primary.steering(), primary.steeringDegrees(), range);
        } catch (IOException | IllegalArgumentException malformedProbe) {
            // Primary signals remain useful when an optional sidecar is damaged or uses a different layout.
            return new AnalysisData(duration, samples, List.of(), "The channel capture could not be read.", List.of(), false,
                    List.of(), List.of(), List.of(), primary.gearChanges(), primary.engineRpm(),
                    primary.steering(), primary.steeringDegrees(), range);
        }
    }

    private PrimaryAnalysisRows.Index primaryIndex(FileStamp stamp, BooleanSupplier cancelled) throws IOException {
        var index = primaryIndexes.get(stamp);
        if (index == null) {
            index = PrimaryAnalysisRows.index(stamp.path(), stamp.size(), cancelled);
            if (!stamp.equals(FileStamp.read(stamp.path()))) throw new IOException("Recording changed during analysis.");
            primaryIndexes.put(stamp, index);
            if (primaryIndexes.size() > 2) primaryIndexes.pollFirstEntry();
        }
        return index;
    }

    private EvoAnalysisReader.Result evoIndex(FileStamp stamp, double duration, BooleanSupplier cancelled) throws IOException {
        var index = evoIndexes.get(stamp);
        if (index == null) {
            index = EvoAnalysisReader.read(stamp.path(), duration, cancelled);
            if (!stamp.equals(FileStamp.read(stamp.path())))
                throw new IOException("EVO recording changed during analysis.");
            evoIndexes.put(stamp, index);
            if (evoIndexes.size() > 2) evoIndexes.pollFirstEntry();
        }
        return index;
    }

    public PedalWindow pedals(Path csv, double from, double to, BooleanSupplier cancelled) throws IOException {
        checkCancelled(cancelled);
        var stamp = FileStamp.read(csv);
        var window = primaryIndex(stamp, cancelled).pedals(csv, from, to, cancelled);
        if (!stamp.equals(FileStamp.read(csv))) throw new IOException("Recording changed during analysis.");
        return window;
    }

    public TrajectoryWindow detail(Path csv, Path probeCsv, double time, BooleanSupplier cancelled) throws IOException {
        checkCancelled(cancelled);
        double from = RallyTrajectoryReader.blockStart(time);
        var stamp = FileStamp.read(csv);
        var primary = primaryIndex(stamp, cancelled);
        if (primary.format().hasDiagnostics()) {
            double to = from + RallyTrajectoryReader.DETAIL_BLOCK_SECONDS;
            var diagnostic = evoIndex(stamp, primary.duration(), cancelled);
            var wheels = primary.wheels(csv, from, to, cancelled);
            if (!stamp.equals(FileStamp.read(csv))) throw new IOException("Recording changed during analysis.");
            return diagnostic.window(from, to, wheels);
        }
        if (primary.format() != RecordingCsvFormat.RALLY) {
            double to = from + RallyTrajectoryReader.DETAIL_BLOCK_SECONDS;
            var wheels = primary.wheels(csv, from, to, cancelled);
            if (!stamp.equals(FileStamp.read(csv))) throw new IOException("Recording changed during analysis.");
            return new TrajectoryWindow(from, to, List.of(), wheels);
        }
        if (probeCsv != null) {
            var files = new FilesKey(stamp, FileStamp.read(probeCsv));
            var index = indexes.get(files);
            if (index == null) {
                // The caller may arrive directly, or return to a session whose index was evicted.
                overview(csv, probeCsv, cancelled);
                index = indexes.get(files);
            }
            if (index != null) {
                try {
                    var window = RallyTrajectoryReader.detail(probeCsv, csv, primary, index, time, cancelled);
                    if (!files.equals(FilesKey.read(csv, probeCsv))) throw new IOException("Recording changed during analysis.");
                    return window;
                } catch (IllegalArgumentException malformed) {
                    throw new IOException("Invalid channel detail.", malformed);
                }
            }
        }
        return new TrajectoryWindow(from, from + RallyTrajectoryReader.DETAIL_BLOCK_SECONDS, List.of(), List.of());
    }

    static void checkCancelled(BooleanSupplier cancelled) {
        if (Thread.currentThread().isInterrupted() || cancelled.getAsBoolean()) throw new CancellationException();
    }

    static int bucket(double time, double duration, int count) {
        return duration > 0 ? Math.min(count - 1, (int) (time / duration * count)) : 0;
    }
}
