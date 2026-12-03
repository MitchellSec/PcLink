package dev.pclink.backend.auth;

import dev.pclink.backend.common.BaseEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

/** A logged-in client (phone, tablet, browser) with its own refresh-token family. */
@Entity
@Table(name = "user_sessions")
public class UserSession extends BaseEntity {
    @Column(name = "user_id", nullable = false)
    private UUID userId;
    @Column(name = "device_name", nullable = false, length = 128)
    private String deviceName;
    @Column(nullable = false, length = 32)
    private String platform;
    @Column(name = "ip_address", length = 64)
    private String ipAddress;
    @Column(name = "user_agent")
    private String userAgent;
    @Column(name = "created_at", nullable = false)
    private Instant createdAt;
    @Column(name = "last_used_at", nullable = false)
    private Instant lastUsedAt;
    @Column(name = "revoked_at")
    private Instant revokedAt;
    @Column(name = "revoke_reason", length = 64)
    private String revokeReason;

    protected UserSession() {
    }

    public UserSession(UUID userId, String deviceName, String platform, String ipAddress, String userAgent,
                       Instant now) {
        this.userId = userId;
        this.deviceName = deviceName;
        this.platform = platform;
        this.ipAddress = ipAddress;
        this.userAgent = userAgent;
        this.createdAt = now;
        this.lastUsedAt = now;
    }

    public UUID getUserId() { return userId; }
    public String getDeviceName() { return deviceName; }
    public String getPlatform() { return platform; }
    public String getIpAddress() { return ipAddress; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getLastUsedAt() { return lastUsedAt; }
    public Instant getRevokedAt() { return revokedAt; }
    public String getRevokeReason() { return revokeReason; }

    public boolean isActive() {
        return revokedAt == null;
    }

    public void touch(Instant now) {
        this.lastUsedAt = now;
    }

    public void revoke(Instant now, String reason) {
        if (revokedAt == null) {
            this.revokedAt = now;
            this.revokeReason = reason;
        }
    }
}
