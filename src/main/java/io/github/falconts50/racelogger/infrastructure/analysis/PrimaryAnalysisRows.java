package io.github.falconts50.racelogger.infrastructure.analysis;

import io.github.falconts50.racelogger.domain.TelemetryFrame;
import io.github.falconts50.racelogger.infrastructure.analysis.AnalysisData.EnginePoint;
import io.github.falconts50.racelogger.infrastructure.analysis.AnalysisData.SteeringDegreesPoint;
import io.github.falconts50.racelogger.infrastructure.analysis.AnalysisData.SteeringPoint;
import io.github.falconts50.racelogger.infrastructure.persistence.RecordingCsvFormat;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.SeekableByteChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.function.BooleanSupplier;

import static io.github.falconts50.racelogger.infrastructure.analysis.RallyAnalysisReader.*;

/** Primary control samples from a finalized recording, with sparse file offsets for local chart reads. */
final class PrimaryAnalysisRows {
    private static final int MAX_CHECKPOINTS = 256;
    private static final int NATIVE_LIMIT = 8192;
    private static final int STEERING_INTERVALS = 72_000;

    private PrimaryAnalysisRows() {}

    // The preceding sample restores the global segment ID and brackets the left edge even at a seek boundary.
    private record Checkpoint(long offset, double[] previous) {}

    record Index(double duration, long count, List<double[]> overview, List<Checkpoint> checkpoints,
                 RecordingCsvFormat format, List<double[]> gearChanges, List<EnginePoint> engineRpm,
                 List<SteeringPoint> steering, List<SteeringDegreesPoint> steeringDegrees) {
        private Checkpoint checkpointBefore(double time) {
            var start = checkpoints.getFirst();
            for (var candidate : checkpoints) {
                if (candidate.previous() != null && candidate.previous()[0] >= time) break;
                start = candidate;
            }
            return start;
        }

        Controls controls(Path path, double from, BooleanSupplier cancelled) throws IOException {
            return new Controls(path, checkpointBefore(from), duration, format, cancelled);
        }

        List<AnalysisData.WheelPoint> wheels(Path path, double from, double to, BooleanSupplier cancelled) throws IOException {
            // Allow the UI's 30 ms nearest-sample tolerance on either side of a detail-block boundary.
            double start = Math.max(0, from - 0.030), end = to + 0.030;
            var points = new ArrayList<AnalysisData.WheelPoint>();
            int previousBucket = -1;
            try (var csv = new RecordingCsv(path, checkpointBefore(start).offset())) {
                String line;
                int rows = 0;
                while ((line = csv.readLine()) != null) {
                    if ((rows++ & 127) == 0) checkCancelled(cancelled);
                    String[] fields = line.split(",", -1);
                    if (fields.length != format.columns()) throw new IOException("Invalid EVO recording row.");
                    double time = elapsed(fields[0]);
                    if (time > end) break;
                    if (time < start) continue;
                    // Take actual simultaneous wheel samples even from unusually dense external recordings.
                    int bin = bucket(time - start, end - start, NATIVE_LIMIT);
                    if (bin == previousBucket) continue;
                    previousBucket = bin;
                    var rpm = new Double[4];
                    for (int i = 0; i < rpm.length; i++) {
                        String value = fields[9 + i];
                        if (value.isEmpty()) continue;
                        try {
                            double omega = Float.parseFloat(value);
                            if (Double.isFinite(omega)) rpm[i] = omega * (60 / (2 * Math.PI));
                        } catch (NumberFormatException ignored) { /* One unavailable wheel does not hide the others. */ }
                    }
                    points.add(new AnalysisData.WheelPoint(time, rpm, null));
                }
            }
            checkCancelled(cancelled);
            return points;
        }

        PedalWindow pedals(Path path, double from, double to, BooleanSupplier cancelled) throws IOException {
            if (count == 0) return new PedalWindow(from, to, List.of(), false);
            if (count > NATIVE_LIMIT && from <= overview.getFirst()[0] && to >= duration) {
                return new PedalWindow(from, to, overview, true);
            }
            var start = checkpointBefore(from);

            var points = new ArrayList<double[]>();
            Buckets buckets = null;
            double[] before = start.previous(), after = null, previous = before;
            double dataFrom = Math.max(from, overview.getFirst()[0]), dataTo = Math.min(to, duration);
            try (var csv = new RecordingCsv(path, start.offset())) {
                String line;
                int rows = 0;
                while ((line = csv.readLine()) != null) {
                    if ((rows++ & 127) == 0) checkCancelled(cancelled);
                    var point = parse(line, previous, duration, format);
                    previous = point;
                    if (point[0] < from) {
                        before = point;
                    } else if (point[0] > to) {
                        after = point;
                        break;
                    } else {
                        if (points.size() == NATIVE_LIMIT && buckets == null) {
                            buckets = new Buckets(dataFrom, dataTo);
                            points.forEach(buckets::add);
                            points.clear();
                        }
                        if (buckets == null) points.add(point);
                        else buckets.add(point);
                    }
                }
            }
            if (buckets != null) points = buckets.finish();
            if (before != null) points.addFirst(before);
            if (after != null) points.add(after);
            checkCancelled(cancelled);
            return new PedalWindow(from, to, points, buckets != null);
        }
    }

