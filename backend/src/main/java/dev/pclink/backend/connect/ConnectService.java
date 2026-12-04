package dev.pclink.backend.connect;

import dev.pclink.backend.audit.AuditEvent;
import dev.pclink.backend.audit.AuditService;
import dev.pclink.backend.auth.AuthDtos.TokenPair;
import dev.pclink.backend.auth.AuthService;
import dev.pclink.backend.common.ApiException;
import dev.pclink.backend.common.ClientInfo;
import dev.pclink.backend.common.ErrorCode;
import dev.pclink.backend.common.RateLimiter;
import dev.pclink.backend.config.PcLinkProperties;
import dev.pclink.backend.connect.ConnectDtos.ConfirmRequest;
import dev.pclink.backend.connect.ConnectDtos.LinkCodeResponse;
import dev.pclink.backend.connect.ConnectDtos.PreviewResponse;
import dev.pclink.backend.device.Device;
import dev.pclink.backend.device.DeviceRepository;
import dev.pclink.backend.device.Permission;
import dev.pclink.backend.pairing.PairingCode;
import dev.pclink.backend.pairing.PairingCodeRepository;
import dev.pclink.backend.pairing.PairingDtos;
import dev.pclink.backend.pairing.PairingService;
import dev.pclink.backend.user.User;
import dev.pclink.backend.user.UserRepository;
import dev.pclink.backend.ws.WsNotifier;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Connect by code (PROTOCOL.md): on a personal server, the code shown on the PC is enough to sign the phone in as
 * the server's owner. A pending pairing code also pairs the PC; a link code signs in to an already paired PC.
 */
@Service
public class ConnectService {
    /** Synthetic e-mail of an owner created by connect-by-code (no usable password). */
    static final String CODE_OWNER_EMAIL = "owner@pclink.local";

    private final PcLinkProperties properties;
    private final PairingCodeRepository pairingCodes;
    private final PairingService pairing;
    private final LinkCodeStore linkCodes;
    private final DeviceRepository devices;
    private final UserRepository users;
    private final PasswordEncoder passwordEncoder;
    private final AuthService auth;
    private final RateLimiter rateLimiter;
    private final AuditService audit;
    private final WsNotifier ws;
    private final Clock clock;

    public ConnectService(PcLinkProperties properties, PairingCodeRepository pairingCodes, PairingService pairing,
                          LinkCodeStore linkCodes, DeviceRepository devices, UserRepository users,
                          PasswordEncoder passwordEncoder, AuthService auth, RateLimiter rateLimiter,
                          AuditService audit, WsNotifier ws, Clock clock) {
        this.properties = properties;
        this.pairingCodes = pairingCodes;
        this.pairing = pairing;
        this.linkCodes = linkCodes;
        this.devices = devices;
        this.users = users;
        this.passwordEncoder = passwordEncoder;
        this.auth = auth;
        this.rateLimiter = rateLimiter;
        this.audit = audit;
        this.ws = ws;
        this.clock = clock;
    }

    /** What a code points at: a PC waiting to be paired, or an already paired PC. */
    private record Target(PairingCode pairingCode, LinkCodeStore.Entry link, Device device) {
    }

    @Transactional(readOnly = true, noRollbackFor = ApiException.class)
    public PreviewResponse preview(String rawCode, ClientInfo client) {
        requirePersonalServer();
        rateLimiter.consume("connect-ip", client.ipOrUnknown());
        Target t = resolve(rawCode, client);
        if (t.pairingCode() != null) {
            PairingCode pc = t.pairingCode();
            return new PreviewResponse(pc.getHostname(), pc.getOsVersion(), pc.getManufacturer(), pc.getModel(),
                    pc.getFingerprint(), pc.getExpiresAt(), false);
        }
        Device d = t.device();
        return new PreviewResponse(d.getHostname(), d.getOsVersion(), d.getManufacturer(), d.getModel(),
                d.getFingerprint(), t.link().expiresAt(), true);
    }

