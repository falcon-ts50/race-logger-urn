package io.github.falconts50.racelogger.application;

import org.springframework.stereotype.Service;

/** Explicit user overrides for future recordings in this application instance. */
@Service
public final class RecordingLabelsService {
    public record Labels(String track, String car) {
        public Labels {
            track = validate(track);
            car = validate(car);
        }

        private static String validate(String value) {
            if (value == null) return "";
            if (value.length() > 128) throw new IllegalArgumentException("Recording labels must be at most 128 characters");
            for (int offset = 0; offset < value.length();) {
                int codePoint = value.codePointAt(offset);
                int type = Character.getType(codePoint);
                if (type == Character.CONTROL || type == Character.FORMAT || type == Character.SURROGATE
                        || type == Character.LINE_SEPARATOR || type == Character.PARAGRAPH_SEPARATOR
                        || type == Character.UNASSIGNED)
                    throw new IllegalArgumentException("Recording labels must contain printable text");
                offset += Character.charCount(codePoint);
            }
            return value.strip();
        }
    }

    private volatile Labels current = new Labels("", "");

    public Labels current() { return current; }
    public Labels update(Labels next) { current = next; return next; }
}
