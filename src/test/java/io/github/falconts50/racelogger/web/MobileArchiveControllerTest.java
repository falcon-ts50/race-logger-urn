package io.github.falconts50.racelogger.web;

import io.github.falconts50.racelogger.application.RecordingService;
import io.github.falconts50.racelogger.infrastructure.mobile.MobileArchiveStore;
import io.github.falconts50.racelogger.infrastructure.persistence.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.mock.web.MockHttpServletRequest;

import java.io.*;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.CancellationException;
import java.util.function.Consumer;
import java.util.zip.*;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class MobileArchiveControllerTest {
    @TempDir Path home;
    private final RecordingService recorder = mock(RecordingService.class);
    private RecordingLibrary library() {
        var path = home.resolve("recordings").toString();
        var store = new CsvRecordingStore(path);
        when(recorder.analysisCancellation()).thenReturn(() -> false);
        return new RecordingLibrary(store, new ProbeRecordingStore(store), path, home.toString());
    }

    private static final String HEADER = "time_us,source_time_us,received_time_us,clock_id,channel_id,source_id,"
            + "number_value,boolean_value,quality\n";
    private static final String MANIFEST = """
        {"sessionId":"fixture-1","startedAtEpochMillis":1234567890000,"recorderPlatform":"IOS",
         "format":"urn-mobile-telemetry","schemaVersion":1,"captureKind":"REAL_VEHICLE","testFixture":true,
         "status":"COMPLETED","timeUnit":"us","clockId":"session",
         "metadata":{"vehicle":{"id":"a","name":"Машина, 1"},"venue":{"id":"b","name":"Трасса"},
                     "layout":{"id":"c","venueId":"b","name":"Кольцо"}},
         "sources":[{"id":"phone","clockId":"imu","testFixture":true,"kind":"SYNTHETIC_MOTION"},
                    {"id":"adapter","clockId":"bus","testFixture":true,"kind":"SYNTHETIC_ADAPTER"}]}
        """;
    private static final String CHANNELS = """
        [{"id":"x","sourceId":"phone","stream":"MOTION","semanticId":"phone.accelerometer.x",
          "label":"X","unit":"m/s2","valueKind":"NUMBER","nominalRateHz":20},
         {"id":"abs","sourceId":"adapter","stream":"VEHICLE","semanticId":"abs.intervening",
          "label":"ABS","unit":"boolean","valueKind":"BOOLEAN","nominalRateHz":5}]
        """;

    // Generate independent fixtures in memory, never commit recordings.
    private static byte[] archive(Consumer<Map<String, String>> change) throws Exception {
        var files = new LinkedHashMap<String, String>();
        files.put("manifest.json", MANIFEST);
        files.put("channels.json", CHANNELS);
        files.put("motion.csv", HEADER + "25000000,4000000000,25000075,imu,x,phone,0.0,,VALID\n");
        files.put("location.csv", HEADER);
        files.put("vehicle.csv", HEADER + "19000000,100,19000000,bus,abs,adapter,,false,VALID\n"
                + "30000000,200,30000000,bus,abs,adapter,,true,STALE\n");
        files.put("events.csv", "time_us,kind,source_id,state,detail\n"
                + "20000000,SOURCE_STATE,adapter,DISCONNECTED,\"drop, \"\"quoted\"\"\nline\"\n"
                + "30000000,SOURCE_STATE,adapter,RECEIVING,\n");
        files.put("diagnostics.json", """
            {"durationMillis":31000,"sampleCount":3,"eventCount":2,"countsByChannel":{"x":1,"abs":2}}
            """);
        files.put("README.txt", "test");
        change.accept(files);
        var list = new StringBuilder();
        var digest = MessageDigest.getInstance("SHA-256");
        for (var entry : files.entrySet()) {
            list.append(HexFormat.of().formatHex(digest.digest(entry.getValue().getBytes(UTF_8))))
                    .append("  ").append(entry.getKey()).append('\n');
        }
        files.putIfAbsent("checksums.sha256", list.toString());
        var bytes = new ByteArrayOutputStream();
        try (var zip = new ZipOutputStream(bytes)) {
            for (var entry : files.entrySet()) {
                var member = new ZipEntry(entry.getKey());
                var data = entry.getValue().getBytes(UTF_8);
                CRC32 crc = new CRC32();
                crc.update(data);
                member.setCrc(crc.getValue());
                member.setMethod(ZipEntry.STORED);
                member.setSize(data.length);
                zip.putNextEntry(member);
                zip.write(data);
                zip.closeEntry();
            }
        }
        return bytes.toByteArray();
    }

    private static MockHttpServletRequest upload(byte[] contents) {
        var request = new MockHttpServletRequest("POST", "/api/library/mobile");
        request.setContentType("application/zip");
        request.setContent(contents);
        return request;
    }

    @Test void importsOnceSurvivesRestartAndKeepsIndependentMeasurements() throws Exception {
        var api = new MobileArchiveController(library(), recorder);
        var zip = archive(m -> {});
        var result = api.upload(upload(zip));
        assertThat(result.duplicate()).isFalse();
        assertThat(api.upload(upload(zip)).duplicate()).isTrue();
        var restarted = library();
        var history = new AnalysisController(recorder, restarted).history();
        assertThat(history.warnings()).isEmpty();
        var row = history.recordings().getFirst();
        assertThat(history.recordings()).hasSize(1);
        assertThat(row.session().source()).isEqualTo("mobile");
        assertThat(row.session().car()).isEqualTo("Машина, 1");
        assertThat(row.session().track()).isEqualTo("Трасса · Кольцо");
        assertThat(row.mobile().testFixture()).isTrue();
        assertThat(row.session().tyres()).isNull();
        var id = result.id();
        var session = new MobileArchiveController(restarted, recorder).analysis(id);
        var motion = session.channels().getFirst().samples().getFirst();
        assertThat(motion.value()).isEqualTo(0.0);
        assertThat(motion.sourceTimeUs()).isEqualTo(4_000_000_000L);
        assertThat(motion.receivedTimeUs()).isEqualTo(25_000_075);
        var vehicle = session.channels().getLast().samples();
        assertThat(vehicle).extracting("timeUs").containsExactly(19_000_000L, 30_000_000L);
        assertThat(vehicle.getFirst().value()).isEqualTo(false);
        assertThat(vehicle.getLast().quality()).isEqualTo("STALE");
        assertThat(session.events().getFirst().detail()).isEqualTo("drop, \"quoted\"\nline");
        assertThat(api.diagnostics(id).path("sampleCount").intValue()).isEqualTo(3);
        assertThat(api.export(id).getBody().getContentAsByteArray()).isEqualTo(zip);
    }

    @Test void deletionRemovesTheLocalMobileZipAndAllowsAnotherImport() throws Exception {
        var library = library();
        var api = new MobileArchiveController(library, recorder);
        var zip = archive(m -> {});
        var id = api.upload(upload(zip)).id();
        var local = library.mobile().file(id);
        var controller = new RecordingLibraryController(library, recorder);
        Path download = Files.write(Files.createDirectories(home.resolve("Downloads")).resolve("phone.zip"), zip);
        var preview = controller.deletion("mobile", id, "phone.zip");
        assertThat(preview.download().path()).isEqualTo(download.toString());
        assertThat(preview.files()).containsExactly(id + ".zip");
        // Preserve the timestamp and length to exercise byte comparison after staging.
        var stamp = Files.getLastModifiedTime(download);
        var replacement = zip.clone();
        replacement[replacement.length - 1] ^= 1;
        Files.write(download, replacement);
        Files.setLastModifiedTime(download, stamp);
        assertThatThrownBy(() -> controller.delete("mobile", id, preview.version(), "phone.zip", preview.download().version()))
                .isInstanceOfSatisfying(org.springframework.web.server.ResponseStatusException.class,
                        error -> assertThat(error.getStatusCode().value()).isEqualTo(409));
        assertThat(Files.readAllBytes(download)).isEqualTo(replacement);
        assertThat(local).exists();
        Files.write(download, zip);
        var verified = controller.deletion("mobile", id, "phone.zip");
        controller.delete("mobile", id, verified.version(), "phone.zip", verified.download().version());
        assertThat(download).doesNotExist();
        assertThat(local).doesNotExist();
        assertThat(new AnalysisController(recorder, library()).history().recordings()).isEmpty();
        assertThat(api.upload(upload(zip)).duplicate()).isFalse();
    }

    @Test void displaysTheOptionalTyreModelFromThePhoneProfileWithoutGuessingAxles() throws Exception {
        var api = new MobileArchiveController(library(), recorder);
        var file = archive(m -> m.put("manifest.json", MANIFEST.replace("\"metadata\":{",
                "\"metadata\":{\"tyreModel\":\"Track 01\",")));
        var id = api.upload(upload(file)).id();
        assertThat(api.analysis(id).info().tyreModel()).isEqualTo("Track 01");
        var tyres = new AnalysisController(recorder, library()).history().recordings().getFirst().session().tyres();
        assertThat(tyres.name()).isEqualTo("Track 01");
        assertThat(tyres.front()).isEmpty();
        assertThat(tyres.rear()).isEmpty();
    }

    @Test void acceptsRecoveredDeviceCaptureWithoutAdapterOrScenario() throws Exception {
        var api = new MobileArchiveController(library(), recorder);
        var id = UUID.randomUUID();
        var file = archive(m -> {
            m.put("manifest.json", MANIFEST.replace("fixture-1", id.toString()).replace("COMPLETED", "INTERRUPTED")
                    .replace("true", "false").replace("SYNTHETIC_", "DEVICE_")
                    .replace("Кольцо", "Трасса").replace("IOS", "ANDROID")
                    .replaceAll(",\\s*\\{\"id\":\"adapter\"[^}]+}", ""));
            m.put("channels.json", CHANNELS.substring(0, CHANNELS.indexOf("},") + 1) + "]");
            m.remove("vehicle.csv");
            m.put("events.csv", "time_us,kind,source_id,state,detail\n");
            m.put("diagnostics.json", "{\"durationMillis\":31000,\"sampleCount\":1,\"eventCount\":0,\"countsByChannel\":{\"x\":1}}");
        });
        assertThat(api.upload(upload(file)).id()).isEqualTo(id);
        var info = api.analysis(id).info();
        assertThat(info.testFixture()).isFalse();
        assertThat(info.interrupted()).isTrue();
        assertThat(info.platform()).isEqualTo("ANDROID");
        assertThat(info.track()).isEqualTo("Трасса");
    }

    @Test void rejectsMalformedArchivesEvenWithRecalculatedChecksums() throws Exception {
        var store = library().mobile();
        List<Consumer<Map<String, String>>> invalid = List.of(
                m -> m.put("../unexpected", "forbidden"),
                m -> m.put("checksums.sha256", ""),
                m -> m.remove("vehicle.csv"),
                m -> m.put("channels.json", "[]"),
                m -> m.put("diagnostics.json", "null"),
                m -> m.put("manifest.json", MANIFEST.replace("COMPLETED", "IN_PROGRESS")),
                m -> m.put("manifest.json", MANIFEST.replace("\"schemaVersion\":1", "\"schemaVersion\":2")),
                m -> m.put("manifest.json", MANIFEST.replace("\"schemaVersion\":1", "\"schemaVersion\":1,\"schemaVersion\":1")),
                m -> m.put("manifest.json", MANIFEST.replace("true", "false")),
                m -> m.put("manifest.json", MANIFEST.replace("Машина, 1", "  ")),
                m -> m.put("manifest.json", MANIFEST.replace("\"venueId\":\"b\"", "\"venueId\":\"a\"")),
                m -> m.put("motion.csv", HEADER + "0,0,1,imu,x,phone,NaN,,VALID\n"),
                m -> m.put("motion.csv", HEADER + "0,0,1,bus,x,phone,1,,VALID\n"),
                m -> m.put("motion.csv", HEADER + "0,0,1,imu,x,adapter,1,,VALID\n"),
                m -> m.put("motion.csv", HEADER + "0,0,1,imu,x,phone,1,false,VALID\n"),
                m -> m.put("motion.csv", HEADER + "0,0,1,imu,x,phone,1,,UNKNOWN\n"),
                m -> m.put("motion.csv", HEADER + "0,0,1,imu,x,phone,1,,\"VALID"),
                m -> m.put("events.csv", "time_us,kind,source_id,state,detail\n1,SOURCE_STATE,missing,STOPPED,\n"),
                m -> m.compute("vehicle.csv", (k, v) -> v.replace("30000000", "1")),
                m -> m.compute("diagnostics.json", (k, v) -> v.replace("\"abs\":2", "\"abs\":1")));
        for (var change : invalid) {
            var bytes = archive(change);
            assertThatThrownBy(() -> store.save(new ByteArrayInputStream(bytes), () -> false))
                    .isInstanceOf(MobileArchiveStore.Invalid.class);
        }
        assertThat(home.resolve("recordings/mobile")).isEmptyDirectory();
    }

    @Test void noOverwriteOnConflictOrConcurrentCapture() throws Exception {
        var api = new MobileArchiveController(library(), recorder);
        var bytes = archive(m -> {});
        var result = api.upload(upload(bytes));
        var other = archive(m -> m.put("README.txt", "another recording"));
        assertThatThrownBy(() -> api.upload(upload(other))).isInstanceOf(MobileArchiveStore.Conflict.class);
        assertThat(Files.readAllBytes(api.export(result.id()).getBody().getFile().toPath())).isEqualTo(bytes);
        when(recorder.analysisCancellation()).thenReturn(() -> true);
        assertThatThrownBy(() -> api.upload(upload(bytes))).isInstanceOf(CancellationException.class);
        assertThatThrownBy(() -> api.analysis(result.id())).isInstanceOf(CancellationException.class);
        try (var files = Files.list(home.resolve("recordings/mobile"))) {
            assertThat(files.map(path -> path.getFileName().toString())).containsExactly(result.id() + ".zip");
        }
    }

    @Test void corruptOrTruncatedArchivesAndCancelledUploadsLeaveNothingBehind() throws Exception {
        var store = library().mobile();
        var zip = archive(m -> {});
        var cut = Arrays.copyOf(zip, zip.length - 40);
        assertThatThrownBy(() -> store.save(new ByteArrayInputStream(cut), () -> false))
                .isInstanceOf(MobileArchiveStore.Invalid.class);
        zip[80] ^= 1;
        assertThatThrownBy(() -> store.save(new ByteArrayInputStream(zip), () -> false))
                .isInstanceOf(MobileArchiveStore.Invalid.class);
        int[] checks = {0};
        assertThatThrownBy(() -> store.save(new ByteArrayInputStream(zip), () -> ++checks[0] > 1))
                .isInstanceOf(CancellationException.class);
        assertThat(home.resolve("recordings/mobile")).isEmptyDirectory();
    }
}
