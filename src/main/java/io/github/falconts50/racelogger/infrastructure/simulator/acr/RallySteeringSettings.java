package io.github.falconts50.racelogger.infrastructure.simulator.acr;

import io.github.falconts50.racelogger.domain.SessionMetadata.SteeringSettings;
import lombok.extern.slf4j.Slf4j;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.Arrays;
import java.util.Objects;

import static java.nio.file.LinkOption.NOFOLLOW_LINKS;

/**
 * Optional AC Rally profile snapshot. Candidate GVAS envelope and DISettings wire layout
 * documented in docs/STEERING.md. Read only the prefix containing GameOptions, without processing
 * race results or career history. No profile bytes enter a recording.
 */
@Slf4j
final class RallySteeringSettings {
    private static final byte[] PLAYER_DATA = "PlayerSaveGameData\0".getBytes(StandardCharsets.US_ASCII);
    private static final int PREFIX_BYTES = 16 * 1024;
    private static final int OPTIONS_BYTES = 4096;
    private static final int CONTROLLER_BYTES = 30 * Integer.BYTES;

    private RallySteeringSettings() {}

    static SteeringSettings current() {
        try {
            String local = System.getenv("LOCALAPPDATA");
            if (local == null || local.isBlank()) return null;
            Path root = Path.of(local);
            if (!root.isAbsolute()) return null;
            return read(root.resolve("acr/Saved/SaveGames/PlayerDataSaveSlot.sav"));
        } catch (IOException | RuntimeException unavailable) {
            // Profile access must never prevent recording, even during an autosave.
            log.debug("Optional Rally steering settings unavailable ({})", unavailable.getClass().getSimpleName());
            return null;
        }
    }

    static SteeringSettings read(Path path) throws IOException {
        var before = Files.readAttributes(path, BasicFileAttributes.class, NOFOLLOW_LINKS);
        if (!before.isRegularFile()) return null;
        byte[] prefix;
        try (var in = Files.newInputStream(path, NOFOLLOW_LINKS)) {
            prefix = in.readNBytes(PREFIX_BYTES);
        }
        var after = Files.readAttributes(path, BasicFileAttributes.class, NOFOLLOW_LINKS);
        if (before.size() != after.size() || !Objects.equals(before.fileKey(), after.fileKey())
                || !before.lastModifiedTime().equals(after.lastModifiedTime())
                || prefix.length != Math.min(PREFIX_BYTES, after.size())) return null;
        return decode(prefix, after.size());
    }

    static SteeringSettings decode(byte[] prefix, long length) {
        var data = ByteBuffer.wrap(prefix).order(ByteOrder.LITTLE_ENDIAN);
        if (prefix.length < 4 || data.getInt(0) != 0x53415647) return null; // GVAS
        int start = -1;
        for (int i = 4; i + PLAYER_DATA.length + 8 <= prefix.length; i++) {
            if (data.getInt(i) != PLAYER_DATA.length) continue;
            int sizeAt = i + 4 + PLAYER_DATA.length;
            if (Arrays.equals(prefix, i + 4, sizeAt, PLAYER_DATA, 0, PLAYER_DATA.length)
                    && data.getInt(sizeAt) > 0 && data.getInt(sizeAt) == length - sizeAt - 4) {
                if (start >= 0) return null;
                start = sizeAt + 4;
            }
        }
        if (start < 0) return null;
        // Variable-length options precede the co-driver voice and timing identifiers.
        // Look only for a complete pair of FStrings, a flag and a unique controller layout.
        int end = (int) Math.min(length, start + OPTIONS_BYTES);
        if (end > prefix.length) return null;
        SteeringSettings found = null;
        for (int i = start; i + 4 + CONTROLLER_BYTES <= end; i++) {
            int second = skipIdentifier(data, i, end);
            if (second < 0) continue;
            int flag = skipIdentifier(data, second, end);
            if (flag < 0 || flag + 4 + CONTROLLER_BYTES > end || !isFlag(data.getInt(flag))) continue;
            var settings = controller(data, flag + 4);
            if (settings == null) continue;
            if (found != null) return null;
            found = settings;
        }
        return found;
    }

    private static int skipIdentifier(ByteBuffer data, int offset, int end) {
        if (offset + 4 > end) return -1;
        int count = data.getInt(offset);
        if (count < -256 || count > 256 || Math.abs(count) < 2) return -1;
        int unit = count < 0 ? 2 : 1;
        int last = offset + 4 + Math.abs(count) * unit;
        if (last > end) return -1;
        for (int i = offset + 4; i < last; i += unit) {
            int c = unit == 1 ? Byte.toUnsignedInt(data.get(i)) : data.getChar(i);
            if (i == last - unit ? c != 0 : c < 32 || c == 127) return -1;
        }
        return last;
    }

    private static boolean isFlag(int word) {
        return word == 0 || word == 1;
    }

    private static SteeringSettings controller(ByteBuffer data, int offset) {
        float half = data.getFloat(offset);
        if (!(half >= 40 && half <= 2000) || half * 2 != Math.round(half * 2)) return null;
        // UE serializes these booleans as 32-bit words. Other fields are finite control/FFB floats.
        for (int word = 1; word < CONTROLLER_BYTES / 4; word++) {
            int at = offset + word * 4;
            switch (word) {
                case 2, 3, 7, 12, 16, 21 -> { if (!isFlag(data.getInt(at))) return null; }
                default -> { if (!Float.isFinite(data.getFloat(at))) return null; }
            }
        }
        return new SteeringSettings(Math.round(2 * half), data.getInt(offset + 8) == 1);
    }
}
