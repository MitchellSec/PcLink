package dev.pclink.backend.command;

import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Bytes in transit from a PC to its owner's phone, keyed by command (screenshots, clipboard text). Memory only: never
 * written to the database or to disk; handed out once and dropped, or dropped after {@link #TTL}.
 */
class HandOffStore {
    public static final Duration TTL = Duration.ofMinutes(2);
    /** A few at a time at most; anything beyond is refused instead of growing the heap. */
    static final int MAX_ENTRIES = 16;
    private final int maxEntries;

    HandOffStore() {
        this(MAX_ENTRIES);
    }

    HandOffStore(int maxEntries) {
        this.maxEntries = maxEntries;
    }

    private record Entry(byte[] data, Instant storedAt) {
    }

    private final Map<UUID, Entry> items = new ConcurrentHashMap<>();

    /** @return false when the store is full. */
    boolean put(UUID commandId, byte[] data, Instant now) {
        purge(now);
        if (items.size() >= maxEntries && !items.containsKey(commandId)) {
            return false;
        }
        items.put(commandId, new Entry(data, now));
        return true;
    }

    /** Removes and returns the bytes, or null when there are none (never uploaded, already taken, or expired). */
    byte[] take(UUID commandId, Instant now) {
        Entry e = items.remove(commandId);
        return e == null || e.storedAt().plus(TTL).isBefore(now) ? null : e.data();
    }

    void purge(Instant now) {
        items.values().removeIf(e -> e.storedAt().plus(TTL).isBefore(now));
    }

    int size() {
        return items.size();
    }
}
