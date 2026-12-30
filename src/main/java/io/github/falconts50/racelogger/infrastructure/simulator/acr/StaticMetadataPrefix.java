package io.github.falconts50.racelogger.infrastructure.simulator.acr;

import io.github.falconts50.racelogger.domain.SessionMetadata;

import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.lang.invoke.VarHandle;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;

/**
 * Candidate AC static prefix, not a validated Rally-version ABI.
 * Field order: https://labs.assettocorsa.jp/documents/reference/shared_memory
 * Microsoft C++ uses 2-byte UTF-16LE wchar_t and 4-byte int; these fields need no intervening padding.
 * Type widths: https://learn.microsoft.com/en-us/cpp/cpp/data-type-ranges
 */
final class StaticMetadataPrefix {
    static final int SIZE = 200;
    private static final int VERSION_CHARACTERS = 15;
    private static final int NAME_CHARACTERS = 33;
    private static final int CAR_OFFSET = 68;
    private static final int TRACK_OFFSET = 134;
    // Candidate playerNick[33] follows two private WCHAR[33] fields. Skip both entirely.
    // AC-compatible Rally field order: https://github.com/nobonobo/ac-telemetry/blob/main/static.go
    private static final int NICKNAME_OFFSET = 332;
    static final int SIZE_WITH_NICKNAME = NICKNAME_OFFSET + 2 * NAME_CHARACTERS;
    // Conservative corruption filter, not an asserted simulator limit.
    private static final int MAX_PLAUSIBLE_HEADER_COUNT = 10_000;

    static SessionMetadata read(MemorySegment memory) {
        if (memory.byteSize() < SIZE) return SessionMetadata.unknown();
        byte[] before = snapshot(memory);
        VarHandle.fullFence();
        return parse(before, snapshot(memory));
    }

    private static byte[] snapshot(MemorySegment memory) {
        if (memory.byteSize() < SIZE_WITH_NICKNAME) return memory.asSlice(0, SIZE).toArray(ValueLayout.JAVA_BYTE);
        byte[] bytes = new byte[SIZE_WITH_NICKNAME];
        var target = MemorySegment.ofArray(bytes);
        MemorySegment.copy(memory, 0, target, 0, SIZE);
        MemorySegment.copy(memory, NICKNAME_OFFSET, target, NICKNAME_OFFSET, SIZE_WITH_NICKNAME - NICKNAME_OFFSET);
        return bytes;
    }

    static SessionMetadata parse(byte[] before, byte[] after) {
        if (before == null || after == null || before.length < SIZE || after.length < SIZE
                || !Arrays.equals(before, 0, SIZE, after, 0, SIZE)) return SessionMetadata.unknown();

        String sharedMemoryVersion = wideString(before, 0, VERSION_CHARACTERS);
        String gameVersion = wideString(before, 30, VERSION_CHARACTERS);
        var buffer = ByteBuffer.wrap(before).order(ByteOrder.LITTLE_ENDIAN);
        int sessionCount = buffer.getInt(60);
        int carCount = buffer.getInt(64);
        if (!plausibleVersion(sharedMemoryVersion) || !plausibleVersion(gameVersion)
                || sessionCount < 0 || sessionCount > MAX_PLAUSIBLE_HEADER_COUNT
                || carCount < 0 || carCount > MAX_PLAUSIBLE_HEADER_COUNT) return SessionMetadata.unknown();

        var labels = SessionMetadata.fromSimulator(wideString(before, TRACK_OFFSET, NAME_CHARACTERS),
                wideString(before, CAR_OFFSET, NAME_CHARACTERS));
        if (before.length < SIZE_WITH_NICKNAME || after.length < SIZE_WITH_NICKNAME
                || !Arrays.equals(before, NICKNAME_OFFSET, SIZE_WITH_NICKNAME, after, NICKNAME_OFFSET, SIZE_WITH_NICKNAME))
            return labels;
        return labels.withNickname(wideString(before, NICKNAME_OFFSET, NAME_CHARACTERS));
    }

    private static boolean plausibleVersion(String version) {
        // Rally may leave version fields empty. A present value must still be bounded printable ASCII;
        // no version string is a reliable compatibility guarantee for this candidate layout.
        return version != null && version.codePoints().allMatch(c -> c >= 0x20 && c <= 0x7e);
    }

    // AC graphics prefix: 12 bytes of header, four WCHAR[15], eleven 32-bit fields.
    // Candidate for Rally (see AC layout above and github.com/nobonobo/ac-telemetry).
    private static final int TYRE_OFFSET = 176;
    static final int GRAPHICS_SIZE = TYRE_OFFSET + 2 * NAME_CHARACTERS;

    static String tyreName(MemorySegment graphics) {
        if (graphics.byteSize() < GRAPHICS_SIZE) return "";
        var layout = ValueLayout.JAVA_INT_UNALIGNED.withOrder(ByteOrder.LITTLE_ENDIAN);
        int packet = graphics.get(layout, 0);
        if (graphics.get(layout, 4) != 2) return "";
        var field = graphics.asSlice(TYRE_OFFSET, 2 * NAME_CHARACTERS);
        byte[] bytes = field.toArray(ValueLayout.JAVA_BYTE);
        VarHandle.fullFence();
        if (!Arrays.equals(bytes, field.toArray(ValueLayout.JAVA_BYTE))
                || graphics.get(layout, 4) != 2 || graphics.get(layout, 0) != packet) return "";
        String value = wideString(bytes, 0, NAME_CHARACTERS);
        return value == null ? "" : value;
    }

    private static String wideString(byte[] data, int offset, int characters) {
        int end = offset;
        while (end < offset + characters * 2) {
            if (data[end] == 0 && data[end + 1] == 0) {
                try {
                    return StandardCharsets.UTF_16LE.newDecoder()
                            .onMalformedInput(CodingErrorAction.REPORT)
                            .onUnmappableCharacter(CodingErrorAction.REPORT)
                            .decode(ByteBuffer.wrap(data, offset, end - offset)).toString();
                } catch (CharacterCodingException ignored) {
                    return null;
                }
            }
            end += 2;
        }
        return null;
    }
}
