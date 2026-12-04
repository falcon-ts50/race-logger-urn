package io.github.falconts50.racelogger.infrastructure.analysis;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.SeekableByteChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.nio.file.attribute.FileTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.concurrent.CancellationException;
import java.util.function.BooleanSupplier;

/** Reads finalized files. Callers serialize access to the small cache of seek checkpoints. */
public final class RallyAnalysisReader {
    private static final String PRIMARY_HEADER = "elapsed_ns,packet_id,gas,brake,fuel,gear_raw,rpm,steering_raw,speed_kmh";
    static final double GAP_SECONDS = 0.25;
    static final double NANOS_PER_SECOND = 1_000_000_000.0;
    static final int CHART_BUCKETS = 1024;

    private final LinkedHashMap<FilesKey, RallyTrajectoryReader.Index> indexes = new LinkedHashMap<>(4, .75f, true);

    public record TrajectoryWindow(double fromSeconds, double toSeconds, List<AnalysisData.TrackPoint> trajectory) {}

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

    public static AnalysisData read(Path csv, Path probeCsv, BooleanSupplier cancelled) throws IOException {
        return new RallyAnalysisReader().overview(csv, probeCsv, cancelled);
    }

    public AnalysisData overview(Path csv, Path probeCsv, BooleanSupplier cancelled) throws IOException {
        checkCancelled(cancelled);
        var primaryStamp = FileStamp.read(csv);
        double duration = lastTimestamp(csv);
        var samples = readPrimary(csv, duration, cancelled);
        if (probeCsv == null || samples.isEmpty()) return new AnalysisData(duration, samples, List.of(), null, List.of());

        try {
            var files = new FilesKey(primaryStamp, FileStamp.read(probeCsv));
            var channels = RallyTrajectoryReader.read(probeCsv, duration, samples, cancelled);
            if (!files.equals(FilesKey.read(csv, probeCsv))) throw new IOException("Recording changed during analysis.");
            indexes.put(files, channels.index());
            if (indexes.size() > 2) indexes.pollFirstEntry();
            var trajectory = channels.trajectory();
            double end = trajectory.isEmpty() ? duration : Math.max(duration, trajectory.getLast().seconds());
            if (!channels.instruments().isEmpty()) end = Math.max(end, channels.instruments().getLast().seconds());
            return new AnalysisData(end, samples, trajectory,
                    trajectory.isEmpty() ? "No usable positions in the channel capture." : null, channels.instruments());
        } catch (IOException | IllegalArgumentException malformedProbe) {
            // Primary signals remain useful when an optional sidecar is damaged or uses a different layout.
            return new AnalysisData(duration, samples, List.of(), "The channel capture could not be read.", List.of());
        }
    }

    public TrajectoryWindow detail(Path csv, Path probeCsv, double time, BooleanSupplier cancelled) throws IOException {
        checkCancelled(cancelled);
        double from = RallyTrajectoryReader.blockStart(time);
        if (probeCsv != null) {
            var files = FilesKey.read(csv, probeCsv);
            var index = indexes.get(files);
            if (index == null) {
                // The caller may arrive directly, or return to a session whose index was evicted.
                overview(csv, probeCsv, cancelled);
                index = indexes.get(files);
            }
            if (index != null) {
                try {
                    var window = RallyTrajectoryReader.detail(probeCsv, index, time, cancelled);
                    if (!files.equals(FilesKey.read(csv, probeCsv))) throw new IOException("Recording changed during analysis.");
                    return window;
                } catch (IllegalArgumentException malformed) {
                    throw new IOException("Invalid channel detail.", malformed);
                }
            }
        }
        return new TrajectoryWindow(from, from + RallyTrajectoryReader.DETAIL_BLOCK_SECONDS, List.of());
    }

    static void checkCancelled(BooleanSupplier cancelled) {
        if (Thread.currentThread().isInterrupted() || cancelled.getAsBoolean()) throw new CancellationException();
    }

    static int bucket(double time, double duration, int count) {
        return duration > 0 ? Math.min(count - 1, (int) (time / duration * count)) : 0;
    }

