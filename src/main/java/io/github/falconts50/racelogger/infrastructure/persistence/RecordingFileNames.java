package io.github.falconts50.racelogger.infrastructure.persistence;

import io.github.falconts50.racelogger.domain.SessionMetadata;
import java.nio.charset.StandardCharsets;
import java.text.Normalizer;
import java.time.LocalDate;
import java.util.Locale;

final class RecordingFileNames {
    private static final int LABEL_CODE_POINTS = 48;
    private static final int LABEL_UTF8_BYTES = 96;
    private static final int MAX_FILE_UTF8_BYTES = 254;
    private static final String DIAGNOSTICS_SUFFIX = "-diagnostics.json";

    static String reservation(LocalDate date, int sequence) {
        return date + "_" + String.format(Locale.ROOT, "%03d", sequence) + ".json";
    }

    static String csv(LocalDate date, int sequence, SessionMetadata metadata) {
        String key = reservation(date, sequence);
        String prefix = key.substring(0, key.length() - 5);
        String nickname = driverLabel(metadata.nickname());
        if (!nickname.isEmpty()) prefix += "_" + nickname;
        // Reserve both separators and the longest sidecar suffix. Unnamed runs retain the original 96-byte limits.
        int available = MAX_FILE_UTF8_BYTES - prefix.getBytes(StandardCharsets.UTF_8).length - 2 - DIAGNOSTICS_SUFFIX.length();
        int labelBytes = Math.min(LABEL_UTF8_BYTES, available / 2);
        return prefix + "_" + label(metadata.track(), "unknown-track", labelBytes)
                + "_" + label(metadata.car(), "unknown-car", labelBytes) + ".csv";
    }

    static String diagnostics(String csv) { return csv.substring(0, csv.length() - 4) + DIAGNOSTICS_SUFFIX; }

    private static String driverLabel(String name) {
        int split = name.lastIndexOf(' ');
        if (name.length() <= SessionMetadata.MAX_NICKNAME_LENGTH || split < 0)
            return label(name, "", LABEL_UTF8_BYTES);
        // A long first name must not take all the filename space from the surname.
        String last = label(name.substring(split + 1), "", LABEL_UTF8_BYTES / 2);
        String first = label(name.substring(0, split), "", LABEL_UTF8_BYTES - 1 - last.getBytes(StandardCharsets.UTF_8).length);
        if (first.isEmpty()) return last;
        return last.isEmpty() ? first : first + "-" + last;
    }

    private static String label(String value, String fallback, int byteLimit) {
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
                if (bytes + encoded > byteLimit) break;
                result.appendCodePoint(point);
                kept++;
                bytes += encoded;
            } else if (!result.isEmpty() && result.charAt(result.length() - 1) != '-') {
                // Includes Windows-forbidden punctuation, path separators, whitespace and controls.
                if (bytes == byteLimit) break;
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
