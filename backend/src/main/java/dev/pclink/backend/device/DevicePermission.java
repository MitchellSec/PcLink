package dev.pclink.backend.device;

import dev.pclink.backend.common.BaseEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "device_permissions")
public class DevicePermission extends BaseEntity {
    @Column(name = "device_id", nullable = false)
    private UUID deviceId;
    @Column(name = "user_id", nullable = false)
    private UUID userId;
    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 32)
    private Permission permission;
    @Column(name = "granted_at", nullable = false)
    private Instant grantedAt;

    protected DevicePermission() {
    }

    public DevicePermission(UUID deviceId, UUID userId, Permission permission, Instant now) {
        this.deviceId = deviceId;
        this.userId = userId;
        this.permission = permission;
        this.grantedAt = now;
    }

    public UUID getDeviceId() { return deviceId; }
    public UUID getUserId() { return userId; }
    public Permission getPermission() { return permission; }
}
