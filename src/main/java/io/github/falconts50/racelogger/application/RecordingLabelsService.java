package io.github.falconts50.racelogger.application;

import io.github.falconts50.racelogger.domain.SessionMetadata;
import io.github.falconts50.racelogger.infrastructure.persistence.NicknameStore;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.io.UncheckedIOException;

/** Track and car overrides last for this instance. Only the chosen nickname persists. */
@Slf4j
@Service
public final class RecordingLabelsService {
    public record Labels(String track, String car, String nickname) {
        public Labels(String track, String car) {
            this(track, car, null);
        }

        public Labels {
            track = validate(track, 128);
            car = validate(car, 128);
            // Older clients omit the nickname. An explicit empty string clears it.
            if (nickname != null) nickname = validate(nickname, SessionMetadata.MAX_NICKNAME_LENGTH);
        }

        private static String validate(String value, int limit) {
            if (value == null) return "";
            if (value.length() > limit)
                throw new IllegalArgumentException("Recording labels must be at most " + limit + " characters");
            for (int offset = 0; offset < value.length();) {
                int codePoint = value.codePointAt(offset);
                int type = Character.getType(codePoint);
                if (type == Character.CONTROL || type == Character.FORMAT || type == Character.SURROGATE
                        || type == Character.LINE_SEPARATOR || type == Character.PARAGRAPH_SEPARATOR
                        || type == Character.UNASSIGNED)
                    throw new IllegalArgumentException("Recording labels must contain printable text");
                offset += Character.charCount(codePoint);
            }
            return value.codePoints().allMatch(Character::isSpaceChar) ? "" : value.strip();
        }
    }

    private final NicknameStore nicknames;
    private volatile Labels current = new Labels("", "", "");

    public RecordingLabelsService() { nicknames = null; }

    @Autowired
    public RecordingLabelsService(NicknameStore nicknames) {
        this.nicknames = nicknames;
        try {
            current = new Labels("", "", nicknames.read());
        } catch (IOException | IllegalArgumentException failure) {
            log.warn("Cannot load driver nickname. Starting without one.", failure);
        }
    }

    public Labels current() { return current; }

    public synchronized Labels update(Labels next) {
        var previous = current;
        if (next.nickname() == null) next = new Labels(next.track(), next.car(), previous.nickname());
        if (nicknames != null && !previous.nickname().equals(next.nickname())) {
            try {
                nicknames.save(previous.nickname(), next.nickname());
            } catch (IOException failure) {
                throw new UncheckedIOException("Cannot save driver nickname", failure);
            }
        }
        current = next;
        return next;
    }
}
