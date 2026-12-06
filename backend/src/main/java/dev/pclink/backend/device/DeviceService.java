package dev.pclink.backend.device;

import dev.pclink.backend.audit.AuditEvent;
import dev.pclink.backend.audit.AuditService;
import dev.pclink.backend.common.ApiException;
import dev.pclink.backend.device.DeviceDtos.DeviceDto;
import dev.pclink.backend.ws.WsNotifier;
import java.time.Clock;
import java.time.Instant;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.socket.CloseStatus;

/** Owner-scoped device management. Every lookup goes through {@code findByIdAndOwnerId} (no IDOR). */
@Service
public class DeviceService {
    private final DeviceRepository devices;
    private final DeviceCredentialRepository credentials;
    private final DevicePermissionRepository permissions;
    private final AuditService audit;
    private final WsNotifier ws;
    private final Clock clock;

    public DeviceService(DeviceRepository devices, DeviceCredentialRepository credentials,
                         DevicePermissionRepository permissions, AuditService audit, WsNotifier ws, Clock clock) {
        this.devices = devices;
        this.credentials = credentials;
        this.permissions = permissions;
        this.audit = audit;
        this.ws = ws;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    public List<DeviceDto> list(UUID userId) {
        return devices.findByOwnerIdOrderByPairedAtAsc(userId).stream().map(d -> toDto(d, userId)).toList();
    }

    @Transactional(readOnly = true)
    public DeviceDto get(UUID userId, UUID deviceId) {
        return toDto(owned(userId, deviceId), userId);
    }

    @Transactional
    public DeviceDto rename(UUID userId, UUID deviceId, String name) {
        Device d = owned(userId, deviceId);
        d.rename(name.strip());
        audit.record(AuditEvent.DEVICE_RENAMED, userId, deviceId, null);
        return toDto(d, userId);
    }

    @Transactional
    public void delete(UUID userId, UUID deviceId) {
        Device d = owned(userId, deviceId);
        credentials.findFirstByDeviceIdAndRevokedAtIsNullOrderByCreatedAtDesc(deviceId)
                .ifPresent(c -> c.revoke(clock.instant()));
        devices.delete(d);
        audit.record(AuditEvent.DEVICE_REMOVED, userId, deviceId, Map.of("hostname", d.getHostname()));
        afterCommit(() -> {
            ws.toDevice(deviceId, "device.revoked", null, Map.of());
            ws.registry().closeDevice(deviceId, new CloseStatus(4004, "Device removed"));
            ws.securityEvent(userId, "DEVICE_REMOVED");
            ws.toUser(userId, "device.status", null, deviceId, statusPayload(deviceId, false, d.getLastSeenAt()));
        });
    }

    @Transactional
    public DeviceDto setPermissions(UUID userId, UUID deviceId, List<Permission> requested, boolean unattended) {
        Device d = owned(userId, deviceId);
        d.setUnattendedAccess(unattended);
        devices.saveAndFlush(d); // replacePermissions clears the persistence context
        Set<Permission> perms = replacePermissions(deviceId, userId, requested);
        audit.record(AuditEvent.DEVICE_PERMISSIONS_CHANGED, userId, deviceId,
                Map.of("permissions", perms.toString(), "unattendedAccess", unattended));
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("userId", userId.toString());
        payload.put("permissions", List.copyOf(perms));
        payload.put("unattendedAccess", unattended);
        afterCommit(() -> ws.toDevice(deviceId, "device.permissions", null, payload));
        return toDto(d, userId);
    }

    /** Replaces the (device, user) permission set; returns the stored set. */
    @Transactional
    public Set<Permission> replacePermissions(UUID deviceId, UUID userId, List<Permission> requested) {
        Set<Permission> perms = requested == null || requested.isEmpty()
                ? EnumSet.noneOf(Permission.class) : EnumSet.copyOf(requested);
        permissions.deleteByDeviceIdAndUserId(deviceId, userId);
        Instant now = clock.instant();
        for (Permission p : perms) {
            permissions.save(new DevicePermission(deviceId, userId, p, now));
        }
        return perms;
    }

    public Device owned(UUID userId, UUID deviceId) {
        return devices.findByIdAndOwnerId(deviceId, userId).orElseThrow(() -> ApiException.notFound("Device"));
    }

    @Transactional(readOnly = true)
    public boolean isUnattended(UUID deviceId) {
        return devices.findById(deviceId).map(Device::isUnattendedAccess).orElse(false);
    }

    public List<Permission> permissionsOf(UUID deviceId, UUID userId) {
        return permissions.findByDeviceIdAndUserId(deviceId, userId).stream()
                .map(DevicePermission::getPermission).sorted().toList();
    }

    public DeviceDto toDto(Device d, UUID userId) {
        return new DeviceDto(d.getId(), d.getName(), d.getHostname(), d.getOsVersion(), d.getManufacturer(),
                d.getModel(), d.getAgentVersion(), d.getFingerprint(), ws.registry().isDeviceOnline(d.getId()),
                d.getLastSeenAt(), d.getPairedAt(), permissionsOf(d.getId(), userId), d.isUnattendedAccess(),
                d.getMacAddressList(), tailscaleIp(d), ws.registry().isPaused(d.getId()), facts(d).locked(),
                facts(d).addresses(), facts(d).tailscale());
    }

    private dev.pclink.backend.ws.DeviceFacts facts(Device d) {
        return ws.registry().facts(d.getId());
    }

    /** The live Tailscale address the PC reported (0.9.9), else the stored one. */
    private String tailscaleIp(Device d) {
        var ts = facts(d).tailscale();
        return ts != null && ts.ip() != null ? ts.ip() : d.getTailscaleIp();
    }

    public static Map<String, Object> statusPayload(UUID deviceId, boolean online, Instant lastSeenAt) {
        return statusPayload(deviceId, online, lastSeenAt, false);
    }

    public static Map<String, Object> statusPayload(UUID deviceId, boolean online, Instant lastSeenAt,
                                                    boolean paused) {
        return statusPayload(deviceId, online, lastSeenAt, paused, false);
    }

    public static Map<String, Object> statusPayload(UUID deviceId, boolean online, Instant lastSeenAt,
                                                    boolean paused, boolean locked) {
        Map<String, Object> p = new LinkedHashMap<>();
        p.put("deviceId", deviceId.toString());
        p.put("online", online);
        p.put("lastSeenAt", lastSeenAt == null ? null : lastSeenAt.toString());
        p.put("paused", online && paused);
        p.put("locked", online && locked);
        return p;
    }

    /** Runs side effects (WebSocket pushes) only once the database change is durable. */
    public static void afterCommit(Runnable r) {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    r.run();
                }
            });
        } else {
            r.run();
        }
    }
}