    /** Forward-only join against native primary rows on the recording clock, retaining two neighbours. */
    static final class Controls implements AutoCloseable {
        private static final double MAX_AGE_SECONDS = 0.010;
        private static final double TIME_EPSILON = 1e-12; // Smaller than one recorded nanosecond.
        private final RecordingCsv csv;
        private final RecordingCsvFormat format;
        private final double duration;
        private final BooleanSupplier cancelled;
        private double[] before, after;
        private boolean exhausted;

        private Controls(Path path, Checkpoint checkpoint, double duration, RecordingCsvFormat format, BooleanSupplier cancelled) throws IOException {
            this.csv = new RecordingCsv(path, checkpoint.offset());
            this.format = format;
            this.duration = duration;
            this.cancelled = cancelled;
            this.before = checkpoint.previous();
        }

        double[] nearest(double time) throws IOException {
            checkCancelled(cancelled);
            int rows = 0;
            while (!exhausted && (after == null || after[0] < time)) {
                if (after != null) before = after;
                String line = csv.readLine();
                if (line == null) {
                    exhausted = true;
                    after = null;
                } else {
                    after = parse(line, before, duration, format);
                    if ((++rows & 127) == 0) checkCancelled(cancelled);
                }
            }
            double left = before == null ? Double.POSITIVE_INFINITY : Math.abs(time - before[0]);
            double right = after == null ? Double.POSITIVE_INFINITY : Math.abs(after[0] - time);
            if (Math.min(left, right) > MAX_AGE_SECONDS + TIME_EPSILON) return null;
            return left <= right + TIME_EPSILON ? before : after;
        }

        @Override public void close() throws IOException { csv.close(); }
    }

    static Index index(Path path, long size, BooleanSupplier cancelled) throws IOException {
        double duration = lastTimestamp(path);
        var buckets = new Buckets(0, duration);
        var gears = new ArrayList<double[]>();
        var engine = new DisplaySeries<EnginePoint>(Sampling.PERIODIC, Math.max(.1, duration / 36_000),
                (time, value, segment) -> new EnginePoint(time, (int) value, segment));
        var steering = new DisplaySeries<SteeringPoint>(Sampling.LINEAR, duration / STEERING_INTERVALS, SteeringPoint::new);
        var angles = new EvoSteering(duration);
        var checkpoints = new ArrayList<Checkpoint>();
        long stride = Math.max(64 * 1024L, 1 + size / MAX_CHECKPOINTS);
        long count = 0;
        double[] previous = null;
        RecordingCsvFormat format;
        try (var csv = new RecordingCsv(path)) {
            format = format(csv.readLine());
            long nextOffset = csv.bytePosition();
            while (true) {
                if (csv.bytePosition() >= nextOffset && checkpoints.size() < MAX_CHECKPOINTS) {
                    checkpoints.add(new Checkpoint(csv.bytePosition(), previous));
                    nextOffset = csv.bytePosition() + stride;
                }
                String line = csv.readLine();
                if (line == null) break;
                if ((count++ & 127) == 0) checkCancelled(cancelled);
                previous = parse(line, previous, duration, format, gears, engine, angles);
                steering.add(previous[0], previous.length > 5 ? previous[5] : Double.NaN);
                buckets.add(previous);
            }
        }
        checkCancelled(cancelled);
        return new Index(duration, count, buckets.finish(), List.copyOf(checkpoints), format,
                List.copyOf(gears), engine.finish(), steering.finish(), angles.finish());
    }

    static RecordingCsvFormat format(String header) throws IOException {
        for (var format : RecordingCsvFormat.values()) {
            if (format.header().equals(header)) return format;
        }
        throw new IOException("Unsupported main recording CSV header.");
    }

