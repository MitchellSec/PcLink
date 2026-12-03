package dev.pclink.backend.ws;

import dev.pclink.backend.auth.AuthPrincipal;
import dev.pclink.backend.common.RateLimiter;
import dev.pclink.backend.common.Tokens;
import dev.pclink.backend.config.PcLinkProperties;
import java.time.Clock;
import java.time.Instant;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

/** Single-use, 30-second WebSocket tickets so bearer tokens never appear in a URL. */
@Service
public class WsTicketService {
    public record Ticket(String ticket, Instant expiresAt) {
    }

    private record Entry(AuthPrincipal principal, Instant expiresAt) {
    }

    private final Map<String, Entry> tickets = new ConcurrentHashMap<>();
    private final PcLinkProperties properties;
    private final RateLimiter rateLimiter;
    private final Clock clock;

    public WsTicketService(PcLinkProperties properties, RateLimiter rateLimiter, Clock clock) {
        this.properties = properties;
        this.rateLimiter = rateLimiter;
        this.clock = clock;
    }

    public Ticket issue(AuthPrincipal principal) {
        rateLimiter.consume("ws-ticket", principal.id().toString());
        String ticket = Tokens.newToken();
        Instant expires = clock.instant().plus(properties.getWs().getTicketTtl());
        tickets.put(Tokens.sha256Hex(ticket), new Entry(principal, expires));
        return new Ticket(ticket, expires);
    }

    /** @return the principal, or null when the ticket is unknown, used or expired. */
    public AuthPrincipal consume(String ticket) {
        if (ticket == null || ticket.isBlank() || ticket.length() > 128) {
            return null;
        }
        Entry e = tickets.remove(Tokens.sha256Hex(ticket));
        if (e == null || !clock.instant().isBefore(e.expiresAt())) {
            return null;
        }
        return e.principal();
    }

    @Scheduled(fixedDelay = 60_000)
    public void evictExpired() {
        Instant now = clock.instant();
        tickets.values().removeIf(e -> !now.isBefore(e.expiresAt()));
    }
}
