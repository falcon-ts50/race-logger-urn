package io.github.falconts50.racelogger.infrastructure.persistence;

import io.github.falconts50.racelogger.domain.SessionMetadata;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;

/** Local preference in the configured recording directory, separate from recordings and imported ZIPs. */
@Component
public final class NicknameStore {
    private final Path file;

    public NicknameStore(@Value("${race-logger.recording-directory}") String directory) {
        file = Path.of(directory).toAbsolutePath().normalize().resolve(".race-logger-nickname");
    }

    public String read() throws IOException {
        if (Files.notExists(file, LinkOption.NOFOLLOW_LINKS)) return "";
        if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)) throw new IOException("Invalid nickname file");
        try (var input = Files.newInputStream(file, LinkOption.NOFOLLOW_LINKS)) {
            int maxBytes = SessionMetadata.MAX_NICKNAME_LENGTH * 3;
            byte[] bytes = input.readNBytes(maxBytes + 1);
            if (bytes.length > maxBytes) throw new IOException("Oversized nickname file");
            return StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString();
        }
    }

    public void save(String previous, String nickname) throws IOException {
        // Never replace a foreign, corrupt or externally changed preference.
        if (!previous.equals(read())) throw new IOException("Nickname file changed");
        if (nickname.isEmpty()) {
            Files.deleteIfExists(file);
            return;
        }
        Files.createDirectories(file.getParent());
        var temporary = Files.createTempFile(file.getParent(), ".race-logger-nickname-", ".tmp");
        try {
            Files.writeString(temporary, nickname, StandardOpenOption.TRUNCATE_EXISTING, LinkOption.NOFOLLOW_LINKS);
            if (previous.isEmpty()) Files.move(temporary, file);
            else Files.move(temporary, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(temporary);
        }
    }
}
