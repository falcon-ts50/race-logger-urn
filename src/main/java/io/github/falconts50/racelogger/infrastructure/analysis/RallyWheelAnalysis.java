package io.github.falconts50.racelogger.infrastructure.analysis;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Random;

/** Retrospective braking assessment in the tested near-straight, forward-motion regime. */
final class RallyWheelAnalysis {
    static final double MIN_DURATION = 0.100;
    private static final double MAX_GAP = 0.060;
    private static final int WHEELS = 4;

    private RallyWheelAnalysis() { }

    record Frame(double time, long packet, float[] omega, float lateral, float forward,
                 double gas, double brake, double steer) {
        static Frame unavailable(double time) {
            return new Frame(time, -1, null, Float.NaN, Float.NaN, Double.NaN, Double.NaN, Double.NaN);
        }

        boolean straight() {
            return Float.isFinite(forward) && forward >= 10 && Math.abs(lateral) <= 0.1 * forward
                    && Math.abs(steer) <= 0.15;
        }
    }

    record Calibration(boolean[] observedRotation, double[] radii) { }

    /** Only the final four radii and availability bits survive the overview scan in the cache. */
    static final class Calibrator {
        private static final int CAPACITY = 4096;
        private final List<double[]> coast = new ArrayList<>();
        private final boolean[] observedRotation = new boolean[WHEELS];
        private final Random random = new Random(0);
        private long count;

        void accept(Frame f) {
            if (f.omega == null) return;
            for (int i = 0; i < WHEELS; i++) {
                if (Float.isFinite(f.omega[i]) && f.omega[i] != 0) observedRotation[i] = true;
            }
            if (!f.straight() || !(f.gas >= 0 && f.gas < 0.4 && f.brake >= 0 && f.brake < 0.02)) return;
            for (float w : f.omega) if (!Float.isFinite(w) || w <= 1) return;
            count++;
            long slot = count <= CAPACITY ? count - 1 : random.nextLong(count);
            if (slot >= CAPACITY) return;
            double[] ratios = new double[WHEELS];
            for (int i = 0; i < WHEELS; i++) ratios[i] = (double) f.forward / f.omega[i];
            if (slot == coast.size()) coast.add(ratios);
            else coast.set((int) slot, ratios);
        }

        Calibration finish() {
            if (count < 25) return new Calibration(observedRotation, null);
            int n = coast.size();
            var values = new double[n];
            var medians = new double[WHEELS];
            for (int i = 0; i < WHEELS; i++) {
                for (int j = 0; j < n; j++) values[j] = coast.get(j)[i];
                Arrays.sort(values);
                medians[i] = (values[n / 2] + values[(n - 1) / 2]) / 2;
            }
            return new Calibration(observedRotation, medians);
        }
    }

    /** Frames include sufficient context on each side of the requested block to confirm its boundary events. */
    static List<AnalysisData.WheelPoint> assess(List<Frame> frames, Calibration calibration) {
        var points = new ArrayList<AnalysisData.WheelPoint>(frames.size());
        int[] start = {-1, -1, -1, -1};
        Frame previous = null;
        for (var f : frames) {
            if (previous == null || previous.omega == null || f.packet < previous.packet
                    || f.time - previous.time > MAX_GAP + 1e-9) Arrays.fill(start, -1);
            previous = f;
            var rpm = f.omega == null ? null : new Double[WHEELS];
            var flags = f.omega != null && calibration.radii != null && f.straight() && f.brake >= .5 && f.brake <= 1
                    ? new Boolean[WHEELS] : null;
            int current = points.size();
            points.add(new AnalysisData.WheelPoint(f.time, rpm, flags));
            for (int i = 0; i < WHEELS; i++) {
                if (rpm != null && calibration.observedRotation[i] && Float.isFinite(f.omega[i]))
                    rpm[i] = f.omega[i] * (60 / (2 * Math.PI));
                if (flags == null || rpm[i] == null) {
                    start[i] = -1;
                    continue;
                }
                flags[i] = false;
                if (Math.abs(f.omega[i]) * calibration.radii[i] > .4 * f.forward) {
                    start[i] = -1;
                    continue;
                }
                if (start[i] == -1) start[i] = current;
                if (f.time - frames.get(start[i]).time >= MIN_DURATION - 1e-9) {
                    // Include the onset once a full interval is known. Backfill it only once.
                    for (int j = current; j >= start[i] && !points.get(j).candidates()[i]; j--)
                        points.get(j).candidates()[i] = true;
                }
            }
        }
        return points;
    }
}
