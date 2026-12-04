package io.github.falconts50.racelogger.infrastructure.analysis;

import io.github.falconts50.racelogger.infrastructure.analysis.AnalysisData.InstrumentPoint;
import io.github.falconts50.racelogger.infrastructure.analysis.AnalysisData.LoadReading;
import io.github.falconts50.racelogger.infrastructure.analysis.AnalysisData.TrackPoint;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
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

    record Channels(List<TrackPoint> trajectory, List<InstrumentPoint> instruments) {}

    private record Physics(InstrumentPoint point, float speed, Float forwardX, Float forwardZ,
                           Float worldVx, Float worldVz) {}
    private record Position(double time, double x, double z, double speedKmh) {}

    private RallyTrajectoryReader() {}

    static Channels read(Path path, double duration, List<double[]> primary,
                         BooleanSupplier cancelled) throws IOException {
        Physics physics = null;
        var track = new Track(duration);
        var instruments = new DisplayBuckets<InstrumentPoint>(duration);
        int physicsSegment = 0;
        double previousPhysicsTime = -1;
        double lastTime = -1;
        int row = 0;
        try (var csv = new RecordingCsv(path)) {
            if (!PROBE_HEADER.equals(csv.readLine())) throw new IOException("Unsupported channel capture header.");
            String line;
            while ((line = csv.readLine()) != null) {
                if ((row++ & 63) == 0) checkCancelled(cancelled);
                String[] f = line.split(",", -1);
                if (f.length != 10) throw new IOException("Invalid channel capture row.");
                boolean isPhysics = "physics".equals(f[2]);
                if (!isPhysics && !"graphics".equals(f[2])) continue;
                long start = Long.parseLong(f[3]), end = Long.parseLong(f[4]);
                if (start < 0 || end < start) throw new IOException("Invalid channel read interval.");
                double t = (start + (end - start) * 0.5) / NANOS_PER_SECOND;
                if (t < lastTime) throw new IOException("Unordered channel timestamps.");
                lastTime = t;
                if (!"true".equals(f[7])) {
                    if (isPhysics) physics = null;
                    else track.interrupt();
                    continue;
                }
                int expected = isPhysics ? 800 : 1588;
                if (Integer.parseInt(f[8]) != expected) throw new IOException("Unknown channel page layout.");
                byte[] raw = Base64.getDecoder().decode(f[9]);
                if (raw.length != expected) throw new IOException("Incomplete channel page.");
                ByteBuffer bytes = ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN);
                if (isPhysics) {
                    // Some session transitions return a correctly sized page containing just the counter.
                    if (bytes.slice(Integer.BYTES, raw.length - Integer.BYTES).mismatch(EMPTY_PHYSICS) == -1) {
                        physics = null;
                        continue;
                    }
                    boolean cut = previousPhysicsTime >= 0
                            && (physics == null || t - previousPhysicsTime > PHYSICS_MAX_AGE_SECONDS);
                    if (cut) physicsSegment++;
                    physics = decodePhysics(bytes, t, physicsSegment);
                    instruments.add(physics.point(), cut);
                    previousPhysicsTime = t;
                } else {
                    float x = bytes.getFloat(POSITION_X), z = bytes.getFloat(POSITION_Z);
                    if (!Float.isFinite(x) || !Float.isFinite(z)) {
                        track.interrupt();
                        continue;
                    }
                    // Physics is sampled before graphics; the two page counters are independent.
                    boolean fresh = physics != null && t - physics.point().seconds() <= PHYSICS_MAX_AGE_SECONDS;
                    double speed = fresh && Float.isFinite(physics.speed()) && physics.speed() >= 0
                            ? physics.speed() : nearbyPrimarySpeed(primary, t);
                    track.add(new Position(t, x, z, speed), fresh ? physics : null);
                }
            }
        }
        checkCancelled(cancelled);
        return new Channels(track.points.finish(), instruments.finish());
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

    private static double nearbyPrimarySpeed(List<double[]> primary, double time) {
        int lo = 0, hi = primary.size() - 1;
        while (lo < hi) {
            int mid = (lo + hi) >>> 1;
            if (primary.get(mid)[0] < time) lo = mid + 1;
            else hi = mid;
        }
        double[] nearest = primary.get(lo);
        if (lo > 0 && time - primary.get(lo - 1)[0] < Math.abs(nearest[0] - time)) nearest = primary.get(lo - 1);
        return Math.abs(nearest[0] - time) <= GAP_SECONDS ? nearest[1] : Double.NaN;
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

    private static final class Track {
        private final DisplayBuckets<TrackPoint> points;
        private double originX, originZ;
        private int segment;
        private boolean started;
        private Position previous;

        Track(double duration) {
            points = new DisplayBuckets<>(duration);
        }

        void interrupt() {
            previous = null;
        }

        void add(Position position, Physics physics) {
            boolean cut = false;
            if (!started) {
                originX = position.x();
                originZ = position.z();
                started = true;
            } else if (previous == null || discontinuous(previous, position)) {
                segment++;
                cut = true;
            }
            previous = position;
            var point = new TrackPoint(position.time(), position.x() - originX, position.z() - originZ,
                    physics == null ? null : physics.point().longitudinal(), segment,
                    physics == null ? null : physics.point().lateralFeltRight(),
                    physics == null ? null : physics.forwardX(), physics == null ? null : physics.forwardZ(),
                    physics == null ? null : physics.point().bodySlipDegrees(),
                    physics == null ? null : physics.point().segment(),
                    physics == null ? null : physics.worldVx(), physics == null ? null : physics.worldVz());
            points.add(point, cut);
        }
    }

    /** Retain load/slide peaks and both sides of a cut using at most seven real rows per bucket. */
    private static final class DisplayBuckets<T extends LoadReading> {
        private final List<T> output = new ArrayList<>();
        private final double duration;
        private int currentBucket = -1;
        private final List<T> candidates = new ArrayList<>(7);
        private T first, beforeCut, afterCut, last, peakSlip, left, right;

        DisplayBuckets(double duration) {
            this.duration = duration;
        }

        void add(T point, boolean cut) {
            int nextBucket = bucket(point.seconds(), duration, TRACK_BUCKETS);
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
