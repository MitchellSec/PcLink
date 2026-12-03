package dev.pclink.backend.common;

import dev.pclink.backend.config.PcLinkProperties;
import java.time.Clock;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * In-memory token-bucket rate limiter (single instance). Each named limit has a capacity and a full refill
 * period; tokens refill continuously. Keys are e.g. client IP, user id or normalized e-mail.
 */
@Component
public class RateLimiter {
    public record Limit(int capacity, Duration period) {
    }

    private static final class Bucket {
        double tokens;
        long lastRefillNanos;
        long lastAccessMillis;
    }

    private final Map<String, Bucket> buckets = new ConcurrentHashMap<>();
    private final PcLinkProperties properties;
    private final Clock clock;

    public RateLimiter(PcLinkProperties properties, Clock clock) {
        this.properties = properties;
        this.clock = clock;
    }

    /** Consumes one token or throws 429 RATE_LIMITED with Retry-After. */
    public void consume(String limitName, String key) {
        long retry = tryConsume(limitName, key);
        if (retry > 0) {
            throw ApiException.rateLimited(retry);
        }
    }

    /** @return 0 when allowed, otherwise the number of seconds to wait. */
    public long tryConsume(String limitName, String key) {
        Limit limit = limitFor(limitName);
        String bucketKey = limitName + '|' + (key == null ? "-" : key);
        long now = System.nanoTime();
        Bucket bucket = buckets.computeIfAbsent(bucketKey, k -> {
            Bucket b = new Bucket();
            b.tokens = limit.capacity();
            b.lastRefillNanos = now;
            return b;
        });
        synchronized (bucket) {
            double ratePerNano = limit.capacity() / (double) limit.period().toNanos();
            bucket.tokens = Math.min(limit.capacity(), bucket.tokens + (now - bucket.lastRefillNanos) * ratePerNano);
            bucket.lastRefillNanos = now;
            bucket.lastAccessMillis = clock.millis();
            if (bucket.tokens >= 1.0) {
                bucket.tokens -= 1.0;
                return 0;
            }
            double missing = 1.0 - bucket.tokens;
            return Math.max(1, (long) Math.ceil(missing / ratePerNano / 1_000_000_000d));
        }
    }

    Limit limitFor(String name) {
        PcLinkProperties.RateLimit configured = properties.getRateLimits().get(name);
        if (configured != null) {
            return new Limit(configured.getCapacity(), configured.getPeriod());
        }
        return new Limit(60, Duration.ofMinutes(1));
    }

    /** Clears all buckets (used by tests and by an operator restart). */
    public void reset() {
        buckets.clear();
    }

    @Scheduled(fixedDelay = 600_000)
    public void evictIdle() {
        long cutoff = clock.millis() - Duration.ofHours(2).toMillis();
        buckets.entrySet().removeIf(e -> e.getValue().lastAccessMillis < cutoff);
    }
}