    // The final elapsed time sizes the display buckets without scanning a long primary recording twice.
    private static double lastTimestamp(Path file) throws IOException {
        try (SeekableByteChannel channel = Files.newByteChannel(file, StandardOpenOption.READ, LinkOption.NOFOLLOW_LINKS)) {
            long size = channel.size();
            if (size == 0) throw new IOException("Recording CSV is empty.");
            int length = (int) Math.min(size, RecordingCsv.MAX_ROW_BYTES + 3L);
            channel.position(size - length);
            ByteBuffer tail = ByteBuffer.allocate(length);
            while (tail.hasRemaining() && channel.read(tail) >= 0) { /* fill the tail */ }
            byte[] bytes = tail.array();
            int end = tail.position();
            while (end > 0 && (bytes[end - 1] == '\r' || bytes[end - 1] == '\n')) end--;
            int start = end;
            while (start > 0 && bytes[start - 1] != '\n') start--;
            if (start == 0 && length < size) throw new IOException("Invalid final recording row.");
            String last = new String(bytes, start, end - start, StandardCharsets.US_ASCII);
            if (last.equals(PRIMARY_HEADER)) return 0;
            int comma = last.indexOf(',');
            if (comma < 0) throw new IOException("Invalid final recording row.");
            return elapsed(last.substring(0, comma));
        }
    }

    private static double elapsed(String nanos) throws IOException {
        try {
            long value = Long.parseLong(nanos);
            if (value >= 0) return value / NANOS_PER_SECOND;
        } catch (NumberFormatException ignored) { /* report a file-format error below */ }
        throw new IOException("Invalid recording timestamp.");
    }

    private static List<double[]> readPrimary(Path path, double duration, BooleanSupplier cancelled) throws IOException {
        var output = new ArrayList<double[]>();
        var envelope = new Envelope();
        int currentBucket = -1, segment = 0, row = 0;
        double previous = -1;
        try (var csv = new RecordingCsv(path)) {
            if (!PRIMARY_HEADER.equals(csv.readLine())) throw new IOException("Unsupported main recording CSV header.");
            String line;
            while ((line = csv.readLine()) != null) {
                if ((row++ & 127) == 0) checkCancelled(cancelled);
                String[] fields = line.split(",", -1);
                if (fields.length != 9) throw new IOException("Invalid main recording CSV row.");
                double time = elapsed(fields[0]);
                if (time < previous || time > duration) throw new IOException("Unordered recording timestamps.");
                if (previous >= 0 && time - previous > GAP_SECONDS) segment++;
                double speed = Double.parseDouble(fields[8]), gas = Double.parseDouble(fields[2]);
                double brake = Double.parseDouble(fields[3]);
                // Unknown steering does not invalidate the measured pedals and speed in older files.
                double steer = steeringCommand(fields[7]);
                double[] point = Double.isFinite(steer) ? new double[]{time, speed, gas, brake, segment, steer}
                        : new double[]{time, speed, gas, brake, segment};
                for (int column = 1; column <= 3; column++) {
                    if (!Double.isFinite(point[column])) throw new IOException("Non-finite main recording sample.");
                }
                int bucket = bucket(time, duration, CHART_BUCKETS);
                if (bucket != currentBucket) {
                    envelope.flush(output);
                    currentBucket = bucket;
                }
                envelope.add(point);
                previous = time;
            }
        } catch (NumberFormatException e) {
            throw new IOException("Invalid number in main recording CSV.", e);
        }
        envelope.flush(output);
        checkCancelled(cancelled);
        return output;
    }

    private static double steeringCommand(String text) {
        try {
            double value = Double.parseDouble(text);
            if (Math.abs(value) <= 1) return value;
        } catch (NumberFormatException ignored) { /* optional control */ }
        return Double.NaN;
    }

    // First/last and control extrema retain real synchronized observations, including short brake or steering inputs.
    private static final class Envelope {
        private final double[][] points = new double[10][];

        void add(double[] point) {
            if (points[0] == null) Arrays.fill(points, point);
            points[1] = point;
            for (int column = 1; column <= 3; column++) {
                int min = 2 * column, max = min + 1;
                if (point[column] < points[min][column]) points[min] = point;
                if (point[column] > points[max][column]) points[max] = point;
            }
            if (point.length > 5) {
                if (points[8].length <= 5 || point[5] < points[8][5]) points[8] = point;
                if (points[9].length <= 5 || point[5] > points[9][5]) points[9] = point;
            }
        }

        void flush(List<double[]> target) {
            if (points[0] == null) return;
            Arrays.sort(points, Comparator.comparingDouble(p -> p[0]));
            double[] last = null;
            for (double[] point : points) {
                if (point != last) target.add(point);
                last = point;
            }
            Arrays.fill(points, null);
        }
    }
}
