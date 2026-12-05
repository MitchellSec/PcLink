package dev.pclink.backend.connect;

import dev.pclink.backend.auth.AuthPrincipal;
import dev.pclink.backend.auth.UserSessionRepository;
import dev.pclink.backend.ws.WsRegistry;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Lets a PC show which of its owner's phones are signed in (PROTOCOL.md: {@code GET /agent/owner-sessions}).
 * Device token only ({@code /api/v1/agent/**} requires ROLE_DEVICE); scoped to the device's owner. Returns no ids,
 * IP addresses or tokens: only what the PC Link page displays.
 */
@RestController
public class OwnerSessionsController {
    public record OwnerSession(String deviceName, String platform, Instant signedInAt, Instant lastActiveAt,
                               boolean online, boolean watching) {
    }

    public record OwnerSessionsResponse(List<OwnerSession> sessions) {
    }

    private final UserSessionRepository sessions;
    private final WsRegistry registry;

    public OwnerSessionsController(UserSessionRepository sessions, WsRegistry registry) {
        this.sessions = sessions;
        this.registry = registry;
    }

    @GetMapping("/api/v1/agent/owner-sessions")
    @Transactional(readOnly = true)
    public OwnerSessionsResponse ownerSessions(@AuthenticationPrincipal AuthPrincipal principal) {
        UUID ownerId = principal.ownerId();
        Set<UUID> online = registry.onlineUserSessions(ownerId);
        Set<UUID> watching = registry.watchingUserSessions(principal.deviceId());
        List<OwnerSession> list = sessions.findByUserIdAndRevokedAtIsNullOrderByLastUsedAtDesc(ownerId).stream()
                .map(s -> new OwnerSession(s.getDeviceName(), s.getPlatform(), s.getCreatedAt(), s.getLastUsedAt(),
                        online.contains(s.getId()), watching.contains(s.getId())))
                .toList();
        return new OwnerSessionsResponse(list);
    }
}
