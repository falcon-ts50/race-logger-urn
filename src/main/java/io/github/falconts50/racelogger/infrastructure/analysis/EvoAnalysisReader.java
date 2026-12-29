package io.github.falconts50.racelogger.infrastructure.analysis;

import io.github.falconts50.racelogger.infrastructure.analysis.AnalysisData.InstrumentPoint;
import io.github.falconts50.racelogger.infrastructure.analysis.AnalysisData.TrackPoint;
import io.github.falconts50.racelogger.infrastructure.analysis.AnalysisData.EvoLap;
import io.github.falconts50.racelogger.infrastructure.analysis.AnalysisData.EvoAid;
import io.github.falconts50.racelogger.infrastructure.persistence.RecordingCsvFormat;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.function.BooleanSupplier;

/**
 * Independent reader for EVO's diagnostic CSV, not the Rally channel-capture layout.
 * The 333 Hz primary rows contain graphics samples at about 60 Hz. Consume only
 * fresh graphics packet IDs, and never connect positions across a teleport or a lap boundary.
 */
final class EvoAnalysisReader {
    private static final double MAX_GRAPHICS_GAP = .25;
    private static final double LAP_CONFIRMATION_WINDOW = .75;
    /**
     * EVO updates normalized position near the finish line before it updates the completed-lap
     * counter and lap timer (about 100-170 ms later on observed Spa-Francorchamps captures).
     * Retain the actual spatial crossing time, but only publish a lap after game confirmation.
     */
    private record PendingCrossing(double lapStart, double crossingTime, int completedBefore,
                                   boolean startedOnLine, boolean valid, boolean inPit,
                                   boolean awaitingOutlapReset) { }
    private static final double MIN_DISPLAY_INTERVAL = .055;
    private static final double MAX_PLAUSIBLE_G = 8.0; // Plausibility threshold; never silently display corrupted peaks.
    private static final int MAX_DISPLAY_POINTS = 32_768;

    record Result(List<TrackPoint> trajectory, List<InstrumentPoint> instruments, List<EvoLap> laps,
                  List<double[]> progress, List<EvoAid> aids) {
        RallyAnalysisReader.TrajectoryWindow window(double start, double end,
                List<AnalysisData.WheelPoint> wheels) {
            var points = trajectory.stream().filter(p -> p.seconds() >= start - .05 && p.seconds() <= end + .05).toList();
            return new RallyAnalysisReader.TrajectoryWindow(start, end, points, wheels);
        }
    }

    private EvoAnalysisReader() {}

