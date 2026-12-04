package dev.pclink.backend.pairing;

import dev.pclink.backend.audit.AuditEvent;
import dev.pclink.backend.audit.AuditService;
import dev.pclink.backend.common.ApiException;
import dev.pclink.backend.common.ClientInfo;
import dev.pclink.backend.common.ErrorCode;
import dev.pclink.backend.common.RateLimiter;
import dev.pclink.backend.common.Tokens;
import dev.pclink.backend.device.Device;
import dev.pclink.backend.device.DeviceCredential;
import dev.pclink.backend.device.DeviceCredentialRepository;
import dev.pclink.backend.device.DeviceDtos.DeviceDto;
import dev.pclink.backend.device.DeviceKeys;
import dev.pclink.backend.device.DeviceRepository;
import dev.pclink.backend.device.DeviceService;
import dev.pclink.backend.pairing.PairingDtos.ConfirmRequest;
import dev.pclink.backend.pairing.PairingDtos.CreateCodeRequest;
import dev.pclink.backend.pairing.PairingDtos.CreateCodeResponse;
import dev.pclink.backend.pairing.PairingDtos.PreviewResponse;
import dev.pclink.backend.pairing.PairingDtos.StatusResponse;
import dev.pclink.backend.ws.WsNotifier;
import java.security.interfaces.ECPublicKey;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Pairing (ARCHITECTURE.md §3): 8-character single-use codes from a 31-symbol alphabet, 5-minute TTL,
 * locked after 5 wrong confirmations, plus per-IP and per-user rate limits.
 */
@Service
public class PairingService {
    /** No 0/O, 1/I/L — 31 symbols. Must match the Android {@code PairingUri} regex. */
    public static final String ALPHABET = "ABCDEFGHJKMNPQRSTUVWXYZ23456789";
    public static final int CODE_LENGTH = 8;
    static final Duration TTL = Duration.ofMinutes(5);
    static final int MAX_FAILED_ATTEMPTS = 5;

    private final PairingCodeRepository codes;
    private final DeviceRepository devices;
    private final DeviceCredentialRepository credentials;
    private final DeviceService deviceService;
    private final RateLimiter rateLimiter;
    private final AuditService audit;
    private final WsNotifier ws;
    private final Clock clock;

    public PairingService(PairingCodeRepository codes, DeviceRepository devices,
                          DeviceCredentialRepository credentials, DeviceService deviceService,
                          RateLimiter rateLimiter, AuditService audit, WsNotifier ws, Clock clock) {
        this.codes = codes;
        this.devices = devices;
        this.credentials = credentials;
        this.deviceService = deviceService;
        this.rateLimiter = rateLimiter;
        this.audit = audit;
        this.ws = ws;
        this.clock = clock;
    }

    @Transactional
    public CreateCodeResponse create(CreateCodeRequest req, ClientInfo client) {
        rateLimiter.consume("pairing-create-ip", client.ipOrUnknown());
        ECPublicKey key;
        try {
            key = DeviceKeys.parseP256(req.publicKey());
        } catch (IllegalArgumentException e) {
            throw ApiException.validation("publicKey", e.getMessage());
        }
        String fingerprint = DeviceKeys.fingerprint(key);
        String code = uniqueCode();
        String pollSecret = Tokens.newToken();
        Instant now = clock.instant();
        var info = req.deviceInfo();
        PairingCode pc = codes.save(new PairingCode(code, Tokens.sha256Hex(pollSecret), req.publicKey().trim(),
                fingerprint, info.hostname().strip(), info.osVersion(), info.manufacturer(), info.model(),
                info.agentVersion(), client.ip(), now, now.plus(TTL)));
        audit.record(AuditEvent.PAIRING_CODE_CREATED, null, null,
                Map.of("pairingId", pc.getId().toString(), "hostname", pc.getHostname()));
        return new CreateCodeResponse(pc.getId(), code, pollSecret, pc.getExpiresAt(), fingerprint);
    }

    @Transactional(readOnly = true)
    public StatusResponse status(UUID pairingId, String pollSecret, ClientInfo client) {
        rateLimiter.consume("pairing-status-ip", client.ipOrUnknown());
        PairingCode pc = codes.findById(pairingId)
                .filter(p -> pollSecret != null && Tokens.constantTimeEquals(p.getPollSecretHash(),
                        Tokens.sha256Hex(pollSecret)))
                .orElseThrow(() -> ApiException.notFound("Pairing"));
        PairingCode.Status s = pc.effectiveStatus(clock.instant());
        return new StatusResponse(s, s == PairingCode.Status.CONFIRMED ? pc.getDeviceId() : null);
    }

