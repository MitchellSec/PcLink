package dev.pclink.backend.auth;

import dev.pclink.backend.audit.AuditEvent;
import dev.pclink.backend.audit.AuditService;
import dev.pclink.backend.auth.AuthDtos.LoginRequest;
import dev.pclink.backend.auth.AuthDtos.RegisterRequest;
import dev.pclink.backend.auth.AuthDtos.TokenPair;
import dev.pclink.backend.common.ApiException;
import dev.pclink.backend.common.ClientInfo;
import dev.pclink.backend.common.ErrorCode;
import dev.pclink.backend.common.RateLimiter;
import dev.pclink.backend.common.Tokens;
import dev.pclink.backend.config.PcLinkProperties;
import dev.pclink.backend.user.PasswordPolicy;
import dev.pclink.backend.user.User;
import dev.pclink.backend.user.UserDto;
import dev.pclink.backend.user.UserRepository;
import dev.pclink.backend.ws.WsNotifier;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.socket.CloseStatus;

@Service
public class AuthService {
    private final UserRepository users;
    private final UserSessionRepository sessions;
    private final RefreshTokenRepository refreshTokens;
    private final EmailTokenRepository emailTokens;
    private final PasswordEncoder passwordEncoder;
    private final PasswordPolicy passwordPolicy;
    private final JwtService jwtService;
    private final Mailer mailer;
    private final AuditService audit;
    private final RateLimiter rateLimiter;
    private final PcLinkProperties properties;
    private final WsNotifier ws;
    private final Clock clock;
    private final String dummyHash;

    public AuthService(UserRepository users, UserSessionRepository sessions, RefreshTokenRepository refreshTokens,
                       EmailTokenRepository emailTokens, PasswordEncoder passwordEncoder, PasswordPolicy passwordPolicy,
                       JwtService jwtService, Mailer mailer, AuditService audit, RateLimiter rateLimiter,
                       PcLinkProperties properties, WsNotifier ws, Clock clock) {
        this.users = users;
        this.sessions = sessions;
        this.refreshTokens = refreshTokens;
        this.emailTokens = emailTokens;
        this.passwordEncoder = passwordEncoder;
        this.passwordPolicy = passwordPolicy;
        this.jwtService = jwtService;
        this.mailer = mailer;
        this.audit = audit;
        this.rateLimiter = rateLimiter;
        this.properties = properties;
        this.ws = ws;
        this.clock = clock;
        this.dummyHash = passwordEncoder.encode("timing-equalizer-" + UUID.randomUUID());
    }

    public static String normalizeEmail(String email) {
        return email == null ? null : email.trim().toLowerCase(Locale.ROOT);
    }

    // ---- registration & verification -------------------------------------------------------------------

    @Transactional
    public UUID register(RegisterRequest req, ClientInfo client) {
        rateLimiter.consume("register-ip", client.ipOrUnknown());
        if (properties.getAuth().isFirstUserOnly() && users.count() > 0) {
            throw new ApiException(ErrorCode.FORBIDDEN, "This server does not accept new accounts");
        }
        String email = normalizeEmail(req.email());
        passwordPolicy.check("password", req.password(), email);
        if (users.existsByEmail(email)) {
            throw new ApiException(ErrorCode.CONFLICT, "An account with this e-mail already exists");
        }
        String locale = req.locale() == null || req.locale().isBlank() ? "en" : req.locale();
        Instant now = clock.instant();
        User user = users.save(new User(email, passwordEncoder.encode(req.password()), req.displayName().trim(),
                locale, now));
        sendVerification(user);
        audit.record(AuditEvent.USER_REGISTERED, user.getId());
        return user.getId();
    }