    static Result read(Path path, double durationSeconds, BooleanSupplier cancelled) throws IOException {
        double displayInterval = Math.max(MIN_DISPLAY_INTERVAL, durationSeconds / (MAX_DISPLAY_POINTS - 512));
        var route = new ArrayList<EvoRoute.Sample>();
        var readings = new ArrayList<InstrumentPoint>();
        var laps = new ArrayList<EvoLap>();
        var progress = new ArrayList<double[]>();
        var aids = new ArrayList<EvoAid>();
        try (var csv = new RecordingCsv(path)) {
            String header = csv.readLine();
            boolean extended = RecordingCsvFormat.EVO_EXTENDED.header().equals(header);
            if (!extended && !RecordingCsvFormat.EVO_DIAGNOSTIC.header().equals(header))
                throw new IOException("Not an EVO diagnostic recording.");
            String line;
            long rows = 0;
            int lastGraphicsPacket = Integer.MIN_VALUE, segment = 0, lapNo = 1;
            double firstTime = Double.NaN, lapStart = 0, lastTime = Double.NaN;
            double previousX = 0, previousZ = 0, previousPos = Double.NaN;
            double originX = Double.NaN, originZ = Double.NaN, distance = 0, lastEmit = Double.NEGATIVE_INFINITY;
            boolean startedOnLine = false, lapValid = true, lapPit = false;
            boolean previousPosition = false;
            int previousCompletedLaps = -1;
            double counterChangeAt = Double.NaN;
            PendingCrossing pending = null;
            Boolean previousAbs = null, previousTc = null;
            while ((line = csv.readLine()) != null) {
                if ((++rows & 255) == 0) RallyAnalysisReader.checkCancelled(cancelled);
                var fields = line.split(",", -1);
                if (fields.length != (extended ? 45 : 32))
                    throw new IOException("Malformed EVO diagnostic sample.");
                if (fields[13].isEmpty()) continue;
                int packet;
                double time, x, z, pos, speed, currentLapMs;
                try {
                    packet = Integer.parseInt(fields[13]);
                    if (packet == lastGraphicsPacket) continue; // Graphics values would be duplicates.
                    time = Long.parseLong(fields[0]) / 1_000_000_000.0;
                    x = Double.parseDouble(fields[29]);
                    z = Double.parseDouble(fields[31]);
                    pos = Double.parseDouble(fields[19]);
                    speed = Double.parseDouble(fields[8]);
                    currentLapMs = Double.parseDouble(fields[16]);
                } catch (NumberFormatException malformed) {
                    continue; // Optional graphic data must not break the primary physics analysis.
                }
                if (!Double.isFinite(time) || time < 0 || !Double.isFinite(speed)) continue;
                lastGraphicsPacket = packet;
                if (!Double.isFinite(pos) || pos < 0 || pos > 1) {
                    // A change of camera can expose another driver's clock and progress.
                    pending = null;
                    startedOnLine = false;
                    previousPos = counterChangeAt = Double.NaN;
                    previousCompletedLaps = -1;
                    if (previousPosition) segment++;
                    previousPosition = false;
                    continue;
                }
                boolean inBox = "1".equals(fields[21]);
                boolean positioned = Double.isFinite(x) && Double.isFinite(z) && (x != 0 || z != 0)
                        && !(inBox && speed <= 1);
                if (Double.isNaN(firstTime)) {
                    firstTime = time;
                    lapStart = time;
                }
                if (positioned && Double.isNaN(originX)) {
                    originX = x;
                    originZ = z;
                }
                boolean inPit = inBox || "1".equals(fields[22]);
                boolean valid = "1".equals(fields[25]);
                int completedLaps = parsePositiveInt(fields[15]);
                int lastLapMs = parsePositiveInt(fields[17]);
                boolean clockNearStart = currentLapMs >= 0 && currentLapMs < 3500;
                boolean onTrackAtCountZero = completedLaps == 0 && speed > 20 && !inPit;
                // EVO can update the counter and clock on either side of the position wrap.
                boolean restart = previousCompletedLaps > 0 && completedLaps == 0 && lastLapMs == 0;
                if (restart) {
                    // The same CSV can cover consecutive sessions. Wait for a new out-lap finish.
                    startedOnLine = false;
                    pending = null;
                    counterChangeAt = Double.NaN;
                } else if (!inBox && previousCompletedLaps >= 0 && completedLaps > previousCompletedLaps)
                    counterChangeAt = time;
                double gap = Double.isNaN(lastTime) ? 0 : time - lastTime;
                double move = positioned && previousPosition ? Math.hypot(x - previousX, z - previousZ) : 0;
                boolean jump = restart || Double.isFinite(lastTime) && (gap <= 0 || gap > MAX_GRAPHICS_GAP
                        || move > 3 + Math.max(0, speed) / 3.6 * Math.max(gap, 0) * 4);

                if (pending != null) {
                    double confirmationDelay = time - pending.crossingTime();
                    boolean counted = !inBox && completedLaps > pending.completedBefore() && lastLapMs > 0;
                    // The initial finish may reset only the clock, several graphics ticks late.
                    // Both the crossing and the reset must be on track, without a teleport.
                    boolean outlapReset = pending.awaitingOutlapReset() && onTrackAtCountZero
                            && lastLapMs == 0 && !jump;
                    boolean confirmed = confirmationDelay >= 0
                            && confirmationDelay <= LAP_CONFIRMATION_WINDOW
                            && clockNearStart && (counted || outlapReset);
                    if (confirmed) {
                        // The stored spatial crossing, not this later counter update, defines the lap boundary.
                        boolean complete = counted && pending.startedOnLine() && !pending.inPit() && !inPit && !jump;
                        laps.add(new EvoLap(lapNo++, pending.lapStart(), pending.crossingTime(),
                                complete ? lastLapMs : null, complete, complete && pending.valid(),
                                pending.inPit()));
                        startedOnLine = true;
                        lapStart = pending.crossingTime();
                        // Until the clock resets, validity still refers to the previous lap.
                        lapValid = valid;
                        lapPit = inPit;
                        pending = null;
                    } else if (confirmationDelay > LAP_CONFIRMATION_WINDOW || jump || inBox
                            || (pending.awaitingOutlapReset() && inPit)) {
                        // An unconfirmed position reset is a discontinuity, not a counted lap.
                        lapValid &= pending.valid();
                        lapPit |= pending.inPit();
                        pending = null;
                    }
                }
                // Coordinates move continuously across start/finish while the game timer may still
                // show the *previous* lap. Reject jumps caused by teleporting to the pit box.
                // In the box the spectator feed may run laps while the player's car is stationary.
                boolean crossing = pending == null && !inBox && speed > 1
                        && Double.isFinite(previousPos) && previousPos > .9 && pos < .1
                        && gap > 0 && gap <= MAX_GRAPHICS_GAP && !jump;
                if (crossing) {
                    boolean recentlyCounted = Double.isFinite(counterChangeAt)
                            && time - counterChangeAt >= 0
                            && time - counterChangeAt <= LAP_CONFIRMATION_WINDOW
                            && lastLapMs > 0 && clockNearStart;
                    boolean firstOutlap = !startedOnLine && onTrackAtCountZero;
                    if (recentlyCounted || (firstOutlap && clockNearStart)) {
                        boolean complete = recentlyCounted && startedOnLine && !lapPit && !inPit;
                        laps.add(new EvoLap(lapNo++, lapStart, time,
                                complete ? lastLapMs : null, complete, complete && lapValid,
                                lapPit || inPit));
                        startedOnLine = true;
                        lapStart = time;
                        pending = null;
                    } else {
                        // Preserve the crossing time while waiting for the counter or first clock reset.
                        pending = new PendingCrossing(lapStart, time,
                                previousCompletedLaps >= 0 ? previousCompletedLaps : completedLaps,
                                startedOnLine, lapValid, lapPit, firstOutlap && lastLapMs == 0);
                    }
                    // Route discontinuity at the spatial finish even if confirmation comes later.
                    segment++;
                    distance = 0;
                    lapValid = valid;
                    lapPit = inPit;
                } else if (pending == null) {
                    lapValid &= valid;
                    lapPit |= inPit;
                }
                if (jump || (Double.isFinite(lastTime) && positioned != previousPosition)) segment++;
                if (!crossing && !jump) distance += move;
                boolean absActive = "1".equals(fields[23]);
                Boolean tcActive = !extended ? null : "1".equals(fields[44]) ? Boolean.TRUE
                        : "0".equals(fields[44]) ? Boolean.FALSE : null;
                boolean aidChange = previousAbs == null || absActive != previousAbs
                        || !java.util.Objects.equals(previousTc, tcActive);
                boolean send = crossing || jump || aidChange || time - lastEmit >= displayInterval;
                if (send && route.size() < MAX_DISPLAY_POINTS) {
                    Float longitudinal = validG(fields[28]);
                    Float lateral = validG(fields[26]);
                    // EVO accGx is lateral acceleration left; driver feels its opposite.
                    Float feltRight = lateral == null ? null : -lateral;
                    Float forwardX = !jump && move > .1 && speed > 8 ? (float) ((x - previousX) / move) : null;
                    Float forwardZ = !jump && move > .1 && speed > 8 ? (float) ((z - previousZ) / move) : null;
                    // Missing XYZ must not discard a valid lap clock, pedal or tyre sample.
                    var point = new TrackPoint(time, positioned ? x - originX : Double.NaN,
                            positioned ? z - originZ : Double.NaN, longitudinal, segment,
                            feltRight, forwardX, forwardZ, null, segment,
                            null, null, distance);
                    route.add(new EvoRoute.Sample(point, pos, speed / 3.6, restart));
                    // Match the speed to the progress sample itself, even when the primary chart is reduced.
                    if (!inBox) progress.add(new double[]{time, pos, speed});
                    Float[] pressures = extended ? tyreValues(fields, 32, 1, 100) : null;
                    Float[] coreTemperatures = extended ? tyreValues(fields, 36, -30, 180) : null;
                    readings.add(new InstrumentPoint(time, segment, longitudinal, feltRight,
                            null, pressures, coreTemperatures));
                    aids.add(new EvoAid(time, segment, absActive, tcActive,
                            extended ? maximumRawSlip(fields) : null,
                            finiteRaw(fields[2]), finiteRaw(fields[3])));
                    lastEmit = time;
                }
                previousAbs = absActive;
                previousTc = tcActive;
                previousX = x;
                previousZ = z;
                previousPosition = positioned;
                previousPos = pos;
                previousCompletedLaps = completedLaps;
                lastTime = time;
            }
            if (!Double.isNaN(lastTime)) {
                laps.add(new EvoLap(lapNo, lapStart, lastTime, null, false, false, lapPit));
            }
        }
        RallyAnalysisReader.checkCancelled(cancelled);
        var verified = EvoRoute.verify(route, laps);
        return new Result(verified, List.copyOf(readings), List.copyOf(laps),
                List.copyOf(progress), List.copyOf(aids));
    }

