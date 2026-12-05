package dev.pclink.backend.command;

import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.stereotype.Component;

/**
 * Screenshots in transit from a PC to its owner's phone (PROTOCOL.md: Screenshot image path). Memory only: never
 * written to the database or to disk; an image is handed out once and dropped, or dropped after {@link #TTL}.
 */
@Component
public class ScreenshotStore {
    public static final int MAX_BYTES = 4 * 1024 * 1024;
    public static final Duration TTL = Duration.ofMinutes(2);
    /** A few concurrent screenshots at most; anything beyond is refused instead of growing the heap. */
    static final int MAX_ENTRIES = 16;

    private record Entry(byte[] jpeg, Instant storedAt) {
    }

    private final Map<UUID, Entry> images = new ConcurrentHashMap<>();

    /** @return false when the store is full. */
    boolean put(UUID commandId, byte[] jpeg, Instant now) {
        purge(now);
        if (images.size() >= MAX_ENTRIES && !images.containsKey(commandId)) {
            return false;
        }
        images.put(commandId, new Entry(jpeg, now));
        return true;
    }

    /** Removes and returns the image, or null when there is none (never uploaded, already taken, or expired). */
    byte[] take(UUID commandId, Instant now) {
        Entry e = images.remove(commandId);
        return e == null || e.storedAt().plus(TTL).isBefore(now) ? null : e.jpeg();
    }

    void purge(Instant now) {
        images.values().removeIf(e -> e.storedAt().plus(TTL).isBefore(now));
    }

    int size() {
        return images.size();
    }
}
