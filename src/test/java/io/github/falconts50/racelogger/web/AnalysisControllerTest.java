package io.github.falconts50.racelogger.web;

import io.github.falconts50.racelogger.application.RecordingService;
import io.github.falconts50.racelogger.application.RecordingStatus;
import io.github.falconts50.racelogger.application.diagnostics.CaptureDiagnostics;
import io.github.falconts50.racelogger.application.diagnostics.SessionDiagnostics;
import io.github.falconts50.racelogger.domain.SessionMetadata;
import io.github.falconts50.racelogger.infrastructure.persistence.CsvRecordingStore;
import io.github.falconts50.racelogger.infrastructure.persistence.ProbeRecordingStore;
import io.github.falconts50.racelogger.infrastructure.persistence.RecordingLibrary;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class AnalysisControllerTest {
    @TempDir Path directory;
    private final RecordingService recorder = mock(RecordingService.class);

    @Test
    void listsOnlyFinalizedCapturesInActualStartOrderAndOpensLegacyCsv() throws Exception {
        var recordings = new CsvRecordingStore(directory.toString());
        var controller = controller(recordings);
        when(recorder.analysisCancellation()).thenReturn(() -> false);
        var legacy = UUID.randomUUID();
        Files.writeString(recordings.path(legacy), """
                elapsed_ns,packet_id,gas,brake,fuel,gear_raw,rpm,steering_raw,speed_kmh
                1000000,1,0.8,0.0,20,3,5000,0.1,70.0
                """);
        var earlier = Instant.parse("2026-12-01T12:00:00Z");
        recordings.saveDiagnostics(legacy, sidecar(legacy, earlier, RecordingStatus.State.COMPLETED));
        var recent = UUID.randomUUID();
        // Reserve earlier, but actually start later than the legacy recording.
        try (var out = recordings.create(recent, earlier.minusSeconds(60), SessionMetadata.fromSimulator("Hill Climb", "Rally Car")
                .withNickname("Пилот 7")
                .withSimulatorSteering(new SessionMetadata.SteeringSettings(1080, true))
                .withTyres("Gravel", "", "").withOverrides("Hill Climb", ""))) {
            out.write("1000000,1,0.3,0,20,3,4500,0,65\n");
        }
        var empty = CaptureDiagnostics.empty();
        var metrics = new CaptureDiagnostics("JAVA_PARK", 500000, 3, 2, 8, 8,
                empty.waitTiming(), empty.readTiming(), empty.sampleIntervalTiming(), empty.writeTiming());
        recordings.saveDiagnostics(recent, sidecar(recent, earlier.plusSeconds(10), RecordingStatus.State.COMPLETED, metrics));
        var interrupted = UUID.randomUUID();
        try (var out = recordings.create(interrupted)) { out.write("incomplete\n"); }
        var failed = UUID.randomUUID();
        try (var out = recordings.create(failed)) { out.write("partial\n"); }
        recordings.saveDiagnostics(failed, sidecar(failed, earlier.plusSeconds(20), RecordingStatus.State.FAILED));

        var all = controller.history();
        assertThat(all.warnings()).isEmpty();
        assertThat(all.recordings()).hasSize(4);
        var byId = all.recordings().stream().collect(java.util.stream.Collectors.toMap(row -> row.session().id(), row -> row));
        assertThat(byId.get(recent).analysisAvailable()).isTrue();
        assertThat(byId.get(recent).session().nickname()).isEqualTo("Пилот 7");
        assertThat(byId.get(recent).diagnosticsFileName()).isEqualTo(recordings.descriptor(recent).diagnosticsFileName());
        assertThat(byId.get(legacy).legacy()).isTrue();
        assertThat(byId.get(interrupted).analysisAvailable()).isFalse();
        assertThat(byId.get(interrupted).diagnosticsAvailable()).isFalse();
        assertThat(byId.get(failed).analysisAvailable()).isFalse();
        assertThat(byId.get(failed).diagnosticsAvailable()).isTrue();
        assertThat(byId.get(failed).session().durationSeconds()).isNull();

        var history = controller.sessions();
        assertThat(history).extracting(AnalysisController.Session::id).containsExactly(recent, legacy);
        assertThat(history).extracting(AnalysisController.Session::nickname).containsExactly("Пилот 7", "");
        assertThat(history.getFirst().quality().queueDrops()).isEqualTo(2);
        assertThat(history.getLast().quality()).isNull();
        assertThat(history.getFirst().track()).isEqualTo("Hill Climb");
        assertThat(history.getFirst().car()).isEqualTo("Rally Car");
        assertThat(history.getFirst().tyres().name()).isEqualTo("Gravel");
        assertThat(history.getLast().tyres()).isNull();
        assertThat(history.getFirst().durationSeconds()).isEqualTo(1);
        assertThat(history.getFirst().hasTrajectory()).isFalse();
        assertThat(history.getLast().track()).isEmpty();
        assertThat(controller.analysis(legacy, null).samples()).hasSize(1);
        assertThat(controller.analysis(legacy, null).steeringRangeDegrees()).isNull();
        assertThat(controller.analysis(recent, null).steeringRangeDegrees()).isEqualTo(1080);
        assertThat(controller.pedals(legacy, null, 0, 0.1).samples()).hasSize(1);
        assertThatThrownBy(() -> controller.pedals(interrupted, null, 0, 1)).isInstanceOfSatisfying(ResponseStatusException.class,
                e -> assertThat(e.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND));
        assertThat(controller.trajectory(legacy, null, 0).trajectory()).isEmpty();
        assertThat(controller.analysis(legacy, null).trajectory()).isEmpty();
        assertThatThrownBy(() -> controller.analysis(interrupted, null)).isInstanceOfSatisfying(ResponseStatusException.class,
                e -> assertThat(e.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND));
        assertThatThrownBy(() -> controller.analysis(failed, null)).isInstanceOfSatisfying(ResponseStatusException.class,
                e -> assertThat(e.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND));
    }

    @Test
    void groupsShortEvoFragmentsWithoutChangingTheirIndividualRecordingIds() {
        var time = Instant.parse("2026-12-09T12:15:14Z");
        var starts = new int[]{0, 34, 62, 603};
        var durations = new double[]{16.13, 20.84, 536.28, 204.65};
        var entries = new java.util.ArrayList<AnalysisController.HistoryEntry>();
        for (int i = 0; i < starts.length; i++) {
            var id = UUID.randomUUID();
            var session = new AnalysisController.Session(id, "evo-" + i + ".csv",
                    time.plusSeconds(starts[i]), "local", directory.toString(),
                    "Imola", "", durations[i], i != 1, true); // One older EVO CSV has no trajectory.
            entries.add(new AnalysisController.HistoryEntry(session, true, true, "", false));
        }
        var earlierId = entries.getFirst().session().id();
        var lastId = entries.getLast().session().id();
        AnalysisController.groupAdjacentEvoSegments(entries);
        assertThat(entries).extracting(AnalysisController.HistoryEntry::sessionGroupId)
                .containsOnly(earlierId.toString());
        assertThat(entries).extracting(AnalysisController.HistoryEntry::segmentIndex)
                .containsExactly(1, 2, 3, 4);
        assertThat(entries).extracting(AnalysisController.HistoryEntry::segmentCount)
                .containsOnly(4);
        assertThat(entries.getLast().session().id()).isEqualTo(lastId);

        // Mix of diagnostic and legacy EVO formats is one inferred grouping, not a split.
        assertThat(entries.get(1).session().hasTrajectory()).isFalse();

        // A different source and a different simulator must never inherit the group.
        var other = new AnalysisController.HistoryEntry(new AnalysisController.Session(
                UUID.randomUUID(), "rally.csv", time.plusSeconds(825), "local",
                directory.toString(), "Imola", "", 90., true, false), true, true, "", false);
        var elsewhere = new AnalysisController.HistoryEntry(new AnalysisController.Session(
                UUID.randomUUID(), "evo.csv", time.plusSeconds(825), "external",
                directory.toString(), "Imola", "", 30., true, true), true, true, "", false);
        var isolated = new java.util.ArrayList<>(java.util.List.of(entries.getLast(), other, elsewhere));
        AnalysisController.groupAdjacentEvoSegments(isolated);
        assertThat(isolated).extracting(AnalysisController.HistoryEntry::sessionGroupId)
                .containsExactly(earlierId.toString(), null, null);
    }

    @Test
    void groupsEvoFragmentsOnlyWhenTheRecordedNicknamesMatch() {
        var time = Instant.parse("2026-12-30T12:15:14Z");
        var entries = new java.util.ArrayList<AnalysisController.HistoryEntry>();
        for (String nickname : new String[]{"urn", "urn", "Пилот 7", ""}) {
            var session = new AnalysisController.Session(UUID.randomUUID(), "evo.csv",
                    time.plusSeconds(60L * entries.size()), "local", directory.toString(),
                    "Imola", "Porsche", 50., true, true, null, null, nickname);
            entries.add(new AnalysisController.HistoryEntry(session, true, true, "", false));
        }
        AnalysisController.groupAdjacentEvoSegments(entries);
        assertThat(entries).extracting(AnalysisController.HistoryEntry::segmentCount)
                .containsExactly(2, 2, 1, 1);
        assertThat(entries).extracting(row -> row.session().nickname())
                .containsExactly("urn", "urn", "Пилот 7", "");
    }

    @Test
    void analysisSelectsTheRequestedSourceWhenTwoFoldersHaveTheSameUuid() throws Exception {
        var standard = directory.resolve("RaceLogger/recordings");
        var run = directory.resolve("RaceLogger/measurements/run/recordings");
        var current = new CsvRecordingStore(standard.toString());
        var archived = new CsvRecordingStore(run.toString());
        var id = UUID.randomUUID();
        var start = Instant.parse("2026-12-01T12:00:00Z");
        try (var out = current.create(id)) { out.write("1000000,1,0,0,20,3,4000,0,30\n"); }
        try (var out = archived.create(id)) { out.write("1000000,1,0,0,20,3,4000,0,60\n"); }
        for (var store : java.util.List.of(current, archived))
            store.saveDiagnostics(id, sidecar(id, start, RecordingStatus.State.COMPLETED));
        var library = new RecordingLibrary(current, new ProbeRecordingStore(current), standard.toString(), directory.toString());
        var controller = new AnalysisController(recorder, library);
        when(recorder.analysisCancellation()).thenReturn(() -> false);
        assertThat(controller.sessions()).hasSize(2);
        for (var session : controller.sessions()) {
            double expected = Path.of(session.directory()).equals(standard) ? 30 : 60;
            assertThat(controller.analysis(id, session.source()).samples().getFirst()[1]).isEqualTo(expected);
            assertThat(controller.pedals(id, session.source(), 0, .1).samples().getFirst()[1]).isEqualTo(expected);
        }
        assertThat(controller.analysis(id, null).samples().getFirst()[1]).isEqualTo(30);
        assertThatThrownBy(() -> controller.analysis(id, "unknown-source"))
                .isInstanceOfSatisfying(ResponseStatusException.class, e -> assertThat(e.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND));
    }

    @Test
    void acceptsOnlyFinishedProbeFromTheSameRecordingAndClock() throws Exception {
        var recordings = new CsvRecordingStore(directory.toString());
        var probes = new ProbeRecordingStore(recordings);
        var id = UUID.randomUUID();
        var start = Instant.parse("2026-12-01T12:00:00Z");
        var csv = directory.resolve(id + "-probe.csv");
        var summary = directory.resolve(id + "-probe.json");
        Files.createFile(csv);
        Files.writeString(summary, "");
        assertThat(probes.finalizedCsv(id, start)).isNull();

        String report = """
                {"schemaVersion":1,"recordingId":"%1$s","primaryFileName":"%1$s.csv",
                 "recordingStartedAt":"%2$s","endedAt":"%3$s","queueCapacity":512,
                 "status":{"recordingId":"%1$s","state":"LIMIT_REACHED","observed":20,"written":20,
                 "dropped":0,"unstable":0,"queueHighWater":1,"fileName":"%1$s-probe.csv"}}
                """.formatted(id, start, start.plusSeconds(1));
        Files.writeString(summary, report);
        assertThat(probes.finalizedCsv(id, start)).isEqualTo(csv);
        assertThat(probes.finalizedGraphicsCsv(id, start)).isEqualTo(csv); // Older reports may omit pages.
        String pages = """
                "pages":[{"page":"physics","mapping":"test","requestedBytes":800,"available":true,"error":null}]
                """.strip();
        Files.writeString(summary, report.replace("\"queueCapacity\":512", "\"queueCapacity\":512," + pages));
        assertThat(probes.finalizedCsv(id, start)).isEqualTo(csv);
        assertThat(probes.finalizedGraphicsCsv(id, start)).isNull();
        assertThat(probes.finalizedCsv(id, start.plusSeconds(2))).isNull();
        Files.writeString(summary, report.replace("LIMIT_REACHED", "FAILED"));
        assertThat(probes.finalizedCsv(id, start)).isNull();
    }

    @Test
    void historyAndDashboardUseTheSameFinalizedRallyLayoutAndRecoverAnOlderRawCapture() throws Exception {
        var recordings = new CsvRecordingStore(directory.toString());
        var store = new ProbeRecordingStore(recordings);
        var id = UUID.randomUUID();
        var start = Instant.parse("2026-12-01T12:00:00Z");
        var raw = Files.createFile(directory.resolve(id + "-probe.csv"));
        var compact = Files.createFile(directory.resolve(id + "-channels.csv"));
        String base = """
                {"schemaVersion":1,"recordingId":"%1$s","primaryFileName":"%1$s.csv",
                 "recordingStartedAt":"%2$s","endedAt":"%2$s","queueCapacity":512,
                 "status":{"recordingId":"%1$s","state":"COMPLETED","observed":12,"written":12,
                 "dropped":0,"unstable":0,"queueHighWater":1,"fileName":"%1$s-probe.csv"}}
                """.formatted(id, start);
        Files.writeString(directory.resolve(id + "-probe.json"), base);
        var summary = directory.resolve(id + "-channels.json");
        String valid = base.replace("-probe.csv", "-channels.csv").replace("\"queueCapacity\":512",
                "\"simulator\":\"AC_RALLY\",\"layout\":\"acr-0.7-candidate-v1\","
                        + "\"pages\":[{\"requestedBytes\":800,\"page\":\"physics\",\"available\":true},"
                        + "{\"requestedBytes\":1588,\"page\":\"graphics\",\"available\":true}]");
        Files.writeString(summary, valid);
        assertThat(store.finalizedCsv(id, start)).isEqualTo(compact);
        assertThat(store.finalizedGraphicsCsv(id, start)).isEqualTo(compact);
        Files.writeString(summary, valid.replace("\"graphics\",\"available\":true", "\"graphics\",\"available\":false"));
        assertThat(store.finalizedCsv(id, start)).isEqualTo(compact);
        assertThat(store.finalizedGraphicsCsv(id, start)).isNull();
        for (String suspect : java.util.List.of(valid.replace("AC_RALLY", "EVO"), valid.replace("candidate-v1", "candidate-v2"),
                valid.replace("COMPLETED", "FAILED"), valid.replace(id.toString(), UUID.randomUUID().toString()), "")) {
            Files.writeString(summary, suspect);
            assertThat(store.finalizedCsv(id, start)).isEqualTo(raw);
            assertThat(store.finalizedGraphicsCsv(id, start)).isEqualTo(raw);
        }
        assertThat(store.finalizedCsv(id, start.plusSeconds(1))).isNull();
    }

    @Test
    void recordingDeniesAllAnalysisIncludingOtherSessions() {
        var recordings = new CsvRecordingStore(directory.toString());
        var controller = controller(recordings);
        when(recorder.analysisCancellation()).thenReturn(() -> true);
        assertThatThrownBy(controller::history).isInstanceOfSatisfying(ResponseStatusException.class,
                e -> assertThat(e.getStatusCode()).isEqualTo(HttpStatus.CONFLICT));
        assertThatThrownBy(controller::sessions).isInstanceOfSatisfying(ResponseStatusException.class,
                e -> assertThat(e.getStatusCode()).isEqualTo(HttpStatus.CONFLICT));
        assertThatThrownBy(() -> controller.pedals(UUID.randomUUID(), null, 0, 1))
                .isInstanceOfSatisfying(ResponseStatusException.class, e -> assertThat(e.getStatusCode()).isEqualTo(HttpStatus.CONFLICT));
        assertThatThrownBy(() -> controller.trajectory(UUID.randomUUID(), null, 0))
                .isInstanceOfSatisfying(ResponseStatusException.class, e -> assertThat(e.getStatusCode()).isEqualTo(HttpStatus.CONFLICT));
        assertThatThrownBy(() -> controller.analysis(UUID.randomUUID(), null))
                .isInstanceOfSatisfying(ResponseStatusException.class, e -> assertThat(e.getStatusCode()).isEqualTo(HttpStatus.CONFLICT));
    }

    @Test
    void rejectsUnknownDetailSourcesAndInvalidTimes() {
        var controller = controller(new CsvRecordingStore(directory.toString()));
        when(recorder.analysisCancellation()).thenReturn(() -> false);
        for (double time : new double[]{Double.NaN, Double.POSITIVE_INFINITY, -1}) {
            assertThatThrownBy(() -> controller.trajectory(UUID.randomUUID(), null, time))
                    .isInstanceOfSatisfying(ResponseStatusException.class, e -> assertThat(e.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST));
        }
        for (var bounds : new double[][]{{1, 0}, {0, Double.NaN}, {Double.NEGATIVE_INFINITY, 0}, {-1, 1}}) {
            assertThatThrownBy(() -> controller.pedals(UUID.randomUUID(), null, bounds[0], bounds[1]))
                    .isInstanceOfSatisfying(ResponseStatusException.class, e -> assertThat(e.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST));
        }
        assertThatThrownBy(() -> controller.trajectory(UUID.randomUUID(), "unknown-source", 0))
                .isInstanceOfSatisfying(ResponseStatusException.class, e -> assertThat(e.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND));
    }

    private AnalysisController controller(CsvRecordingStore store) {
        return new AnalysisController(recorder, new RecordingLibrary(store, new ProbeRecordingStore(store),
                directory.toString(), directory.resolve("home").toString()));
    }

    private static SessionDiagnostics sidecar(UUID id, Instant start, RecordingStatus.State state) {
        return sidecar(id, start, state, CaptureDiagnostics.empty());
    }

    private static SessionDiagnostics sidecar(UUID id, Instant start, RecordingStatus.State state, CaptureDiagnostics metrics) {
        var snapshot = new RecordingStatus(state, id.toString(), 1, 0, 0, 0, 1, "Closed", null, metrics);
        return new SessionDiagnostics(1, id.toString(), SessionDiagnostics.Trigger.MANUAL, start, start,
                start.plusSeconds(1), SessionDiagnostics.TerminationReason.MANUAL_STOP, null, snapshot);
    }
}
