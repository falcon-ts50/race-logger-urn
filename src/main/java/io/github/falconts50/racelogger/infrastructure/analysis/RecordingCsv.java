package io.github.falconts50.racelogger.infrastructure.analysis;

import java.io.Closeable;
import java.io.IOException;
import java.io.InputStream;
import java.nio.channels.Channels;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;

/** The recorder emits unquoted ASCII columns. Cap a damaged row before allocating its text. */
final class RecordingCsv implements Closeable {
    static final int MAX_ROW_BYTES = 4096; // Largest supported row contains a base64-encoded 1,588-byte page.
    private final InputStream input;
    private final byte[] buffer = new byte[32 * 1024];
    private final byte[] row = new byte[MAX_ROW_BYTES];
    private int offset;
    private int limit;

    private long bytePosition;

    RecordingCsv(Path path) throws IOException {
        this(path, 0);
    }

    RecordingCsv(Path path, long start) throws IOException {
        var channel = Files.newByteChannel(path, StandardOpenOption.READ, LinkOption.NOFOLLOW_LINKS);
        try {
            channel.position(start);
            input = Channels.newInputStream(channel);
            bytePosition = start;
        } catch (IOException | RuntimeException e) {
            channel.close();
            throw e;
        }
    }

    long bytePosition() {
        return bytePosition;
    }

    String readLine() throws IOException {
        int size = 0;
        while (true) {
            if (offset == limit) {
                limit = input.read(buffer);
                offset = 0;
            }
            if (limit < 0) {
                if (size == 0) return null;
                break;
            }
            int end = offset;
            while (end < limit && buffer[end] != '\n') end++;
            int count = end - offset;
            if (count > row.length - size) throw new IOException("Recording CSV row exceeds the supported size.");
            System.arraycopy(buffer, offset, row, size, count);
            size += count;
            bytePosition += count;
            offset = end;
            if (offset < limit) {
                offset++;
                bytePosition++;
                break;
            }
        }
        if (size > 0 && row[size - 1] == '\r') size--;
        return new String(row, 0, size, StandardCharsets.US_ASCII);
    }

    @Override public void close() throws IOException {
        input.close();
    }
}
