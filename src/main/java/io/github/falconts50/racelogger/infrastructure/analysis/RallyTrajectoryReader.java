package io.github.falconts50.racelogger.infrastructure.analysis;

import io.github.falconts50.racelogger.infrastructure.analysis.AnalysisData.InstrumentPoint;
import io.github.falconts50.racelogger.infrastructure.analysis.AnalysisData.LoadReading;
import io.github.falconts50.racelogger.infrastructure.analysis.AnalysisData.TrackPoint;
import io.github.falconts50.racelogger.infrastructure.simulator.acr.RallyChannelCsv;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Comparator;
import java.util.List;
import java.util.function.BooleanSupplier;

import static io.github.falconts50.racelogger.infrastructure.analysis.RallyAnalysisReader.*;

/** Candidate Rally 0.7 channels, checked against recorded motion; offsets do not describe an EVO schema. */
final class RallyTrajectoryReader {
    private static final String PROBE_HEADER = "recording_elapsed_ns,reference_packet_id,page,read_start_elapsed_ns,"
            + "read_end_elapsed_ns,candidate_packet_before,candidate_packet_after,packet_stable,byte_count,raw_base64";
    private static final double PHYSICS_MAX_AGE_SECONDS = 0.06;
    private static final int TRACK_BUCKETS = 2048;
    // Indices into the compact CSV; raw snapshots use the same indices through RallyChannelCsv.rawValue.
    private static final int SPEED = 5, WORLD_VX = 6, WORLD_VZ = 7, LATERAL = 8, LONGITUDINAL = 9;
    private static final int HEADING = 10, LOCAL_VX = 11, LOCAL_VZ = 12, PRESSURE = 13, TEMPERATURE = 17;
    private static final int WHEEL_OMEGA = 21, POSITION_X = 25, POSITION_Z = 26;
    private static final ByteBuffer EMPTY_PHYSICS = ByteBuffer.allocate(800 - Integer.BYTES).asReadOnlyBuffer();
    private static final double MIN_SLIP_SPEED_MPS = 5.0;

    record Channels(List<TrackPoint> trajectory, List<InstrumentPoint> instruments, Index index) {}
    private record Checkpoint(long offset, Decoder state) {}
    record Index(List<Checkpoint> checkpoints, Speeds speeds, RallyWheelAnalysis.Calibration calibration) {}
    private static final int MAX_CHECKPOINTS = 256;
    static final int DETAIL_BLOCK_SECONDS = 10;
    // Even the fastest supported probe (200 Hz) fits natively within a 30 second detail window.
    private static final int MAX_DETAIL_ROWS = 8192;

    private record Physics(InstrumentPoint point, float speed, Float forwardX, Float forwardZ,
                           Float worldVx, Float worldVz) {}
    private record Position(double time, double x, double z, double speedKmh) {}

    private RallyTrajectoryReader() {}

    // Probe reports describe mapped pages, not the number of usable positions. Inspect a
    // bounded prefix; a later valid point remains possible after an inconclusive prefix.
    static Boolean hasTrajectory(Path path, BooleanSupplier cancelled) {
        if (path == null) return false;
        var noPrimary = new Speeds(List.of());
        try (var csv = new RecordingCsv(path)) {
            var decoder = new Decoder(csv.readLine());
            for (int i = 0; i < 16; i++) {
                checkCancelled(cancelled);
                String line = csv.readLine();
                if (line == null) return false;
                if (decoder.decode(line, noPrimary, null) instanceof TrackPoint) return true;
            }
        } catch (IOException | IllegalArgumentException unreadable) {
            return false; // The full reader also rejects this sidecar while retaining primary channels.
        }
        return null;
    }

