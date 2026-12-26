package io.github.falconts50.racelogger.infrastructure.analysis;

import io.github.falconts50.racelogger.infrastructure.analysis.AnalysisData.EvoLap;
import io.github.falconts50.racelogger.infrastructure.analysis.AnalysisData.TrackPoint;

import java.util.ArrayList;
import java.util.List;
import java.util.TreeMap;

/** Older EVO files contain the first car's coordinates, which can belong to another driver. */
final class EvoRoute {
    private static final double MIN_METRES = 100;
    private static final double MAX_POSITION_ERROR = .20;
    private static final double MAX_PROGRESS_ERROR = .10;

    record Sample(TrackPoint point, double progress, double speedMps, boolean restart) { }

    private record Trace(int lapIndex, List<Sample> rows, double metres, boolean plausible) { }

    private EvoRoute() {}

    static List<TrackPoint> verify(List<Sample> samples, List<EvoLap> laps) {
        var traces = new ArrayList<Trace>();
        Trace reference = null;
        int from = 0;
        for (int i = 0; i < laps.size(); i++) {
            var lap = laps.get(i);
            while (from < samples.size()) {
                int to = from;
                while (to < samples.size() && (i == laps.size() - 1
                        || samples.get(to).point().seconds() < lap.endSeconds())) {
                    if (to > from && samples.get(to).restart()) break;
                    to++;
                }
                if (to == from) break;
                var trace = measure(i, samples.subList(from, to));
                traces.add(trace);
                if (reference == null && lap.complete() && lap.valid() && trace.plausible()
                        && trace.metres() >= MIN_METRES && coversLap(trace) && continuous(trace)
                        && matchesProgress(trace, trace.metres())) reference = trace;
                from = to;
            }
        }

        var route = new ArrayList<TrackPoint>(samples.size());
        var line = new TreeMap<Double, TrackPoint>();
        for (var trace : traces) {
            var lap = laps.get(trace.lapIndex());
            if (trace.plausible()) {
                for (var row : trace.rows()) if (Double.isFinite(row.point().x())) route.add(row.point());
            } else if (reference != null && lap.complete() && coversLap(trace)
                    && matchesProgress(trace, reference.metres())) {
                // Approximate position only. Keep the driver's own timestamps, loads and gaps.
                if (line.isEmpty()) {
                    for (var row : reference.rows()) line.put(row.progress(), row.point());
                }
                project(trace, line, route);
                laps.set(trace.lapIndex(), lap.projectedOn(laps.get(reference.lapIndex()).number()));
            }
        }
        if (route.size() < 2 || (laps.size() == 1 && route.getLast().distanceMetres() < 2)) return List.of();
        return List.copyOf(route);
    }

    private static boolean coversLap(Trace trace) {
        return trace.rows().getFirst().progress() < .01 && trace.rows().getLast().progress() > .99;
    }

    private static boolean continuous(Trace trace) {
        int segment = trace.rows().getFirst().point().segment();
        return trace.rows().stream().allMatch(row -> row.point().segment() == segment
                && Double.isFinite(row.point().x()));
    }

    // Compare each movement with integrated physics, since two different cars can
    // cover the same total distance around a circuit at very different times.
    private static Trace measure(int index, List<Sample> rows) {
        double travelled = 0, error = 0;
        Sample prior = null;
        for (var row : rows) {
            if (prior != null && row.point().segment() == prior.point().segment()) {
                double expected = travel(prior, row);
                double observed = Math.hypot(row.point().x() - prior.point().x(),
                        row.point().z() - prior.point().z());
                travelled += expected;
                error += Double.isFinite(observed) ? Math.abs(observed - expected) : expected;
            }
            prior = row;
        }
        return new Trace(index, rows, travelled, error <= MAX_POSITION_ERROR * Math.max(MIN_METRES, travelled));
    }

    private static double travel(Sample a, Sample b) {
        return (b.point().seconds() - a.point().seconds()) * (a.speedMps() + b.speedMps()) / 2;
    }

    private static boolean matchesProgress(Trace trace, double length) {
        double error = 0;
        var rows = trace.rows();
        for (int i = 1; i < rows.size(); i++) {
            var a = rows.get(i - 1);
            var b = rows.get(i);
            if (b.point().seconds() - a.point().seconds() > .25) return false;
            double delta = b.progress() - a.progress();
            if (Math.abs(delta) > .02) return false;
            error += Math.abs(delta * length - travel(a, b));
        }
        return error <= MAX_PROGRESS_ERROR * length;
    }

    private static void project(Trace trace, TreeMap<Double, TrackPoint> line, List<TrackPoint> route) {
        double distance = 0;
        Sample previous = null;
        for (var row : trace.rows()) {
            var p = row.point();
            var left = line.floorEntry(row.progress());
            var right = line.ceilingEntry(row.progress());
            if (left == null) left = right;
            if (right == null) right = left;
            var a = left.getValue();
            var b = right.getValue();
            double fraction = left.getKey().equals(right.getKey()) ? 0
                    : (row.progress() - left.getKey()) / (right.getKey() - left.getKey());
            if (previous != null && previous.point().segment() == p.segment()) distance += travel(previous, row);
            route.add(new TrackPoint(p.seconds(), a.x() + fraction * (b.x() - a.x()),
                    a.z() + fraction * (b.z() - a.z()), p.longitudinal(), p.segment(), p.lateralFeltRight(),
                    null, null, null, p.instrumentSegment(), null, null, distance));
            previous = row;
        }
    }
}
