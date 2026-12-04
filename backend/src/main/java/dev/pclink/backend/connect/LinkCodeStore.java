package dev.pclink.backend.connect;

import dev.pclink.backend.common.Tokens;
import dev.pclink.backend.pairing.PairingService;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Short-lived, single-use link codes for PCs that are already paired (PROTOCOL.md "Connect by code"). Kept in memory:
 * a personal server is a single instance, and the agent asks for a fresh code whenever it reconnects.
 */
@Component
public class LinkCodeStore {
    static final Duration TTL = Duration.ofMinutes(10);

    public record Entry(UUID deviceId, UUID ownerId, Instant expiresAt) {
        boolean expired(Instant now) {
            return !now.isBefore(expiresAt);
        }
    }

    public record Issued(String code, Instant expiresAt) {
    }

    private final Map<String, Entry> codes = new ConcurrentHashMap<>();
    private final Clock clock;

    public LinkCodeStore(Clock clock) {
        this.clock = clock;
    }

    /** Issues a new code for the device; earlier codes of the same device stop working. */
    public Issued issue(UUID deviceId, UUID ownerId) {
        Instant now = clock.instant();
        codes.values().removeIf(e -> e.deviceId().equals(deviceId) || e.expired(now));
        Instant expiresAt = now.plus(TTL);
        for (int attempt = 0; attempt < 10; attempt++) {
            String code = randomCode();
            if (codes.putIfAbsent(code, new Entry(deviceId, ownerId, expiresAt)) == null) {
                return new Issued(code, expiresAt);
            }
        }
        throw new IllegalStateException("Could not allocate a unique link code");
    }

    /** The entry for a normalized code, if any (expired entries included, so callers can say "expired"). */
    public Optional<Entry> peek(String code) {
        return code == null ? Optional.empty() : Optional.ofNullable(codes.get(code));
    }

    /** Removes the code atomically; empty when it was already used or never existed. */
    public Optional<Entry> consume(String code) {
        return code == null ? Optional.empty() : Optional.ofNullable(codes.remove(code));
    }

    /** Drops every code of a device (it was removed or re-paired). */
    public void revokeDevice(UUID deviceId) {
        codes.values().removeIf(e -> e.deviceId().equals(deviceId));
    }

    @Scheduled(fixedDelay = 60_000)
    void purgeExpired() {
        Instant now = clock.instant();
        codes.values().removeIf(e -> e.expired(now));
    }

    private static String randomCode() {
        StringBuilder sb = new StringBuilder(PairingService.CODE_LENGTH);
        for (int i = 0; i < PairingService.CODE_LENGTH; i++) {
            sb.append(PairingService.ALPHABET.charAt(Tokens.randomInt(PairingService.ALPHABET.length())));
        }
        return sb.toString();
    }
}
