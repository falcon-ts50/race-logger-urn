package io.github.falconts50.racelogger.infrastructure.analysis;

import io.github.falconts50.racelogger.infrastructure.analysis.AnalysisData.EvoLap;
import io.github.falconts50.racelogger.infrastructure.analysis.AnalysisData.TrackPoint;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class EvoRouteTest {
    @Test
    void projectsOnlyMatchingProgressAndPreservesThePlayersSignals() {
        var laps = new ArrayList<>(List.of(lap(1), lap(2), lap(3)));
        var rows = new ArrayList<EvoRoute.Sample>();
        // The first sample is just past the line and the last is inside the finish window.
        for (int i = 0; i < 100; i++) rows.add(sample(i, i * 2, i / 100. + .001, 1));
        for (int i = 0; i < 100; i++) {
            // Same total distance but a different car's motion and a different start.
            int x = 900 + (i == 99 ? 198 : (i / 2) * 4);
            rows.add(sample(i + 100, x, i / 100. + .003, 2));
        }
        // Finish coverage alone is insufficient if progress jumps over half the lap.
        for (int i = 0; i < 100; i++) rows.add(sample(i + 200, Double.NaN, i < 50 ? .001 : .999, 3));
        var verified = EvoRoute.verify(rows, laps);
        assertThat(verified).hasSize(200);
        assertThat(laps.getFirst().referenceLap()).isNull();
        assertThat(laps.get(1).referenceLap()).isEqualTo(1);
        assertThat(laps.get(2).referenceLap()).isNull();
        assertThat(verified.get(150).seconds()).isEqualTo(15);
        assertThat(verified.get(150).x()).isBetween(100.39, 100.41);
        assertThat(verified.get(150).longitudinal()).isEqualTo(2f);
        assertThat(verified.get(150).segment()).isEqualTo(2);
        assertThat(verified.get(150).forwardX()).isNull();
    }

    @Test
    void hidesUnverifiablePositionsWithoutAReference() {
        var rows = new ArrayList<EvoRoute.Sample>();
        for (int i = 0; i < 100; i++) rows.add(sample(i, i * 4, i / 100., 1));
        assertThat(EvoRoute.verify(rows, List.of(lap(1)))).isEmpty();
    }

    private static EvoLap lap(int number) {
        return new EvoLap(number, (number - 1) * 10, number * 10, 10_000, true, true, false);
    }

    private static EvoRoute.Sample sample(int tick, double x, double progress, int segment) {
        var point = new TrackPoint(tick / 10., x, 12, (float) segment, segment, 0f, 1f, 0f,
                null, segment, null, null, tick * 2.);
        return new EvoRoute.Sample(point, progress, 20, false);
    }
}