    private void sendVerification(User user) {
        Instant now = clock.instant();
        emailTokens.invalidateOutstanding(user.getId(), EmailToken.Purpose.VERIFY_EMAIL, now);
        String token = Tokens.newToken();
        emailTokens.save(new EmailToken(user.getId(), EmailToken.Purpose.VERIFY_EMAIL, Tokens.sha256Hex(token), now,
                now.plus(properties.getAuth().getVerificationTokenTtl())));
        String link = link("/verify-email", token);
        boolean pt = user.getLocale().toLowerCase(Locale.ROOT).startsWith("pt");
        String subject = pt ? "Confirme seu e-mail do PC Link" : "Confirm your PC Link e-mail";
        String body = pt
                ? "Olá " + user.getDisplayName() + ",\n\nConfirme seu e-mail abrindo o link abaixo (válido por 24 horas):\n"
                        + link + "\n\nSe você não criou uma conta, ignore esta mensagem."
                : "Hi " + user.getDisplayName() + ",\n\nConfirm your e-mail by opening the link below (valid for 24 hours):\n"
                        + link + "\n\nIf you did not create an account, ignore this message.";
        mailer.send(new MailMessage(user.getEmail(), subject, body, link, MailMessage.Kind.VERIFY_EMAIL));
    }

    private String link(String path, String token) {
        String base = properties.getMail().getLinkBaseUrl();
        if (base.endsWith("/")) {
            base = base.substring(0, base.length() - 1);
        }
        return base + path + "?token=" + URLEncoder.encode(token, StandardCharsets.UTF_8);
    }

    @Transactional
    public void verifyEmail(String token, ClientInfo client) {
        rateLimiter.consume("verify-ip", client.ipOrUnknown());
        EmailToken et = consumeEmailToken(token, EmailToken.Purpose.VERIFY_EMAIL);
        User user = users.findById(et.getUserId()).orElseThrow(() -> invalidToken());
        user.markEmailVerified(clock.instant());
        audit.record(AuditEvent.EMAIL_VERIFIED, user.getId());
    }

    @Transactional
    public void resendVerification(String email, ClientInfo client) {
        rateLimiter.consume("forgot-ip", client.ipOrUnknown());
        String normalized = normalizeEmail(email);
        if (rateLimiter.tryConsume("forgot-email", normalized) > 0) {
            return; // silently drop: no user enumeration, no mail bombing
        }
        users.findByEmail(normalized).filter(u -> !u.isEmailVerified()).ifPresent(this::sendVerification);
    }

    private EmailToken consumeEmailToken(String token, EmailToken.Purpose purpose) {
        EmailToken et = emailTokens.findByTokenHashAndPurpose(Tokens.sha256Hex(token), purpose)
                .orElseThrow(this::invalidToken);
        if (et.getUsedAt() != null) {
            throw invalidToken();
        }
        if (et.getExpiresAt().isBefore(clock.instant())) {
            throw new ApiException(ErrorCode.TOKEN_EXPIRED, org.springframework.http.HttpStatus.BAD_REQUEST,
                    "Token expired");
        }
        et.markUsed(clock.instant());
        return et;
    }

    private ApiException invalidToken() {
        return ApiException.validation("token", "Invalid or already used token");
    }

    // ---- login / refresh / logout ----------------------------------------------------------------------

    @Transactional(noRollbackFor = ApiException.class)
    public TokenPair login(LoginRequest req, ClientInfo client) {
        String email = normalizeEmail(req.email());
        rateLimiter.consume("login-ip", client.ipOrUnknown());
        rateLimiter.consume("login-email", email);
        Optional<User> found = users.findByEmail(email);
        if (found.isEmpty()) {
            passwordEncoder.matches(req.password(), dummyHash);
            audit.record(AuditEvent.LOGIN_FAILED, null, null, Map.of("reason", "unknown_email"));
            throw new ApiException(ErrorCode.INVALID_CREDENTIALS, "Invalid e-mail or password");
        }
        User user = found.get();
        if (!passwordEncoder.matches(req.password(), user.getPasswordHash())) {
            audit.record(AuditEvent.LOGIN_FAILED, user.getId(), null, Map.of("reason", "bad_password"));
            throw new ApiException(ErrorCode.INVALID_CREDENTIALS, "Invalid e-mail or password");
        }
        if (properties.getAuth().isRequireEmailVerification() && !user.isEmailVerified()) {
            throw new ApiException(ErrorCode.EMAIL_NOT_VERIFIED, "E-mail address not verified");
        }
        if (passwordEncoder.upgradeEncoding(user.getPasswordHash())) {
            user.changePassword(passwordEncoder.encode(req.password()), user.getPasswordChangedAt());
        }
        return startSession(user, req.deviceName(), req.platform(), client, "password");
    }