    @Transactional(noRollbackFor = ApiException.class)
    public PreviewResponse preview(UUID userId, String rawCode, ClientInfo client) {
        rateLimiter.consume("pairing-preview-user", userId.toString());
        rateLimiter.consume("pairing-preview-ip", client.ipOrUnknown());
        PairingCode pc = usable(userId, rawCode, false);
        return new PreviewResponse(pc.getId(), pc.getHostname(), pc.getOsVersion(), pc.getManufacturer(),
                pc.getModel(), pc.getFingerprint(), pc.getExpiresAt());
    }

    @Transactional(noRollbackFor = ApiException.class)
    public DeviceDto confirm(UUID userId, ConfirmRequest req, ClientInfo client) {
        rateLimiter.consume("pairing-confirm-user", userId.toString());
        rateLimiter.consume("pairing-confirm-ip", client.ipOrUnknown());
        PairingCode pc = usable(userId, req.code(), true);
        Instant now = clock.instant();
        Device device = devices.save(new Device(userId, req.name().strip(), pc.getHostname(), pc.getOsVersion(),
                pc.getManufacturer(), pc.getModel(), pc.getAgentVersion(), pc.getFingerprint(),
                req.unattended(), now));
        credentials.save(new DeviceCredential(device.getId(), pc.getPublicKey(), pc.getFingerprint(), now));
        pc.confirm(userId, device.getId(), now);
        codes.saveAndFlush(pc); // before replacePermissions, whose bulk delete clears the persistence context
        deviceService.replacePermissions(device.getId(), userId, req.permissions());
        audit.record(AuditEvent.PAIRING_CONFIRMED, userId, device.getId(), Map.of("hostname", pc.getHostname()));
        DeviceService.afterCommit(() -> ws.securityEvent(userId, "DEVICE_PAIRED"));
        return deviceService.toDto(device, userId);
    }

    /**
     * Looks up a PENDING, unexpired code. Unknown codes count against the user's failure budget; wrong state
     * of a known code counts against that code (locking it after {@value #MAX_FAILED_ATTEMPTS}).
     */
    private PairingCode usable(UUID userId, String rawCode, boolean forUpdate) {
        String code = normalize(rawCode);
        var found = code == null ? java.util.Optional.<PairingCode>empty()
                : forUpdate ? codes.findByCodeForUpdate(code) : codes.findByCode(code);
        if (found.isEmpty()) {
            long retry = rateLimiter.tryConsume("pairing-fail-user", userId.toString());
            audit.record(AuditEvent.PAIRING_FAILED, userId, null, Map.of("reason", "unknown_code"));
            if (retry > 0) {
                throw new ApiException(ErrorCode.PAIRING_LOCKED, HttpStatus.TOO_MANY_REQUESTS,
                        "Too many invalid pairing codes, retry later", null, retry);
            }
            throw new ApiException(ErrorCode.PAIRING_CODE_INVALID, "Invalid pairing code");
        }
        PairingCode pc = found.get();
        switch (pc.effectiveStatus(clock.instant())) {
            case PENDING -> {
                return pc;
            }
            case EXPIRED -> throw new ApiException(ErrorCode.PAIRING_CODE_EXPIRED, "Pairing code expired");
            case LOCKED -> throw new ApiException(ErrorCode.PAIRING_LOCKED, "Pairing code locked");
            default -> {
                // CONFIRMED: a reused code is a failed attempt against that code.
                if (pc.recordFailure(MAX_FAILED_ATTEMPTS)) {
                    audit.record(AuditEvent.PAIRING_LOCKED, userId, null, Map.of("pairingId", pc.getId().toString()));
                }
                throw new ApiException(ErrorCode.PAIRING_CODE_INVALID, "Invalid pairing code");
            }
        }
    }

    public static String normalize(String raw) {
        if (raw == null) {
            return null;
        }
        StringBuilder sb = new StringBuilder(CODE_LENGTH);
        for (char c : raw.toUpperCase(Locale.ROOT).toCharArray()) {
            if (Character.isLetterOrDigit(c)) {
                sb.append(c);
            }
        }
        String s = sb.toString();
        if (s.length() != CODE_LENGTH) {
            return null;
        }
        for (char c : s.toCharArray()) {
            if (ALPHABET.indexOf(c) < 0) {
                return null;
            }
        }
        return s;
    }

    private String uniqueCode() {
        for (int attempt = 0; attempt < 10; attempt++) {
            StringBuilder sb = new StringBuilder(CODE_LENGTH);
            for (int i = 0; i < CODE_LENGTH; i++) {
                sb.append(ALPHABET.charAt(Tokens.randomInt(ALPHABET.length())));
            }
            String code = sb.toString();
            if (!codes.existsByCode(code)) {
                return code;
            }
        }
        throw new IllegalStateException("Could not allocate a unique pairing code");
    }
}