    static Channels read(Path path, Path primaryPath, PrimaryAnalysisRows.Index primary,
                         BooleanSupplier cancelled) throws IOException {
        var track = new DisplayBuckets<TrackPoint>(primary.duration());
        var instruments = new DisplayBuckets<InstrumentPoint>(primary.duration());
        var speeds = new Speeds(primary.overview());
        var calibrator = new RallyWheelAnalysis.Calibrator();
        var checkpoints = new ArrayList<Checkpoint>();
        long stride = Math.max(256 * 1024, 1 + Files.size(path) / MAX_CHECKPOINTS);
        try (var csv = new RecordingCsv(path)) {
            var decoder = new Decoder(csv.readLine());
            try (var controls = decoder.compact ? primary.controls(primaryPath, 0, cancelled) : null) {
                long nextOffset = csv.bytePosition();
                String line;
                int row = 0;
                while (true) {
                    if ((row++ & 63) == 0) checkCancelled(cancelled);
                    if (csv.bytePosition() >= nextOffset && checkpoints.size() < MAX_CHECKPOINTS) {
                        checkpoints.add(new Checkpoint(csv.bytePosition(), new Decoder(decoder)));
                        nextOffset = csv.bytePosition() + stride;
                    }
                    line = csv.readLine();
                    if (line == null) break;
                    var reading = decoder.decode(line, speeds, controls);
                    if (decoder.wheel != null) calibrator.accept(decoder.wheel);
                    switch (reading) {
                        case TrackPoint point -> track.add(point);
                        case InstrumentPoint point -> instruments.add(point);
                        case null -> { /* unstable or unrelated page */ }
                    }
                }
            }
        }
        checkCancelled(cancelled);
        return new Channels(track.finish(), instruments.finish(), new Index(List.copyOf(checkpoints), speeds, calibrator.finish()));
    }

    static RallyAnalysisReader.TrajectoryWindow detail(Path path, Path primaryPath, PrimaryAnalysisRows.Index primary,
                                                       Index index, double time,
                                                       BooleanSupplier cancelled) throws IOException {
        double from = blockStart(time);
        double start = Math.max(0, from - DETAIL_BLOCK_SECONDS), end = from + 2 * DETAIL_BLOCK_SECONDS;
        // Pick a checkpoint strictly before the window (several pages may have the same timestamp).
        Checkpoint first = index.checkpoints().getFirst();
        for (var candidate : index.checkpoints()) {
            if (candidate.state().time >= start) break;
            first = candidate;
        }
        var decoder = new Decoder(first.state());
        var nativePoints = new ArrayList<TrackPoint>();
        var wheels = new ArrayList<RallyWheelAnalysis.Frame>();
        // Include whole events across block edges and allow the UI to select the closest native physics sample.
        double wheelStart = Math.max(0, from - .2), wheelEnd = from + DETAIL_BLOCK_SECONDS + .2;
        DisplayBuckets<TrackPoint> overflow = null;
        try (var csv = new RecordingCsv(path, first.offset());
             var controls = decoder.compact ? primary.controls(primaryPath, Math.max(0, decoder.time), cancelled) : null) {
            int row = 0;
            String line;
            while ((line = csv.readLine()) != null) {
                if ((row++ & 63) == 0) checkCancelled(cancelled);
                var reading = decoder.decode(line, index.speeds(), controls);
                if (decoder.wheel != null && decoder.time >= wheelStart && decoder.time <= wheelEnd
                        && wheels.size() <= MAX_DETAIL_ROWS) wheels.add(decoder.wheel);
                if (decoder.time > end) break;
                if (!(reading instanceof TrackPoint point) || point.seconds() < start) continue;
                if (nativePoints.size() == MAX_DETAIL_ROWS && overflow == null) {
                    // Damaged or externally generated full-rate captures still have bounded output.
                    overflow = new DisplayBuckets<>(start, end - start, 1024);
                    nativePoints.forEach(overflow::add);
                    nativePoints.clear();
                }
                if (overflow == null) nativePoints.add(point);
                else overflow.add(point);
            }
        }
        checkCancelled(cancelled);
        return new RallyAnalysisReader.TrajectoryWindow(from, from + DETAIL_BLOCK_SECONDS,
                overflow == null ? nativePoints : overflow.finish(),
                wheels.size() > MAX_DETAIL_ROWS ? List.of() : RallyWheelAnalysis.assess(wheels, index.calibration()));
    }

    static double blockStart(double time) {
        return Math.floor(time / DETAIL_BLOCK_SECONDS) * DETAIL_BLOCK_SECONDS;
    }

