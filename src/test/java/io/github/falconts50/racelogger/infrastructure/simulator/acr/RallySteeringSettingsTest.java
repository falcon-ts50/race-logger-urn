package io.github.falconts50.racelogger.infrastructure.simulator.acr;

import io.github.falconts50.racelogger.domain.SessionMetadata.SteeringSettings;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;

import static org.assertj.core.api.Assertions.assertThat;

class RallySteeringSettingsTest {
    @TempDir Path directory;

    @Test
    void takesOneBoundedReadAndUsesTheCurrentProfilesHalfRange() throws Exception {
        Path path = directory.resolve("PlayerDataSaveSlot.sav");
        var save = profile(540, 1, false);
        Files.write(path, save);
        assertThat(RallySteeringSettings.read(path)).isEqualTo(new SteeringSettings(1080, true));
        assertThat(Files.readAllBytes(path)).isEqualTo(save);
        Files.write(path, profile(450, 0, true));
        assertThat(RallySteeringSettings.read(path)).isEqualTo(new SteeringSettings(900, false));
        assertThat(RallySteeringSettings.read(directory)).isNull();
    }

    @Test
    void rejectsTruncatedConflictingAndUnrelatedData() {
        var bytes = profile(270, 1, false);
        for (int length : new int[]{0, 3, 5, 90, 165, 256, bytes.length - 1}) {
            assertThat(RallySteeringSettings.decode(Arrays.copyOf(bytes, length), length)).isNull();
        }
        assertThat(RallySteeringSettings.decode(bytes, bytes.length + 1)).isNull();
        assertThat(RallySteeringSettings.decode(bytes, bytes.length)).isEqualTo(new SteeringSettings(540, true));
        System.arraycopy(bytes, 144, bytes, 500, 300);
        assertThat(RallySteeringSettings.decode(bytes, bytes.length)).isNull();
        bytes = profile(270, 0, false);
        bytes[0] = 0;
        assertThat(RallySteeringSettings.decode(bytes, bytes.length)).isNull();
        bytes = profile(270, 0, false);
        bytes[155] = 0; // A broken identifier followed by plausible steering and FFB values.
        assertThat(RallySteeringSettings.decode(bytes, bytes.length)).isNull();
    }

    @Test
    void rejectsUnknownControllerLayoutsAndBadValues() {
        for (float half : new float[]{0, -180, Float.NaN, Float.POSITIVE_INFINITY, 450.25f, 4500}) {
            var bytes = profile(half, 0, false);
            assertThat(RallySteeringSettings.decode(bytes, bytes.length)).isNull();
        }
        var invalidFlag = profile(540, 2, false);
        assertThat(RallySteeringSettings.decode(invalidFlag, invalidFlag.length)).isNull();
    }

    private static byte[] profile(float half, int flag, boolean wide) {
        var out = ByteBuffer.allocate(28_000).order(ByteOrder.LITTLE_ENDIAN);
        out.put("GVAS".getBytes(StandardCharsets.US_ASCII)).position(68);
        text(out, "PlayerSaveGameData", false);
        out.putInt(out.remaining() - 4);
        text(out, "en", false);
        out.putFloat(360).position(144); // A plausible number alone is not a steering setting.
        text(out, wide ? "Навигатор" : "CoDriver", wide);
        text(out, "Normal", false);
        out.putInt(1).putFloat(half).putFloat(1).putInt(flag);
        return out.array();
    }

    private static void text(ByteBuffer out, String text, boolean wide) {
        out.putInt((wide ? -1 : 1) * (text.length() + 1));
        out.put((text + '\0').getBytes(wide ? StandardCharsets.UTF_16LE : StandardCharsets.US_ASCII));
    }
}
