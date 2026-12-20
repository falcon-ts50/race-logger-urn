package io.github.falconts50.racelogger.infrastructure.mobile;

import tools.jackson.core.JacksonException;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Instant;
import java.util.*;
import java.util.function.BooleanSupplier;
import java.util.regex.Pattern;

import static io.github.falconts50.racelogger.infrastructure.mobile.MobileSession.*;
import static io.github.falconts50.racelogger.infrastructure.mobile.MobileZip.*;

public final class MobileArchiveReader {
    private static final JsonMapper JSON = JsonMapper.builder()
            .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS).build();
    private static final String SAMPLE_HEADER = "time_us,source_time_us,received_time_us,clock_id,channel_id,"
            + "source_id,number_value,boolean_value,quality";
    private static final Set<String> QUALITY = Set.of("VALID", "INVALID", "STALE", "NEEDS_CALIBRATION");
    private static final Set<String> STREAMS = Set.of("MOTION", "LOCATION", "VEHICLE");
    private static final Pattern DECIMAL = Pattern.compile("-?[0-9]+(?:\\.[0-9]+)?(?:[Ee][+-]?[0-9]+)?");
    private final Map<String, String> clocks = new HashMap<>();
    private final Map<String, Channel> channels = new LinkedHashMap<>();
    private final List<Event> events = new ArrayList<>();
    private final BooleanSupplier cancelled;
    private final Summary info;
    private final JsonNode manifest;
    private final JsonNode diagnostics;
    private final long durationUs;
    private int count;

    private MobileArchiveReader(MobileZip zip, BooleanSupplier cancelled) throws IOException {
        this.cancelled = cancelled;
        manifest = json(zip, "manifest.json");
        diagnostics = json(zip, "diagnostics.json");
        check("urn-mobile-telemetry".equals(text(manifest, "format"))
                && number(manifest, "schemaVersion") == 1
                && "REAL_VEHICLE".equals(text(manifest, "captureKind"))
                && "us".equals(text(manifest, "timeUnit")), "Unsupported format");
        String status = text(manifest, "status"), platform = text(manifest, "recorderPlatform");
        check(Set.of("COMPLETED", "INTERRUPTED").contains(status)
                && Set.of("IOS", "ANDROID").contains(platform), "Unsupported session");
        var sources = manifest.path("sources");
        check(sources.isArray() && !sources.isEmpty() && sources.size() <= 64, "Invalid sources");
        boolean fixture = false;
        for (var source : sources) {
            check(clocks.putIfAbsent(text(source, "id"), text(source, "clockId")) == null, "Duplicate source");
            boolean synthetic = flag(source, "testFixture");
            check(synthetic || !text(source, "kind").startsWith("SYNTHETIC_"), "Incorrect source provenance");
            fixture |= synthetic;
        }
        check(fixture == flag(manifest, "testFixture") && (fixture || manifest.path("scenario").isMissingNode()
                || manifest.path("scenario").isNull()), "Incorrect session provenance");
        var metadata = manifest.path("metadata");
        var vehicle = metadata.path("vehicle");
        var venue = metadata.path("venue");
        var layout = metadata.path("layout");
        text(vehicle, "id");
        text(layout, "id");
        check(text(venue, "id").equals(text(layout, "venueId")), "Wrong venue");
        String track = text(venue, "name").strip(), name = text(layout, "name").strip();
        if (!track.equals(name)) track += " · " + name;
        String tyreModel = metadata.hasNonNull("tyreModel") ? text(metadata, "tyreModel").strip() : null;
        String session = text(manifest, "sessionId");
        long start = number(manifest, "startedAtEpochMillis");
        long duration = number(diagnostics, "durationMillis");
        long total = number(diagnostics, "sampleCount");
        check(start <= 253402300799999L && duration <= 86_400_000 && total <= 100_000
                && number(diagnostics, "eventCount") <= 10_000, "Session exceeds limits");
        durationUs = duration * 1000;
        info = new Summary(identity(session), session, Instant.ofEpochMilli(start), platform,
                text(vehicle, "name").strip(), track, tyreModel, fixture, status.equals("INTERRUPTED"),
                duration / 1000d, (int) total);
    }

    // M0 interop fixtures also have textual IDs. No untrusted string ever becomes a path component.
    private static UUID identity(String session) {
        if (session.matches("(?i)[0-9a-f]{8}-(?:[0-9a-f]{4}-){3}[0-9a-f]{12}")) return UUID.fromString(session);
        return UUID.nameUUIDFromBytes(("urn-mobile/" + session).getBytes(StandardCharsets.UTF_8));
    }

    static Summary summary(Path path, BooleanSupplier cancelled) throws IOException {
        idle(cancelled);
        try (var zip = new MobileZip(path)) {
            return new MobileArchiveReader(zip, cancelled).info;
        }
    }

    public static MobileSession read(Path path, BooleanSupplier cancelled) throws IOException {
        idle(cancelled);
        try (var zip = new MobileZip(path)) {
            return new MobileArchiveReader(zip, cancelled).parse(zip);
        }
    }

    private MobileSession parse(MobileZip zip) throws IOException {
        var definitions = json(zip, "channels.json");
        check(definitions.isArray() && !definitions.isEmpty() && definitions.size() <= 256, "Invalid channels");
        for (var item : definitions) {
            String id = text(item, "id"), source = text(item, "sourceId"), kind = text(item, "valueKind");
            String stream = text(item, "stream");
            var rate = item.path("nominalRateHz");
            check(STREAMS.contains(stream) && clocks.containsKey(source) && Set.of("NUMBER", "BOOLEAN").contains(kind)
                    && rate.isNumber() && rate.doubleValue() > 0 && Double.isFinite(rate.doubleValue()), "Invalid definition");
            check(info.testFixture() || !"SYNTHETIC_GENERATOR".equals(item.path("capabilityEvidence").asString("")), "Synthetic data");
            var channel = new Channel(id, source, text(item, "semanticId"), text(item, "label"), text(item, "unit"),
                    stream, kind, rate.doubleValue(), item.path("coordinateFrame").asString(""), new ArrayList<>());
            check(channels.putIfAbsent(id, channel) == null, "Duplicate channel");
        }
        boolean vehicle = channels.values().stream().anyMatch(c -> c.stream().equals("VEHICLE"));
        check(vehicle == zip.hasVehicle(), "Vehicle stream mismatch");
        zip.text("README.txt");
        MobileCsv.parse(zip.text("events.csv"), "time_us,kind,source_id,state,detail", cancelled, this::event);
        for (var stream : STREAMS) {
            if (stream.equals("VEHICLE") && !vehicle) continue;
            idle(cancelled);
            MobileCsv.parse(zip.text(stream.toLowerCase(Locale.ROOT) + ".csv"), SAMPLE_HEADER, cancelled,
                    row -> sample(stream, row));
        }
        var counts = diagnostics.path("countsByChannel");
        check(counts.isObject() && counts.size() == channels.values().stream().filter(c -> !c.samples().isEmpty()).count(),
                "Wrong channel counts");
        for (var c : channels.values()) {
            if (!c.samples().isEmpty()) check(number(counts, c.id()) == c.samples().size(), "Channel count mismatch");
        }
        check(count == info.sampleCount() && events.size() == number(diagnostics, "eventCount"), "Wrong counts");
        return new MobileSession(info, manifest, diagnostics, List.copyOf(channels.values()), List.copyOf(events));
    }

    private void event(String[] row) throws IOException {
        long time = time(row[0]);
        check(time <= durationUs && events.size() < 10_000 && !row[1].isBlank()
                && (row[2].isEmpty() || clocks.containsKey(row[2])), "Invalid event");
        if (row[1].equals("SOURCE_STATE") || !row[3].isEmpty())
            check(!row[2].isEmpty() && Set.of("RECEIVING", "DISCONNECTED", "STOPPED").contains(row[3]), "Invalid state");
        events.add(new Event(time, row[1], row[2], row[3], row[4]));
    }

    private void sample(String stream, String[] row) throws IOException {
        Channel channel = channels.get(row[4]);
        check(channel != null && channel.stream().equals(stream) && channel.sourceId().equals(row[5])
                && clocks.get(row[5]).equals(row[3]) && QUALITY.contains(row[8]), "Invalid sample source or quality");
        long timestamp = time(row[0]), sourceTime = time(row[1]), receipt = time(row[2]);
        var points = channel.samples();
        check(++count <= info.sampleCount() && timestamp <= durationUs && receipt <= durationUs
                && (points.isEmpty() || points.getLast().timeUs() <= timestamp), "Invalid sample timeline");
        Object value;
        if (channel.valueKind().equals("BOOLEAN")) {
            check(row[6].isEmpty() && Set.of("true", "false").contains(row[7]), "Invalid boolean");
            value = Boolean.valueOf(row[7]);
        } else {
            check(row[7].isEmpty() && row[6].length() <= 64 && DECIMAL.matcher(row[6]).matches(), "Invalid number");
            double numeric = Double.parseDouble(row[6]);
            check(Double.isFinite(numeric), "Nonfinite sample");
            value = numeric;
        }
        points.add(new Sample(timestamp, sourceTime, receipt, value, row[8]));
    }

    private static JsonNode json(MobileZip zip, String name) throws IOException {
        try {
            return JSON.readTree(zip.text(name));
        } catch (JacksonException invalid) {
            throw new IOException("Invalid JSON", invalid);
        }
    }

    private static String text(JsonNode node, String key) throws IOException {
        var field = node.path(key);
        check(field.isString(), "Missing text");
        String value = field.stringValue();
        check(!value.isBlank() && value.length() <= 128 && value.codePoints().noneMatch(c ->
                Character.isISOControl(c) || Character.getType(c) == Character.FORMAT
                        || Character.getType(c) == Character.SURROGATE), "Invalid text");
        return value;
    }

    private static long number(JsonNode node, String key) throws IOException {
        var field = node.path(key);
        check(field.isIntegralNumber() && field.canConvertToLong() && field.longValue() >= 0, "Invalid count or time");
        return field.longValue();
    }

    private static boolean flag(JsonNode node, String key) throws IOException {
        var field = node.path(key);
        check(field.isBoolean(), "Missing flag");
        return field.booleanValue();
    }

    private static long time(String value) throws IOException {
        try {
            if (!value.isEmpty() && value.charAt(0) >= '0' && value.charAt(0) <= '9') {
                long time = Long.parseLong(value);
                if (time >= 0) return time;
            }
        } catch (NumberFormatException ignored) { }
        throw new IOException("Invalid microseconds");
    }
}