    // A small immutable summary of the primary speed used to recognize jumps when physics is missing.
    private record Speeds(double[] times, double[] values) {
        Speeds(List<double[]> rows) {
            this(new double[rows.size()], new double[rows.size()]);
            for (int i = 0; i < rows.size(); i++) {
                times[i] = rows.get(i)[0];
                values[i] = rows.get(i)[1];
            }
        }

        double nearest(double time) {
            if (times.length == 0) return Double.NaN;
            int lo = 0, hi = times.length - 1;
            while (lo < hi) {
                int mid = (lo + hi) >>> 1;
                if (times[mid] < time) lo = mid + 1;
                else hi = mid;
            }
            if (lo > 0 && time - times[lo - 1] < Math.abs(times[lo] - time)) lo--;
            return Math.abs(times[lo] - time) <= GAP_SECONDS ? values[lo] : Double.NaN;
        }
    }

    /** Copyable parser state, so a detail scan resumes with the original alignment, origin and distance. */
    private static final class Decoder {
        private double time = -1, previousPhysicsTime = -1;
        private int physicsSegment, segment;
        private Physics physics;
        private Position previous;
        private boolean started;
        private double originX, originZ, distance;

        private final boolean compact;
        private long lastWheelPacket = -1;
        private RallyWheelAnalysis.Frame wheel;

        Decoder(String header) throws IOException {
            compact = RallyChannelCsv.HEADER.equals(header);
            if (!compact && !PROBE_HEADER.equals(header)) throw new IOException("Unsupported channel capture header.");
        }

        Decoder(Decoder other) {
            compact = other.compact;
            lastWheelPacket = other.lastWheelPacket;
            time = other.time;
            previousPhysicsTime = other.previousPhysicsTime;
            physicsSegment = other.physicsSegment;
            physics = other.physics;
            segment = other.segment;
            previous = other.previous;
            started = other.started;
            originX = other.originX;
            originZ = other.originZ;
            distance = other.distance;
        }

        LoadReading decode(String line, Speeds speeds, PrimaryAnalysisRows.Controls controls) throws IOException {
            wheel = null;
            String[] f = line.split(",", -1);
            if (compact) return compactRow(f, speeds, controls);
            if (f.length != 10) throw new IOException("Invalid channel capture row.");
            boolean isPhysics = "physics".equals(f[2]);
            if (!isPhysics && !"graphics".equals(f[2])) return null;
            timestamp(f[3], f[4]);
            if (!"true".equals(f[7])) return unavailable(isPhysics);
            int expected = isPhysics ? 800 : 1588;
            if (Integer.parseInt(f[8]) != expected) throw new IOException("Unknown channel page layout.");
            byte[] raw = Base64.getDecoder().decode(f[9]);
            if (raw.length != expected) throw new IOException("Incomplete channel page.");
            var bytes = ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN);
            // Some transitions return a correctly sized physics page containing just its counter.
            if (isPhysics && bytes.slice(Integer.BYTES, raw.length - Integer.BYTES).mismatch(EMPTY_PHYSICS) == -1)
                return unavailable(true);
            Columns values = column -> RallyChannelCsv.rawValue(bytes, column);
            if (isPhysics) readWheel(Integer.toUnsignedLong(bytes.getInt(0)), values,
                    bytes.getFloat(4), bytes.getFloat(8), bytes.getFloat(24));
            return reading(isPhysics, values, speeds);
        }

        private LoadReading compactRow(String[] fields, Speeds speeds, PrimaryAnalysisRows.Controls controls) throws IOException {
            if (fields.length != RallyChannelCsv.COLUMN_COUNT) throw new IOException("Invalid compact channel row.");
            boolean isPhysics = "physics".equals(fields[2]);
            if (!isPhysics && !"graphics".equals(fields[2])) throw new IOException("Unknown channel page.");
            timestamp(fields[0], fields[1]);
            if ("false".equals(fields[4])) return unavailable(isPhysics);
            if (!"true".equals(fields[4])) throw new IOException("Invalid channel availability.");
            Columns values = column -> fields[column].isEmpty() ? Float.NaN : Float.parseFloat(fields[column]);
            if (isPhysics && controls != null) {
                double[] primary = controls.nearest(time);
                try {
                    long packet = Integer.toUnsignedLong(Integer.parseUnsignedInt(fields[3]));
                    readWheel(packet, values, primary == null ? Double.NaN : primary[2],
                            primary == null ? Double.NaN : primary[3],
                            primary == null || primary.length <= 5 ? Double.NaN : primary[5]);
                } catch (NumberFormatException badPacket) {
                    lastWheelPacket = -1;
                    wheel = RallyWheelAnalysis.Frame.unavailable(time);
                }
            }
            return reading(isPhysics, values, speeds);
        }

