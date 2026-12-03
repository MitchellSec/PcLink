package dev.pclink.backend.user;

import dev.pclink.backend.audit.AuditEvent;
import dev.pclink.backend.audit.AuditService;
import dev.pclink.backend.auth.AuthDtos;
import dev.pclink.backend.auth.AuthPrincipal;
import dev.pclink.backend.auth.AuthService;
import dev.pclink.backend.auth.UserSession;
import dev.pclink.backend.auth.UserSessionRepository;
import dev.pclink.backend.common.ApiException;
import dev.pclink.backend.common.ErrorCode;
import dev.pclink.backend.common.RateLimiter;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Profile and logged-in sessions of the current user (PROTOCOL.md §1 "Profile & sessions"). */
@RestController
@RequestMapping("/api/v1/me")
public class MeController {
    public record UpdateProfileRequest(@Size(min = 1, max = 64) String displayName,
                                       @Pattern(regexp = AuthDtos.LOCALE_REGEX) String locale) {
    }

    public record ChangePasswordRequest(@NotBlank @Size(max = 128) String currentPassword,
                                        @NotBlank @Size(min = 10, max = 128) String newPassword) {
    }

    public record SessionDto(UUID id, String deviceName, String platform, Instant createdAt, Instant lastUsedAt,
                             boolean current) {
    }

    private final UserRepository users;
    private final UserSessionRepository sessions;
    private final AuthService auth;
    private final PasswordEncoder encoder;
    private final PasswordPolicy policy;
    private final RateLimiter rateLimiter;
    private final AuditService audit;
    private final Clock clock;

    public MeController(UserRepository users, UserSessionRepository sessions, AuthService auth,
                        PasswordEncoder encoder, PasswordPolicy policy, RateLimiter rateLimiter, AuditService audit,
                        Clock clock) {
        this.users = users;
        this.sessions = sessions;
        this.auth = auth;
        this.encoder = encoder;
        this.policy = policy;
        this.rateLimiter = rateLimiter;
        this.audit = audit;
        this.clock = clock;
    }

    @GetMapping
    @Transactional(readOnly = true)
    public UserDto me(@AuthenticationPrincipal AuthPrincipal p) {
        return UserDto.from(user(p));
    }

    @PatchMapping
    @Transactional
    public UserDto update(@AuthenticationPrincipal AuthPrincipal p, @Valid @RequestBody UpdateProfileRequest req) {
        User u = user(p);
        u.updateProfile(req.displayName() == null ? null : req.displayName().strip(), req.locale(), clock.instant());
        return UserDto.from(u);
    }

    @PostMapping("/password")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Transactional
    public void changePassword(@AuthenticationPrincipal AuthPrincipal p,
                               @Valid @RequestBody ChangePasswordRequest req) {
        rateLimiter.consume("login-email", p.userId().toString());
        User u = user(p);
        if (!encoder.matches(req.currentPassword(), u.getPasswordHash())) {
            throw ApiException.validation("currentPassword", "Current password is incorrect");
        }
        policy.check("newPassword", req.newPassword(), u.getEmail());
        u.changePassword(encoder.encode(req.newPassword()), clock.instant());
        auth.revokeAllSessions(u.getId(), p.sessionId(), "PASSWORD_CHANGED");
        audit.record(AuditEvent.PASSWORD_CHANGED, u.getId());
    }

    @GetMapping("/sessions")
    @Transactional(readOnly = true)
    public List<SessionDto> sessions(@AuthenticationPrincipal AuthPrincipal p) {
        return sessions.findByUserIdAndRevokedAtIsNullOrderByLastUsedAtDesc(p.userId()).stream()
                .map(s -> new SessionDto(s.getId(), s.getDeviceName(), s.getPlatform(), s.getCreatedAt(),
                        s.getLastUsedAt(), s.getId().equals(p.sessionId())))
                .toList();
    }

    @DeleteMapping("/sessions/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Transactional
    public void revoke(@AuthenticationPrincipal AuthPrincipal p, @PathVariable UUID id) {
        UserSession s = sessions.findByIdAndUserId(id, p.userId())
                .filter(UserSession::isActive)
                .orElseThrow(() -> ApiException.notFound("Session"));
        auth.revokeSession(s, "USER_REVOKED");
        audit.record(AuditEvent.SESSION_REVOKED, p.userId(), null, Map.of("sessionId", id.toString()));
    }

    private User user(AuthPrincipal p) {
        return users.findById(p.userId())
                .orElseThrow(() -> new ApiException(ErrorCode.UNAUTHORIZED, "Authentication required"));
    }
}
