package dev.pclink.backend.command;

import org.springframework.stereotype.Component;

/**
 * File chunks in transit (PROTOCOL.md: Files, 0.9.5), keyed by command: a FILE_READ chunk from the PC to the phone, or
 * a FILE_WRITE chunk from the phone to the PC. Memory only, like every hand-off.
 */
@Component
public class FileChunkStore extends HandOffStore {
    public static final int MAX_BYTES = 4 * 1024 * 1024;

    public FileChunkStore() {
        // Transfers go one chunk at a time; a few entries keep the heap bounded (4 × 4 MiB).
        super(4);
    }
}
