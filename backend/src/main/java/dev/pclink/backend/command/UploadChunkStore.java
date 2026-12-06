package dev.pclink.backend.command;

import java.nio.charset.StandardCharsets;
import java.util.UUID;
import org.springframework.stereotype.Component;

/**
 * Chunks a phone handed over before creating the FILE_WRITE command that carries them (PROTOCOL.md: Files, 0.9.5).
 * Keyed by user, PC and the phone's chunk id together, so only that user and PC can ever claim a chunk.
 */
@Component
public class UploadChunkStore extends HandOffStore {
    public UploadChunkStore() {
        super(4);
    }

    static UUID key(UUID userId, UUID deviceId, UUID chunkId) {
        return UUID.nameUUIDFromBytes((userId + "/" + deviceId + "/" + chunkId).getBytes(StandardCharsets.UTF_8));
    }
}