    private static float finiteRaw(String text) {
        try {
            float value = Float.parseFloat(text);
            return Float.isFinite(value) ? value : 0f;
        } catch (NumberFormatException ignored) {
            return 0f;
        }
    }

    private static Float[] tyreValues(String[] fields, int start, float min, float max) {
        var values = new Float[4];
        boolean any = false;
        for (int i = 0; i < 4; i++) {
            float value = finiteRaw(fields[start + i]);
            if (value > min && value <= max && value != 0f) {
                values[i] = value;
                any = true;
            }
        }
        // Never promote unpopulated, zero-filled shared-memory channels to tyre readings.
        return any ? values : null;
    }

    /** Raw EVO ratios are displayed as evidence only, not a brake/traction verdict. */
    private static Float maximumRawSlip(String[] fields) {
        Float greatest = null;
        for (int i = 40; i < 44; i++) {
            try {
                float value = Float.parseFloat(fields[i]);
                if (!Float.isFinite(value) || Math.abs(value) > 10) continue;
                float magnitude = Math.abs(value);
                if (greatest == null || magnitude > greatest) greatest = magnitude;
            } catch (NumberFormatException ignored) { /* Raw source did not expose this wheel. */ }
        }
        return greatest;
    }

    private static int parsePositiveInt(String text) {
        try {
            int value = Integer.parseInt(text);
            return Math.max(value, 0);
        } catch (NumberFormatException ignored) {
            return 0;
        }
    }

    private static Float validG(String text) {
        try {
            float value = Float.parseFloat(text);
            return Float.isFinite(value) && Math.abs(value) <= MAX_PLAUSIBLE_G ? value : null;
        } catch (NumberFormatException ignored) {
            return null;
        }
    }
}
