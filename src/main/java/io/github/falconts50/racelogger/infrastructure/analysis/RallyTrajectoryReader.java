package io.github.falconts50.racelogger.infrastructure.analysis;

import io.github.falconts50.racelogger.infrastructure.analysis.AnalysisData.TrackPoint;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Base64;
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
    private static final int SPEED_KMH = 28, LONGITUDINAL = 52;

    private record Physics(double time, float speed, Float longitudinal) {}
    private record Position(double time, double x, double z, double speedKmh) {}

    private RallyTrajectoryReader() {}

    static List<TrackPoint> read(Path path, double duration, List<double[]> primary,
                                 BooleanSupplier cancelled) throws IOException {
        Physics physics = null;
        var track = new Track(duration);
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
                    float acceleration = bytes.getFloat(LONGITUDINAL);
                    physics = new Physics(t, bytes.getFloat(SPEED_KMH), Float.isFinite(acceleration) ? acceleration : null);
                } else {
                    float x = bytes.getFloat(POSITION_X), z = bytes.getFloat(POSITION_Z);
                    if (!Float.isFinite(x) || !Float.isFinite(z)) {
                        track.interrupt();
                        continue;
                    }
                    // Physics is sampled before graphics; the two page counters are independent.
                    boolean fresh = physics != null && t - physics.time() <= PHYSICS_MAX_AGE_SECONDS;
                    double speed = fresh && Float.isFinite(physics.speed()) && physics.speed() >= 0
                            ? physics.speed() : nearbyPrimarySpeed(primary, t);
                    Double longitudinal = fresh && physics.longitudinal() != null ? physics.longitudinal().doubleValue() : null;
                    track.add(new Position(t, x, z, speed), longitudinal);
                }
            }
        }
        checkCancelled(cancelled);
        track.flush();
        return track.output;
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
        private final List<TrackPoint> output = new ArrayList<>();
        private final double duration;
        private double originX, originZ;
        private int segment, currentBucket = -1;
        private Position previous;
        private TrackPoint first, beforeCut, afterCut, last;

        Track(double duration) {
            this.duration = duration;
        }

        void interrupt() {
            previous = null;
        }

        void add(Position position, Double longitudinal) {
            boolean cut = false;
            if (currentBucket < 0) {
                originX = position.x();
                originZ = position.z();
            } else if (previous == null || discontinuous(previous, position)) {
                segment++;
                cut = true;
            }
            previous = position;
            int nextBucket = bucket(position.time(), duration, TRACK_BUCKETS);
            if (currentBucket != nextBucket) {
                flush();
                currentBucket = nextBucket;
            }
            var point = new TrackPoint(position.time(), position.x() - originX, position.z() - originZ,
                    longitudinal, segment);
            if (first == null) first = point;
            else if (cut) {
                // Keep both sides of the last cut in each bucket. Segment IDs also protect all retained edges.
                beforeCut = last;
                afterCut = point;
            }
            last = point;
        }

        void flush() {
            append(first);
            append(beforeCut);
            append(afterCut);
            append(last);
            first = beforeCut = afterCut = last = null;
        }

        private void append(TrackPoint point) {
            if (point != null && (output.isEmpty() || output.getLast() != point)) output.add(point);
        }
    }
}
