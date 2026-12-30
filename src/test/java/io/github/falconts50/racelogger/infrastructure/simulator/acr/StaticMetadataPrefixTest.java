package io.github.falconts50.racelogger.infrastructure.simulator.acr;

import io.github.falconts50.racelogger.domain.SessionMetadata;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.lang.foreign.MemorySegment;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;

import static io.github.falconts50.racelogger.domain.SessionMetadata.Origin.SIMULATOR;
import static io.github.falconts50.racelogger.domain.SessionMetadata.Origin.UNKNOWN;
import static org.assertj.core.api.Assertions.assertThat;

class StaticMetadataPrefixTest {
    @Test
    void readsOnlyLiveTerminatedGraphicsTyreName() {
        byte[] bytes = new byte[242];
        var page = MemorySegment.ofArray(bytes);
        putWide(bytes, 176, "Шины 01");
        assertThat(StaticMetadataPrefix.tyreName(page)).isEmpty();
        ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).putInt(4, 2);
        assertThat(StaticMetadataPrefix.tyreName(page)).isEqualTo("Шины 01");
        assertThat(StaticMetadataPrefix.tyreName(page.asSlice(0, 241))).isEmpty();
        Arrays.fill(bytes, 176, 242, (byte) 65);
        assertThat(StaticMetadataPrefix.tyreName(page)).isEmpty();
    }

    @Test
    void readsTheDocumentedWindowsPrefixIncludingUnicodeNames() {
        byte[] data = prefix("Col de la Déroute", "Škoda 130 RS 🏁");

        assertThat(StaticMetadataPrefix.read(MemorySegment.ofArray(data)))
                .isEqualTo(SessionMetadata.fromSimulator("Col de la Déroute", "Škoda 130 RS 🏁"));
    }

    @Test
    void readsOnlyTheNicknameAndNeverFallsBackToPersonalNames() {
        byte[] data = Arrays.copyOf(prefix("Stage", "Car"), 398);
        putWide(data, 200, "Private first name");
        putWide(data, 266, "Private family name");
        var page = MemorySegment.ofArray(data).asReadOnly();
        var labels = SessionMetadata.fromSimulator("Stage", "Car");
        assertThat(StaticMetadataPrefix.read(page)).isEqualTo(labels);

        putWide(data, 332, "Пилот 🏁");
        var observed = StaticMetadataPrefix.read(page);
        assertThat(observed).isEqualTo(labels.withNickname("Пилот 🏁"));
        assertThat(observed.withSimulatorSteering(new SessionMetadata.SteeringSettings(900, true))
                .withTyres("Gravel", "", "").nickname()).isEqualTo("Пилот 🏁");
        byte[] changed = data.clone();
        changed[200] ^= 1;
        changed[266] ^= 1;
        assertThat(StaticMetadataPrefix.parse(data, changed)).isEqualTo(observed);

        putWide(data, 332, "");
        assertThat(StaticMetadataPrefix.read(page)).isEqualTo(labels);
    }

    @Test
    void truncatedOrChangingNicknameDoesNotDiscardTheStablePrefix() {
        byte[] data = Arrays.copyOf(prefix("Stage", "Car"), 398);
        putWide(data, 332, "r".repeat(32));
        var page = MemorySegment.ofArray(data);
        var labels = SessionMetadata.fromSimulator("Stage", "Car");
        assertThat(StaticMetadataPrefix.read(page).nickname()).isEqualTo("r".repeat(32));
        for (int length : new int[]{200, 332, 397}) {
            assertThat(StaticMetadataPrefix.read(page.asSlice(0, length))).isEqualTo(labels);
            assertThat(StaticMetadataPrefix.parse(data, Arrays.copyOf(data, length))).isEqualTo(labels);
        }
        byte[] changed = data.clone();
        changed[332] ^= 1;
        assertThat(StaticMetadataPrefix.parse(data, changed)).isEqualTo(labels);
        changed[68] ^= 1;
        assertThat(StaticMetadataPrefix.parse(data, changed)).isEqualTo(SessionMetadata.unknown());
    }

    @Test
    void ignoresUnterminatedMalformedAndControlFilledNicknames() {
        byte[] data = Arrays.copyOf(prefix("Stage", "Car"), 398);
        var page = MemorySegment.ofArray(data);
        var labels = SessionMetadata.fromSimulator("Stage", "Car");
        putWide(data, 332, "line\nbreak");
        assertThat(StaticMetadataPrefix.read(page)).isEqualTo(labels);
        Arrays.fill(data, 332, 398, (byte) 0);
        data[333] = (byte) 0xd8;
        assertThat(StaticMetadataPrefix.read(page)).isEqualTo(labels);
        Arrays.fill(data, 332, 398, (byte) 65);
        assertThat(StaticMetadataPrefix.read(page)).isEqualTo(labels);
    }

    @Test
    void allowsUnpopulatedVersionAndCountFieldsWithoutInventingNames() {
        byte[] data = prefix("", "Lancia 037");
        Arrays.fill(data, 0, 68, (byte) 0);

        assertThat(StaticMetadataPrefix.parse(data, data.clone()))
                .isEqualTo(new SessionMetadata("", "Lancia 037", UNKNOWN, SIMULATOR));
        assertThat(StaticMetadataPrefix.parse(new byte[200], new byte[200]))
                .isEqualTo(SessionMetadata.unknown());
    }

    @Test
    void acceptsAllThirtyTwoNameCharactersWhenFollowedByANul() {
        byte[] data = prefix("a".repeat(32), "b".repeat(32));

        assertThat(StaticMetadataPrefix.parse(data, data.clone()))
                .isEqualTo(SessionMetadata.fromSimulator("a".repeat(32), "b".repeat(32)));
    }

    @Test
    void rejectsAnUnterminatedFieldWithoutLosingTheOtherLabel() {
        byte[] data = prefix("Valid stage", "Valid car");
        byte[] unterminated = "a".repeat(33).getBytes(StandardCharsets.UTF_16LE);
        System.arraycopy(unterminated, 0, data, 68, unterminated.length);

        assertThat(StaticMetadataPrefix.parse(data, data.clone()))
                .isEqualTo(new SessionMetadata("Valid stage", "", SIMULATOR, UNKNOWN));
    }

    @Test
    void rejectsMalformedUtf16InsteadOfReplacingItWithAReplacementCharacter() {
        byte[] data = prefix("Valid stage", "");
        data[68] = 0;
        data[69] = (byte) 0xd8; // A high surrogate without a low surrogate before NUL.

        assertThat(StaticMetadataPrefix.parse(data, data.clone()))
                .isEqualTo(new SessionMetadata("Valid stage", "", SIMULATOR, UNKNOWN));
    }

    @Test
    void rejectsControlCharactersInNames() {
        byte[] data = prefix("line\nbreak", "valid-car");

        assertThat(StaticMetadataPrefix.parse(data, data.clone()))
                .isEqualTo(new SessionMetadata("", "valid-car", UNKNOWN, SIMULATOR));
    }

    @ParameterizedTest
    @ValueSource(ints = {0, 30, 60, 64, 68, 134, 199})
    void rejectsAnyChangeWithinTheTwoBoundedSnapshots(int changedOffset) {
        byte[] before = prefix("Stage", "Car");
        byte[] after = before.clone();
        after[changedOffset] ^= 1;

        assertThat(StaticMetadataPrefix.parse(before, after)).isEqualTo(SessionMetadata.unknown());
    }

    @Test
    void neverReadsBeyondThePrefixOrAcceptsTruncatedSnapshots() {
        byte[] data = prefix("Stage", "Car");

        assertThat(StaticMetadataPrefix.parse(Arrays.copyOf(data, 199), data)).isEqualTo(SessionMetadata.unknown());
        assertThat(StaticMetadataPrefix.parse(data, Arrays.copyOf(data, 199))).isEqualTo(SessionMetadata.unknown());
        assertThat(StaticMetadataPrefix.parse(null, data)).isEqualTo(SessionMetadata.unknown());
        assertThat(StaticMetadataPrefix.read(MemorySegment.ofArray(new byte[199])))
                .isEqualTo(SessionMetadata.unknown());

        byte[] first = Arrays.copyOf(data, 204);
        byte[] second = first.clone();
        second[200] = 99;
        assertThat(StaticMetadataPrefix.parse(first, second)).isEqualTo(SessionMetadata.fromSimulator("Stage", "Car"));
    }

    @Test
    void rejectsMalformedOrImplausibleHeaderStrings() {
        byte[] data = prefix("Stage", "Car");
        Arrays.fill(data, 0, 30, (byte) 'a'); // No terminating wide NUL in smVersion.
        assertThat(StaticMetadataPrefix.parse(data, data.clone())).isEqualTo(SessionMetadata.unknown());

        data = prefix("Stage", "Car");
        putWide(data, 30, "1.0\n");
        assertThat(StaticMetadataPrefix.parse(data, data.clone())).isEqualTo(SessionMetadata.unknown());
    }

    @ParameterizedTest
    @ValueSource(ints = {-1, 10_001, Integer.MAX_VALUE})
    void rejectsImplausibleHeaderCounts(int count) {
        for (int offset : new int[]{60, 64}) {
            byte[] data = prefix("Stage", "Car");
            ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN).putInt(offset, count);

            assertThat(StaticMetadataPrefix.parse(data, data.clone())).isEqualTo(SessionMetadata.unknown());
        }
    }

    @Test
    void eachReadUsesCurrentLabelsWithoutReusingThePreviousSession() {
        byte[] data = prefix("First stage", "First car");
        MemorySegment memory = MemorySegment.ofArray(data);
        assertThat(StaticMetadataPrefix.read(memory)).isEqualTo(SessionMetadata.fromSimulator("First stage", "First car"));

        byte[] next = prefix("Next stage", "Next car");
        System.arraycopy(next, 0, data, 0, data.length);
        assertThat(StaticMetadataPrefix.read(memory)).isEqualTo(SessionMetadata.fromSimulator("Next stage", "Next car"));
    }

    private static byte[] prefix(String track, String car) {
        byte[] data = new byte[200];
        putWide(data, 0, "1.7");
        putWide(data, 30, "0.3.1");
        ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN).putInt(60, 1).putInt(64, 1);
        putWide(data, 68, car);
        putWide(data, 134, track);
        return data;
    }

    private static void putWide(byte[] data, int offset, String value) {
        byte[] encoded = (value + "\0").getBytes(StandardCharsets.UTF_16LE);
        System.arraycopy(encoded, 0, data, offset, encoded.length);
    }
}