    private static double[] parse(String line, double[] previous, double duration, RecordingCsvFormat format) throws IOException {
        return parse(line, previous, duration, format, null, null, null);
    }

    private static double[] parse(String line, double[] previous, double duration, RecordingCsvFormat format,
                                  List<double[]> gears, DisplaySeries<EnginePoint> engine, EvoSteering angles) throws IOException {
        String[] fields = line.split(",", -1);
        if (fields.length != format.columns()) throw new IOException("Invalid main recording CSV row.");
        double time = elapsed(fields[0]);
        if (time > duration || previous != null && time < previous[0]) throw new IOException("Unordered recording timestamps.");
        int segment = previous == null ? 0 : (int) previous[4];
        if (previous != null && time - previous[0] > GAP_SECONDS) segment++;
        try {
            double speed = Double.parseDouble(fields[8]), gas = Double.parseDouble(fields[2]);
            double brake = Double.parseDouble(fields[3]);
            if (!Double.isFinite(speed) || !Double.isFinite(gas) || !Double.isFinite(brake))
                throw new IOException("Non-finite main recording sample.");
            // Normalized steering input is available in both Rally and EVO recordings.
            double steer = steeringCommand(fields[7]);
            if (gears != null) recordGear(gears, time, fields, speed, gas, brake);
            if (engine != null) engine.add(time, engineSpeed(fields[6]));
            if (angles != null && format == RecordingCsvFormat.EVO_STEERING) angles.observe(time, fields, steer);
            return Double.isFinite(steer) ? new double[]{time, speed, gas, brake, segment, steer}
                    : new double[]{time, speed, gas, brake, segment};
        } catch (NumberFormatException e) {
            throw new IOException("Invalid number in main recording CSV.", e);
        }
    }

    /** Graphics runs more slowly than physics. A frozen HUD must not hold an angle through a gap. */
    private static final class EvoSteering {
        private final DisplaySeries<SteeringDegreesPoint> series;
        private int packet;
        private double updated = -1;
        private boolean moved, nonZero;

        EvoSteering(double duration) {
            series = new DisplaySeries<>(Sampling.STEP, duration / STEERING_INTERVALS,
                    (time, value, segment) -> new SteeringDegreesPoint(time, (int) value, segment));
        }

        void observe(double time, String[] fields, double input) {
            if (!fields[45].isEmpty() && "2".equals(fields[14])) {
                try {
                    int next = Integer.parseInt(fields[13]);
                    int degrees = Integer.parseInt(fields[45]);
                    if (updated < 0 || next != packet) {
                        updated = time;
                        packet = next;
                    }
                    if (time - updated <= GAP_SECONDS && TelemetryFrame.plausibleSteeringDegrees(degrees)) {
                        moved |= Math.abs(input) > .02;
                        nonZero |= degrees != 0;
                        series.add(time, degrees);
                        return;
                    }
                } catch (NumberFormatException ignored) { /* Optional, malformed HUD data. */ }
            }
            series.add(time, Double.NaN);
        }

        List<SteeringDegreesPoint> finish() {
            // Some versions leave unsupported offsets zero for the entire recording.
            return moved && !nonZero ? List.of() : series.finish();
        }
    }

    private static double engineSpeed(String field) {
        try {
            int rpm = Integer.parseInt(field);
            return rpm >= 0 ? rpm : Double.NaN;
        } catch (NumberFormatException unavailable) {
            return Double.NaN;
        }
    }

    @FunctionalInterface
    private interface PointFactory<T> {
        T create(double seconds, double value, int segment);
    }

    private enum Sampling { PERIODIC, STEP, LINEAR }

    // Sample channels independently of the pedal envelope, which can retain few rows at full throttle.
    // Test gaps on every source row, including those omitted from the response.
    private static final class DisplaySeries<T> {
        // Enough for 60 HUD changes/s for a full hour, with separate room for span endpoints.
        private static final int CHANGE_BUDGET = 147_456;
        private static final int PERIODIC_LIMIT = 98_304;
        private static final double INPUT_TOLERANCE = .001; // 0.1 percentage point
        private final ArrayList<T> points = new ArrayList<>();
        private final Sampling sampling;
        private final double interval;
        private final int limit;
        private final PointFactory<T> factory;
        private double lastTime = -1, emittedTime = -1, lastValue, emittedValue;
        private double minSlope, maxSlope;
        private int segment;

        DisplaySeries(Sampling sampling, double interval, PointFactory<T> factory) {
            this.sampling = sampling;
            limit = sampling == Sampling.PERIODIC ? PERIODIC_LIMIT : CHANGE_BUDGET + PERIODIC_LIMIT;
            this.interval = interval;
            this.factory = factory;
        }