    /**
     * Not one transaction on purpose: the owner (when created) is committed first, because the audit log is written
     * in its own transaction and references it; pairing and the session each run in their own transaction.
     */
    public TokenPair confirm(ConfirmRequest req, ClientInfo client) {
        requirePersonalServer();
        rateLimiter.consume("connect-ip", client.ipOrUnknown());
        Target t = resolve(req.code(), client);
        User owner;
        UUID deviceId;
        if (t.pairingCode() != null) {
            owner = ownerOrCreate(req.locale());
            String name = t.pairingCode().getHostname();
            name = name.length() > 64 ? name.substring(0, 64) : name;
            // Re-validates the code under a row lock: a concurrent confirm cannot pair the PC twice.
            deviceId = pairing.confirm(owner.getId(), new PairingDtos.ConfirmRequest(req.code(), name,
                    List.of(Permission.MONITOR), false), client).id();
        } else {
            LinkCodeStore.Entry used = linkCodes.consume(PairingService.normalize(req.code()))
                    .orElseThrow(() -> new ApiException(ErrorCode.PAIRING_CODE_INVALID, "Invalid code"));
            owner = users.findById(used.ownerId())
                    .orElseThrow(() -> new ApiException(ErrorCode.PAIRING_CODE_INVALID, "Invalid code"));
            deviceId = used.deviceId();
            ws.toDevice(deviceId, "device.linkCodeUsed", null, Map.of());
        }
        audit.record(AuditEvent.CONNECT_BY_CODE, owner.getId(), deviceId,
                Map.of("paired", t.pairingCode() == null));
        return auth.startSession(owner, req.deviceName(), req.platform(), client, "code");
    }

    @Transactional
    public LinkCodeResponse issueLinkCode(UUID deviceId, UUID ownerId) {
        requirePersonalServer();
        rateLimiter.consume("link-code-device", deviceId.toString());
        LinkCodeStore.Issued issued = linkCodes.issue(deviceId, ownerId);
        audit.record(AuditEvent.LINK_CODE_CREATED, ownerId, deviceId, Map.of());
        return new LinkCodeResponse(issued.code(), issued.expiresAt());
    }

    private void requirePersonalServer() {
        if (!properties.getAuth().isFirstUserOnly()) {
            throw new ApiException(ErrorCode.FORBIDDEN, "Connect by code is only available on personal servers");
        }
    }

    private Target resolve(String rawCode, ClientInfo client) {
        String code = PairingService.normalize(rawCode);
        Instant now = clock.instant();
        if (code != null) {
            var pc = pairingCodes.findByCode(code);
            if (pc.isPresent()) {
                switch (pc.get().effectiveStatus(now)) {
                    case PENDING -> {
                        return new Target(pc.get(), null, null);
                    }
                    case EXPIRED -> throw new ApiException(ErrorCode.PAIRING_CODE_EXPIRED, "Code expired");
                    case LOCKED -> throw new ApiException(ErrorCode.PAIRING_LOCKED, "Code locked");
                    default -> {
                        // CONFIRMED: already used; treated like an unknown code below.
                    }
                }
            }
            var link = linkCodes.peek(code);
            if (link.isPresent()) {
                if (link.get().expired(now)) {
                    throw new ApiException(ErrorCode.PAIRING_CODE_EXPIRED, "Code expired");
                }
                var device = devices.findByIdAndOwnerId(link.get().deviceId(), link.get().ownerId());
                if (device.isPresent()) {
                    return new Target(null, link.get(), device.get());
                }
                linkCodes.revokeDevice(link.get().deviceId());
            }
        }
        long retry = rateLimiter.tryConsume("connect-fail-ip", client.ipOrUnknown());
        audit.record(AuditEvent.PAIRING_FAILED, null, null, Map.of("reason", "unknown_connect_code"));
        if (retry > 0) {
            throw new ApiException(ErrorCode.PAIRING_LOCKED, HttpStatus.TOO_MANY_REQUESTS,
                    "Too many invalid codes, retry later", null, retry);
        }
        throw new ApiException(ErrorCode.PAIRING_CODE_INVALID, "Invalid code");
    }

    /** The personal server's single account, created on first use (no usable password: it signs in by code). */
    private User ownerOrCreate(String rawLocale) {
        var existing = users.findAll(PageRequest.of(0, 1, Sort.by("createdAt"))).getContent();
        if (!existing.isEmpty()) {
            return existing.get(0);
        }
        String locale = rawLocale != null && rawLocale.toLowerCase().startsWith("pt") ? "pt-BR" : "en";
        Instant now = clock.instant();
        User owner = new User(CODE_OWNER_EMAIL, passwordEncoder.encode(UUID.randomUUID() + ":" + UUID.randomUUID()),
                "pt-BR".equals(locale) ? "Dono" : "Owner", locale, now);
        owner.markEmailVerified(now);
        owner = users.save(owner);
        audit.record(AuditEvent.USER_REGISTERED, owner.getId(), null, Map.of("method", "code"));
        return owner;
    }
}
