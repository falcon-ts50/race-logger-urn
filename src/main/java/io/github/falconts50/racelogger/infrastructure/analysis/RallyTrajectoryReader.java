package io.github.falconts50.racelogger.infrastructure.analysis;

import io.github.falconts50.racelogger.infrastructure.analysis.AnalysisData.InstrumentPoint;
import io.github.falconts50.racelogger.infrastructure.analysis.AnalysisData.LoadReading;
import io.github.falconts50.racelogger.infrastructure.analysis.AnalysisData.TrackPoint;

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
    private static final int POSITION_X = 256, POSITION_Z = 264;
    private static final ByteBuffer EMPTY_PHYSICS = ByteBuffer.allocate(800 - Integer.BYTES).asReadOnlyBuffer();
    private static final int SPEED_KMH = 28, WORLD_VX = 32, WORLD_VZ = 40, LATERAL = 44, LONGITUDINAL = 52;
    private static final int PRESSURE = 88, CORE_TEMPERATURE = 152, HEADING = 208;
    private static final int LOCAL_X = 568, LOCAL_Z = 576;
    private static final double MIN_SLIP_SPEED_MPS = 5.0;

    record Channels(List<TrackPoint> trajectory, List<InstrumentPoint> instruments, Index index) {}
    private record Checkpoint(long offset, Decoder state) {}
    record Index(List<Checkpoint> checkpoints, Speeds speeds) {}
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
        var decoder = new Decoder();
        var noPrimary = new Speeds(List.of());
        try (var csv = new RecordingCsv(path)) {
            if (!PROBE_HEADER.equals(csv.readLine())) return false;
            for (int i = 0; i < 16; i++) {
                checkCancelled(cancelled);
                String line = csv.readLine();
                if (line == null) return false;
                if (decoder.decode(line, noPrimary) instanceof TrackPoint) return true;
            }
        } catch (IOException | IllegalArgumentException unreadable) {
            return false; // The full reader also rejects this sidecar while retaining primary channels.
        }
        return null;
    }

    static Channels read(Path path, double duration, List<double[]> primary,
                         BooleanSupplier cancelled) throws IOException {
        var track = new DisplayBuckets<TrackPoint>(duration);
        var instruments = new DisplayBuckets<InstrumentPoint>(duration);
        var speeds = new Speeds(primary);
        var decoder = new Decoder();
        var checkpoints = new ArrayList<Checkpoint>();
        long stride = Math.max(256 * 1024, 1 + Files.size(path) / MAX_CHECKPOINTS);
        try (var csv = new RecordingCsv(path)) {
            if (!PROBE_HEADER.equals(csv.readLine())) throw new IOException("Unsupported channel capture header.");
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
                switch (decoder.decode(line, speeds)) {
                    case TrackPoint point -> track.add(point);
                    case InstrumentPoint point -> instruments.add(point);
                    case null -> { /* unstable or unrelated page */ }
                }
            }
        }
        checkCancelled(cancelled);
        return new Channels(track.finish(), instruments.finish(), new Index(List.copyOf(checkpoints), speeds));
    }

    static RallyAnalysisReader.TrajectoryWindow detail(Path path, Index index, double time,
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
        DisplayBuckets<TrackPoint> overflow = null;
        try (var csv = new RecordingCsv(path, first.offset())) {
            int row = 0;
            String line;
            while ((line = csv.readLine()) != null) {
                if ((row++ & 63) == 0) checkCancelled(cancelled);
                var reading = decoder.decode(line, index.speeds());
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
                overflow == null ? nativePoints : overflow.finish());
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

        Decoder() {}

        Decoder(Decoder other) {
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

        LoadReading decode(String line, Speeds speeds) throws IOException {
            String[] f = line.split(",", -1);
            if (f.length != 10) throw new IOException("Invalid channel capture row.");
            boolean isPhysics = "physics".equals(f[2]);
            if (!isPhysics && !"graphics".equals(f[2])) return null;
            long start = Long.parseLong(f[3]), end = Long.parseLong(f[4]);
            if (start < 0 || end < start) throw new IOException("Invalid channel read interval.");
            double t = (start + (end - start) * 0.5) / NANOS_PER_SECOND;
            if (t < time) throw new IOException("Unordered channel timestamps.");
            time = t;
            if (!"true".equals(f[7])) {
                if (isPhysics) physics = null;
                else previous = null;
                return null;
            }
            int expected = isPhysics ? 800 : 1588;
            if (Integer.parseInt(f[8]) != expected) throw new IOException("Unknown channel page layout.");
            byte[] raw = Base64.getDecoder().decode(f[9]);
            if (raw.length != expected) throw new IOException("Incomplete channel page.");
            ByteBuffer bytes = ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN);
            if (isPhysics) {
                // Some transitions return a correctly sized physics page containing just its counter.
                if (bytes.slice(Integer.BYTES, raw.length - Integer.BYTES).mismatch(EMPTY_PHYSICS) == -1) {
                    physics = null;
                    return null;
                }
                if (previousPhysicsTime >= 0 && (physics == null || t - previousPhysicsTime > PHYSICS_MAX_AGE_SECONDS))
                    physicsSegment++;
                physics = decodePhysics(bytes, t, physicsSegment);
                previousPhysicsTime = t;
                return physics.point();
            }

            float x = bytes.getFloat(POSITION_X), z = bytes.getFloat(POSITION_Z);
            if (!Float.isFinite(x) || !Float.isFinite(z)) {
                previous = null;
                return null;
            }
            Physics fresh = physics != null && t - previousPhysicsTime <= PHYSICS_MAX_AGE_SECONDS ? physics : null;
            double speed = fresh != null && Float.isFinite(fresh.speed()) && fresh.speed() >= 0
                    ? fresh.speed() : speeds.nearest(t);
            return position(new Position(t, x, z, speed), fresh);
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

    private static Physics decodePhysics(ByteBuffer bytes, double time, int segment) {
        float heading = bytes.getFloat(HEADING);
        // In raw Rally X/Z, zero heading looks along +Z; positive steering rotates the nose towards −X.
        Float forwardX = Float.isFinite(heading) ? (float) -Math.sin(heading) : null;
        Float forwardZ = Float.isFinite(heading) ? (float) Math.cos(heading) : null;
        float vx = bytes.getFloat(LOCAL_X), vz = bytes.getFloat(LOCAL_Z);
        Float slip = Float.isFinite(vx) && Float.isFinite(vz) && Math.hypot(vx, vz) >= MIN_SLIP_SPEED_MPS
                ? (float) Math.toDegrees(Math.atan2(Math.abs(vx), Math.abs(vz))) : null;
        // Local +X points to the driver's left in the recorded Rally layout. Acceleration left means felt load right.
        var point = new InstrumentPoint(time, segment, finite(bytes.getFloat(LONGITUDINAL)),
                finite(bytes.getFloat(LATERAL)), slip, wheels(bytes, PRESSURE), wheels(bytes, CORE_TEMPERATURE));
        return new Physics(point, bytes.getFloat(SPEED_KMH), forwardX, forwardZ,
                finite(bytes.getFloat(WORLD_VX)), finite(bytes.getFloat(WORLD_VZ)));
    }

    private static Float finite(float value) {
        return Float.isFinite(value) ? value : null;
    }

    private static Float[] wheels(ByteBuffer bytes, int offset) {
        var values = new Float[4];
        boolean hasReading = false;
        for (int i = 0; i < values.length; i++) {
            float value = bytes.getFloat(offset + i * Float.BYTES);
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