    /**
     * Opens a new user session (refresh-token family) for an already authenticated user: after a password login,
     * or after a connect-by-code on a personal server.
     */
    @Transactional
    public TokenPair startSession(User user, String rawDeviceName, String rawPlatform, ClientInfo client, String method) {
        String deviceName = rawDeviceName == null || rawDeviceName.isBlank() ? "Unknown device" : rawDeviceName.trim();
        String platform = rawPlatform == null || rawPlatform.isBlank() ? "UNKNOWN"
                : rawPlatform.trim().toUpperCase(Locale.ROOT);
        UserSession session = sessions.save(new UserSession(user.getId(), deviceName, platform, client.ip(),
                client.userAgent(), clock.instant()));
        TokenPair pair = issuePair(user, session);
        audit.record(AuditEvent.LOGIN_SUCCESS, user.getId(), null,
                Map.of("sessionId", session.getId().toString(), "platform", platform, "method", method));
        ws.securityEvent(user.getId(), "NEW_LOGIN");
        return pair;
    }

    private TokenPair issuePair(User user, UserSession session) {
        Instant now = clock.instant();
        String refresh = Tokens.newToken();
        Instant refreshExp = now.plus(properties.getJwt().getRefreshTokenTtl());
        refreshTokens.save(new RefreshToken(session.getId(), user.getId(), Tokens.sha256Hex(refresh), now, refreshExp));
        JwtService.IssuedToken access = jwtService.issueUserToken(user.getId(), session.getId());
        return new TokenPair(access.token(), access.expiresAt(), refresh, refreshExp, session.getId(),
                UserDto.from(user));
    }

    @Transactional(noRollbackFor = ApiException.class)
    public TokenPair refresh(String refreshToken, ClientInfo client) {
        rateLimiter.consume("refresh-ip", client.ipOrUnknown());
        Instant now = clock.instant();
        RefreshToken token = refreshTokens.findByTokenHash(Tokens.sha256Hex(refreshToken))
                .orElseThrow(() -> new ApiException(ErrorCode.UNAUTHORIZED, "Invalid refresh token"));
        UserSession session = sessions.findById(token.getSessionId())
                .orElseThrow(() -> new ApiException(ErrorCode.UNAUTHORIZED, "Invalid refresh token"));
        if (token.getUsedAt() != null) {
            // A rotated token was presented again: assume theft, revoke the whole family (session).
            revokeSession(session, "TOKEN_REUSE");
            audit.record(AuditEvent.TOKEN_REUSE_DETECTED, token.getUserId(), null,
                    Map.of("sessionId", session.getId().toString()));
            throw new ApiException(ErrorCode.TOKEN_REUSED, "Refresh token reuse detected; session revoked");
        }
        if (token.getRevokedAt() != null || !session.isActive()) {
            throw new ApiException(ErrorCode.UNAUTHORIZED, "Session revoked");
        }
        if (token.getExpiresAt().isBefore(now)) {
            throw new ApiException(ErrorCode.TOKEN_EXPIRED, "Refresh token expired");
        }
        if (refreshTokens.markUsed(token.getId(), now) != 1) {
            revokeSession(session, "TOKEN_REUSE");
            audit.record(AuditEvent.TOKEN_REUSE_DETECTED, token.getUserId(), null,
                    Map.of("sessionId", session.getId().toString(), "race", true));
            throw new ApiException(ErrorCode.TOKEN_REUSED, "Refresh token reuse detected; session revoked");
        }
        User user = users.findById(token.getUserId())
                .orElseThrow(() -> new ApiException(ErrorCode.UNAUTHORIZED, "Invalid refresh token"));
        session.touch(now);
        sessions.save(session);
        return issuePair(user, session);
    }

