package io.github.falconts50.racelogger.infrastructure.persistence;

import io.github.falconts50.racelogger.domain.SessionMetadata;
import java.text.Normalizer;
import java.time.LocalDate;
import java.util.Locale;

final class RecordingFileNames {
    private static final int LABEL_CODE_POINTS = 48;
    private static final int LABEL_UTF8_BYTES = 96;

    static String reservation(LocalDate date, int sequence) {
        return date + "_" + String.format(Locale.ROOT, "%03d", sequence) + ".json";
    }

    static String csv(LocalDate date, int sequence, SessionMetadata metadata) {
        String key = reservation(date, sequence);
        return key.substring(0, key.length() - 5) + "_" + label(metadata.track(), "unknown-track")
                + "_" + label(metadata.car(), "unknown-car") + ".csv";
    }

    static String diagnostics(String csv) { return csv.substring(0, csv.length() - 4) + "-diagnostics.json"; }

    private static String label(String value, String fallback) {
        String normalized = Normalizer.normalize(value == null ? "" : value, Normalizer.Form.NFKC);
        var result = new StringBuilder();
        int kept = 0;
        int bytes = 0;
        for (int offset = 0; offset < normalized.length() && kept < LABEL_CODE_POINTS;) {
            int point = normalized.codePointAt(offset);
            offset += Character.charCount(point);
            int type = Character.getType(point);
            if (Character.isLetterOrDigit(point) || type == Character.NON_SPACING_MARK
                    || type == Character.COMBINING_SPACING_MARK) {
                int encoded = point <= 0x7f ? 1 : point <= 0x7ff ? 2 : point <= 0xffff ? 3 : 4;
                if (bytes + encoded > LABEL_UTF8_BYTES) break;
                result.appendCodePoint(point);
                kept++;
                bytes += encoded;
            } else if (!result.isEmpty() && result.charAt(result.length() - 1) != '-') {
                // Includes Windows-forbidden punctuation, path separators, whitespace and controls.
                if (bytes == LABEL_UTF8_BYTES) break;
                result.append('-');
                kept++;
                bytes++;
            }
        }
        while (!result.isEmpty() && result.charAt(result.length() - 1) == '-') result.setLength(result.length() - 1);
        String label = result.toString();
        if (label.isEmpty()) return fallback;
        if (label.matches("(?i)(CON|PRN|AUX|NUL|COM[1-9]|LPT[1-9])")) return "label-" + label;
        return label;
    }
}
