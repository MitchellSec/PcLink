package dev.pclink.backend.device;

import dev.pclink.backend.audit.AuditEvent;
import dev.pclink.backend.audit.AuditService;
import dev.pclink.backend.auth.JwtService;
import dev.pclink.backend.common.ApiException;
import dev.pclink.backend.common.ClientInfo;
import dev.pclink.backend.common.ErrorCode;
import dev.pclink.backend.common.RateLimiter;
import dev.pclink.backend.common.Tokens;
import dev.pclink.backend.device.DeviceDtos.ChallengeResponse;
import dev.pclink.backend.device.DeviceDtos.TokenRequest;
import dev.pclink.backend.device.DeviceDtos.TokenResponse;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Challenge/response device authentication: the agent proves possession of its P-256 private key by signing
 * {@code "pclink-device-auth:v1:{deviceId}:{challenge}"}. Challenges are single use and expire after 60 s.
 */
@Service
public class DeviceAuthService {
    static final Duration CHALLENGE_TTL = Duration.ofSeconds(60);
    static final String SIGNING_PREFIX = "pclink-device-auth:v1:";

    private record Pending(UUID deviceId, Instant expiresAt) {
    }

    /** challenge -> pending entry. Single backend instance (see ARCHITECTURE.md). */
    private final Map<String, Pending> challenges = new ConcurrentHashMap<>();
    private final DeviceRepository devices;
    private final DeviceCredentialRepository credentials;
    private final JwtService jwt;
    private final RateLimiter rateLimiter;
    private final AuditService audit;
    private final Clock clock;

    public DeviceAuthService(DeviceRepository devices, DeviceCredentialRepository credentials, JwtService jwt,
                             RateLimiter rateLimiter, AuditService audit, Clock clock) {
        this.devices = devices;
        this.credentials = credentials;
        this.jwt = jwt;
        this.rateLimiter = rateLimiter;
        this.audit = audit;
        this.clock = clock;
    }

    /** Always issues a challenge (even for unknown ids) so the endpoint does not reveal which devices exist. */
    public ChallengeResponse challenge(UUID deviceId, ClientInfo client) {
        rateLimiter.consume("device-auth-ip", client.ipOrUnknown());
        rateLimiter.consume("device-auth-device", deviceId.toString());
        String challenge = Base64.getEncoder().encodeToString(Tokens.randomBytes(32));
        Instant expires = clock.instant().plus(CHALLENGE_TTL);
        challenges.put(challenge, new Pending(deviceId, expires));
        return new ChallengeResponse(challenge, expires);
    }

    @Transactional
    public TokenResponse token(TokenRequest req, ClientInfo client) {
        rateLimiter.consume("device-auth-ip", client.ipOrUnknown());
        Pending pending = challenges.remove(req.challenge()); // single use, consumed even on failure
        Instant now = clock.instant();
        if (pending == null || !pending.deviceId().equals(req.deviceId()) || !now.isBefore(pending.expiresAt())) {
            return fail(req.deviceId(), "invalid_challenge");
        }
        Device device = devices.findById(req.deviceId()).orElse(null);
        DeviceCredential cred = device == null ? null
                : credentials.findFirstByDeviceIdAndRevokedAtIsNullOrderByCreatedAtDesc(device.getId()).orElse(null);
        if (cred == null) {
            return fail(req.deviceId(), "unknown_device");
        }
        byte[] signature;
        try {
            signature = Base64.getDecoder().decode(req.signature());
        } catch (IllegalArgumentException e) {
            return fail(req.deviceId(), "bad_signature_encoding");
        }
        byte[] message = (SIGNING_PREFIX + req.deviceId() + ":" + req.challenge()).getBytes(StandardCharsets.UTF_8);
        if (!DeviceKeys.verify(DeviceKeys.parseP256(cred.getPublicKey()), message, signature)) {
            return fail(req.deviceId(), "bad_signature");
        }
        JwtService.IssuedToken token = jwt.issueDeviceToken(device.getId(), device.getOwnerId());
        audit.record(AuditEvent.DEVICE_AUTH_SUCCESS, device.getOwnerId(), device.getId(), null);
        return new TokenResponse(token.token(), token.expiresAt());
    }

    private TokenResponse fail(UUID deviceId, String reason) {
        audit.record(AuditEvent.DEVICE_AUTH_FAILED, null, deviceId, Map.of("reason", reason));
        throw new ApiException(ErrorCode.UNAUTHORIZED, "Device authentication failed");
    }

    @Scheduled(fixedDelay = 60_000)
    public void evictExpired() {
        Instant now = clock.instant();
        challenges.values().removeIf(p -> !now.isBefore(p.expiresAt()));
    }
}