    @Transactional
    public void logout(AuthPrincipal principal, String refreshToken) {
        UUID userId = principal.userId();
        UserSession target = null;
        if (refreshToken != null && !refreshToken.isBlank()) {
            target = refreshTokens.findByTokenHash(Tokens.sha256Hex(refreshToken))
                    .filter(t -> t.getUserId().equals(userId))
                    .flatMap(t -> sessions.findById(t.getSessionId()))
                    .orElse(null);
        }
        if (target == null) {
            target = sessions.findByIdAndUserId(principal.sessionId(), userId).orElse(null);
        }
        if (target != null) {
            revokeSession(target, "LOGOUT");
            audit.record(AuditEvent.LOGOUT, userId, null, Map.of("sessionId", target.getId().toString()));
        }
    }

    /** Revokes a session and all of its refresh tokens, and disconnects its WebSockets. */
    @Transactional
    public void revokeSession(UserSession session, String reason) {
        Instant now = clock.instant();
        session.revoke(now, reason);
        sessions.save(session);
        refreshTokens.revokeBySession(session.getId(), now);
        ws.registry().closeUserSession(session.getUserId(), session.getId(),
                new CloseStatus(4003, "Session revoked"));
    }

    @Transactional
    public void revokeAllSessions(UUID userId, UUID exceptSessionId, String reason) {
        List<UserSession> active = sessions.findByUserIdAndRevokedAtIsNullOrderByLastUsedAtDesc(userId);
        for (UserSession s : active) {
            if (!s.getId().equals(exceptSessionId)) {
                revokeSession(s, reason);
            }
        }
    }

    // ---- password reset --------------------------------------------------------------------------------

    @Transactional
    public void forgotPassword(String email, ClientInfo client) {
        rateLimiter.consume("forgot-ip", client.ipOrUnknown());
        String normalized = normalizeEmail(email);
        if (rateLimiter.tryConsume("forgot-email", normalized) > 0) {
            return;
        }
        users.findByEmail(normalized).ifPresent(user -> {
            Instant now = clock.instant();
            emailTokens.invalidateOutstanding(user.getId(), EmailToken.Purpose.PASSWORD_RESET, now);
            String token = Tokens.newToken();
            emailTokens.save(new EmailToken(user.getId(), EmailToken.Purpose.PASSWORD_RESET, Tokens.sha256Hex(token),
                    now, now.plus(properties.getAuth().getResetTokenTtl())));
            String link = link("/reset-password", token);
            boolean pt = user.getLocale().toLowerCase(Locale.ROOT).startsWith("pt");
            String subject = pt ? "Redefinir sua senha do PC Link" : "Reset your PC Link password";
            String body = pt
                    ? "Recebemos um pedido para redefinir sua senha. Abra o link abaixo (válido por 1 hora):\n" + link
                            + "\n\nSe não foi você, ignore esta mensagem; sua senha continua a mesma."
                    : "We received a request to reset your password. Open the link below (valid for 1 hour):\n" + link
                            + "\n\nIf this was not you, ignore this message; your password is unchanged.";
            mailer.send(new MailMessage(user.getEmail(), subject, body, link, MailMessage.Kind.PASSWORD_RESET));
            audit.record(AuditEvent.PASSWORD_RESET_REQUESTED, user.getId());
        });
    }

    @Transactional
    public void resetPassword(String token, String newPassword, ClientInfo client) {
        rateLimiter.consume("verify-ip", client.ipOrUnknown());
        EmailToken et = consumeEmailToken(token, EmailToken.Purpose.PASSWORD_RESET);
        User user = users.findById(et.getUserId()).orElseThrow(this::invalidToken);
        passwordPolicy.check("newPassword", newPassword, user.getEmail());
        Instant now = clock.instant();
        user.changePassword(passwordEncoder.encode(newPassword), now);
        user.markEmailVerified(now); // the reset link proves mailbox ownership
        revokeAllSessions(user.getId(), null, "PASSWORD_RESET");
        audit.record(AuditEvent.PASSWORD_RESET, user.getId());
    }
}