        private void readWheel(long packet, Columns values, double gas, double brake, double steer) {
            if (packet == lastWheelPacket) return; // Frozen pages must not prolong a braking event.
            lastWheelPacket = packet;
            float[] omega = new float[4];
            for (int i = 0; i < omega.length; i++) {
                try { omega[i] = values.get(WHEEL_OMEGA + i); }
                catch (NumberFormatException badWheel) { omega[i] = Float.NaN; }
            }
            wheel = new RallyWheelAnalysis.Frame(time, packet, omega, values.get(LOCAL_VX), values.get(LOCAL_VZ),
                    gas, brake, steer);
        }

        private void timestamp(String started, String ended) throws IOException {
            long start = Long.parseLong(started), end = Long.parseLong(ended);
            if (start < 0 || end < start) throw new IOException("Invalid channel read interval.");
            double midpoint = (start + (end - start) * 0.5) / NANOS_PER_SECOND;
            if (midpoint < time) throw new IOException("Unordered channel timestamps.");
            time = midpoint;
        }

        private LoadReading unavailable(boolean isPhysics) {
            if (isPhysics) {
                physics = null;
                lastWheelPacket = -1;
                wheel = RallyWheelAnalysis.Frame.unavailable(time);
            } else previous = null;
            return null;
        }

        private LoadReading reading(boolean isPhysics, Columns values, Speeds speeds) {
            if (isPhysics) {
                if (previousPhysicsTime >= 0 && (physics == null || time - previousPhysicsTime > PHYSICS_MAX_AGE_SECONDS))
                    physicsSegment++;
                physics = decodePhysics(values, time, physicsSegment);
                previousPhysicsTime = time;
                return physics.point();
            }

            float x = values.get(POSITION_X), z = values.get(POSITION_Z);
            if (!Float.isFinite(x) || !Float.isFinite(z)) {
                previous = null;
                return null;
            }
            Physics fresh = physics != null && time - previousPhysicsTime <= PHYSICS_MAX_AGE_SECONDS ? physics : null;
            double speed = fresh != null && Float.isFinite(fresh.speed()) && fresh.speed() >= 0
                    ? fresh.speed() : speeds.nearest(time);
            return position(new Position(time, x, z, speed), fresh);
        }

