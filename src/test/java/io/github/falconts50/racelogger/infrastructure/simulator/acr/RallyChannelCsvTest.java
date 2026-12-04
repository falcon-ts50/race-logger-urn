package io.github.falconts50.racelogger.infrastructure.simulator.acr;

import io.github.falconts50.racelogger.application.measurement.ProbeSnapshot;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.StringWriter;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Arrays;

import static org.assertj.core.api.Assertions.assertThat;

class RallyChannelCsvTest {
    @Test
    void onlySelectedPhysicsFieldsAreWrittenInFileOrderWithMissingAndGraphicsValuesBlank() throws IOException {
        var raw = ByteBuffer.allocate(800).order(ByteOrder.LITTLE_ENDIAN);
        for (int offset = 0; offset < 800; offset += Float.BYTES) raw.putFloat(offset, offset);
        raw.putFloat(32, Float.NaN);
        String[] row = encode("physics", raw.array(), true);
        assertThat(row).containsExactly("90", "93", "physics", "4294967295", "true",
                "28.0", "", "40.0", "44.0", "52.0", "208.0", "568.0", "576.0", "88.0", "92.0",
                "96.0", "100.0", "152.0", "156.0", "160.0", "164.0", "104.0", "108.0", "112.0", "116.0", "", "");
    }

    @Test
    void graphicsOriginIsValidAndUnstableOrEmptyPhysicsAreExplicitGaps() throws IOException {
        var raw = ByteBuffer.allocate(1588).order(ByteOrder.LITTLE_ENDIAN);
        raw.putFloat(264, -35.5f);
        String[] row = encode("graphics", raw.array(), true);
        assertThat(row).hasSize(27);
        assertThat(row[4]).isEqualTo("true");
        assertThat(Arrays.copyOfRange(row, 5, 25)).containsOnly("");
        assertThat(row[25]).isEqualTo("0.0");
        assertThat(row[26]).isEqualTo("-35.5");
        var empty = ByteBuffer.allocate(800).order(ByteOrder.LITTLE_ENDIAN).putInt(0, 17);
        for (String[] gap : new String[][] {encode("physics", empty.array(), true), encode("graphics", raw.array(), false)}) {
            assertThat(gap[4]).isEqualTo("false");
            assertThat(Arrays.copyOfRange(gap, 5, gap.length)).containsOnly("");
        }
    }

    private static String[] encode(String page, byte[] raw, boolean stable) throws IOException {
        var sink = new StringWriter();
        RallyChannelCsv.write(sink, 100, new ProbeSnapshot(page, 190, 193, -1, -1, stable, raw));
        return sink.toString().split(",", -1);
    }
}