        void add(double time, double value) {
            if (points.size() >= limit) return;
            if (!Double.isFinite(value) || time - lastTime > GAP_SECONDS) closeSpan();
            if (!Double.isFinite(value)) return;
            boolean keep = lastTime < 0 || retain(time, value);
            lastTime = time;
            lastValue = value;
            if (keep) emit();
        }

        private boolean retain(double time, double value) {
            if (sampling == Sampling.PERIODIC) return time - emittedTime >= interval;
            // Keep a rolling reserve for the rest of the run. Only sustained noise exhausts
            // it, and quiet sections restore the budget for later changes.
            boolean limited = points.size() >= CHANGE_BUDGET
                    && (interval == 0 || points.size() - CHANGE_BUDGET >= time / interval);
            if (sampling == Sampling.STEP) {
                // A HUD value takes effect at its own timestamp, even for a one-frame correction.
                return value != emittedValue && (!limited || time - emittedTime >= interval);
            }
            if (limited) return time - emittedTime >= interval;
            checkLine(time, value);
            return time - lastTime >= interval; // retain native samples on short recordings
        }

        // The browser interpolates normalized inputs. Each skipped sample narrows the allowed
        // slopes from the last emitted point. When the line no longer fits, keep the previous
        // real sample (the last valid endpoint) and start a new line there.
        private void checkLine(double time, double value) {
            if (time <= emittedTime) return;
            double slope = (value - emittedValue) / (time - emittedTime);
            if (slope < minSlope || slope > maxSlope) emit();
            double dt = time - emittedTime;
            if (dt <= 0) return;
            double delta = value - emittedValue;
            minSlope = Math.max(minSlope, (delta - INPUT_TOLERANCE) / dt);
            maxSlope = Math.min(maxSlope, (delta + INPUT_TOLERANCE) / dt);
        }

        private void emit() {
            if (points.size() < limit) points.add(factory.create(lastTime, lastValue, segment));
            emittedTime = lastTime;
            emittedValue = lastValue;
            minSlope = Double.NEGATIVE_INFINITY;
            maxSlope = Double.POSITIVE_INFINITY;
        }

        private void closeSpan() {
            if (lastTime < 0) return;
            if (emittedTime < lastTime) emit();
            lastTime = -1;
            segment++;
        }

        List<T> finish() {
            closeSpan();
            return List.copyOf(points);
        }
    }

    // Capture discrete transitions before envelope sampling can discard short shifts.
    private static final int MAX_GEAR_CHANGES = 32_768;

    private static void recordGear(List<double[]> changes, double time, String[] fields,
                                   double speed, double gas, double brake) {
        if (changes.size() > MAX_GEAR_CHANGES) return;
        int raw = rawGear(fields, speed, gas, brake);
        if (!changes.isEmpty()) {
            double[] last = changes.getLast();
            if (last[1] == raw) return;
            if (last[0] == time) {
                last[1] = raw;
                return;
            }
        }
        // End a noisy stream with unknown rather than holding the last gear indefinitely.
        changes.add(new double[]{time, changes.size() == MAX_GEAR_CHANGES ? -1 : raw});
    }

    private static int rawGear(String[] fields, double speed, double gas, double brake) {
        try {
            int raw = Integer.parseInt(fields[5]);
            // Menu frames with cleared physics also have the reverse code.
            if (raw == 0 && speed == 0 && gas == 0 && brake == 0 && Double.parseDouble(fields[6]) == 0
                    && Double.parseDouble(fields[4]) == 0 && Double.parseDouble(fields[7]) == 0) return -1;
            return raw;
        } catch (NumberFormatException ignored) {
            return -1;
        }
    }

    private static final class Buckets {
        private final double start, duration;
        private final ArrayList<double[]> output = new ArrayList<>();
        private final Envelope envelope = new Envelope();
        private int current = -1;

        Buckets(double start, double end) {
            this.start = start;
            this.duration = end - start;
        }

        void add(double[] point) {
            int next = bucket(point[0] - start, duration, CHART_BUCKETS);
            if (next != current) {
                envelope.flush(output);
                current = next;
            }
            envelope.add(point);
        }

        ArrayList<double[]> finish() {
            envelope.flush(output);
            return output;
        }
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
            if (last.startsWith("elapsed_ns,")) {
                format(last); // Accept a header-only file for either supported simulator.
                return 0;
            }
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