        private TrackPoint position(Position position, Physics fresh) {
            if (!started) {
                originX = position.x();
                originZ = position.z();
                started = true;
            } else if (previous == null || discontinuous(previous, position)) {
                segment++;
            } else {
                distance += Math.hypot(position.x() - previous.x(), position.z() - previous.z());
            }
            previous = position;
            return new TrackPoint(position.time(), position.x() - originX, position.z() - originZ,
                    fresh == null ? null : fresh.point().longitudinal(), segment,
                    fresh == null ? null : fresh.point().lateralFeltRight(),
                    fresh == null ? null : fresh.forwardX(), fresh == null ? null : fresh.forwardZ(),
                    fresh == null ? null : fresh.point().bodySlipDegrees(),
                    fresh == null ? null : fresh.point().segment(),
                    fresh == null ? null : fresh.worldVx(), fresh == null ? null : fresh.worldVz(), distance);
        }
    }

    /** Column indices use the compact schema for both on-disk formats. */
    @FunctionalInterface
    private interface Columns {
        float get(int column);
    }

    private static Physics decodePhysics(Columns values, double time, int segment) {
        float heading = values.get(HEADING);
        // In raw Rally X/Z, zero heading looks along +Z; positive steering rotates the nose towards −X.
        Float forwardX = Float.isFinite(heading) ? (float) -Math.sin(heading) : null;
        Float forwardZ = Float.isFinite(heading) ? (float) Math.cos(heading) : null;
        float vx = values.get(LOCAL_VX), vz = values.get(LOCAL_VZ);
        Float slip = Float.isFinite(vx) && Float.isFinite(vz) && Math.hypot(vx, vz) >= MIN_SLIP_SPEED_MPS
                ? (float) Math.toDegrees(Math.atan2(Math.abs(vx), Math.abs(vz))) : null;
        // Local +X points to the driver's left in the recorded Rally layout. Acceleration left means felt load right.
        var point = new InstrumentPoint(time, segment, finite(values.get(LONGITUDINAL)),
                finite(values.get(LATERAL)), slip, wheels(values, PRESSURE), wheels(values, TEMPERATURE));
        return new Physics(point, values.get(SPEED), forwardX, forwardZ,
                finite(values.get(WORLD_VX)), finite(values.get(WORLD_VZ)));
    }

    private static Float finite(float value) {
        return Float.isFinite(value) ? value : null;
    }

    private static Float[] wheels(Columns columns, int firstColumn) {
        var values = new Float[4];
        boolean hasReading = false;
        for (int i = 0; i < values.length; i++) {
            float value = columns.get(firstColumn + i);
            if (Float.isFinite(value) && value > 0) {
                values[i] = value;
                hasReading = true;
            }
        }
        // A zero-filled optional array cannot establish four real tire readings.
        return hasReading ? values : null;
    }

    private static boolean discontinuous(Position from, Position to) {
        double dt = to.time() - from.time();
        if (dt <= 0 || dt > GAP_SECONDS) return true;
        double reportedKmh = Math.max(from.speedKmh(), to.speedKmh());
        if (!Double.isFinite(reportedKmh)) return true;
        // Rendering can repeat a position then catch up. Allow 1 m plus three times the expected travel.
        double limitMetres = 1.0 + 3.0 * reportedKmh / 3.6 * dt;
        return Math.hypot(to.x() - from.x(), to.z() - from.z()) > limitMetres;
    }

    /** Retain load/slide peaks and both sides of a cut using at most seven real rows per bucket. */
    private static final class DisplayBuckets<T extends LoadReading> {
        private final List<T> output = new ArrayList<>();
        private final double start, duration;
        private final int buckets;
        private int lastSegment = -1;
        private int currentBucket = -1;
        private final List<T> candidates = new ArrayList<>(7);
        private T first, beforeCut, afterCut, last, peakSlip, left, right;

        DisplayBuckets(double duration) {
            this(0, duration, TRACK_BUCKETS);
        }

        DisplayBuckets(double start, double duration, int buckets) {
            this.start = start;
            this.duration = duration;
            this.buckets = buckets;
        }

        void add(T point) {
            boolean cut = point.segment() != lastSegment;
            lastSegment = point.segment();
            int nextBucket = bucket(point.seconds() - start, duration, buckets);
            if (currentBucket != nextBucket) {
                flush();
                currentBucket = nextBucket;
            }
            if (first == null) first = point;
            else if (cut) {
                beforeCut = last;
                afterCut = point;
            }
            Float slip = point.bodySlipDegrees(), lateral = point.lateralFeltRight();
            if (slip != null && (peakSlip == null || slip > peakSlip.bodySlipDegrees())) peakSlip = point;
            if (lateral != null) {
                if (left == null || lateral < left.lateralFeltRight()) left = point;
                if (right == null || lateral > right.lateralFeltRight()) right = point;
            }
            last = point;
        }

        List<T> finish() {
            flush();
            return output;
        }

        private void flush() {
            if (first == null) return;
            candidates.add(first);
            if (beforeCut != null) candidates.add(beforeCut);
            if (afterCut != null) candidates.add(afterCut);
            if (peakSlip != null) candidates.add(peakSlip);
            if (left != null) candidates.add(left);
            if (right != null) candidates.add(right);
            candidates.add(last);
            candidates.sort(Comparator.comparingDouble(LoadReading::seconds));
            for (T point : candidates) {
                if (output.isEmpty() || output.getLast() != point) output.add(point);
            }
            candidates.clear();
            first = beforeCut = afterCut = last = peakSlip = left = right = null;
        }
    }
}
