package dev.pclink.backend.audit;

import dev.pclink.backend.common.BaseEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "audit_logs")
public class AuditLog extends BaseEntity {
    @Column(name = "user_id")
    private UUID userId;
    @Column(name = "device_id")
    private UUID deviceId;
    @Column(nullable = false, length = 64)
    private String event;
    @Column(name = "ip_address", length = 64)
    private String ipAddress;
    @Column(name = "user_agent")
    private String userAgent;
    @Column(length = 2048)
    private String details;
    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    protected AuditLog() {
    }

    public AuditLog(UUID userId, UUID deviceId, String event, String ipAddress, String userAgent, String details,
                    Instant createdAt) {
        this.userId = userId;
        this.deviceId = deviceId;
        this.event = event;
        this.ipAddress = ipAddress;
        this.userAgent = userAgent;
        this.details = details;
        this.createdAt = createdAt;
    }

    public UUID getUserId() { return userId; }
    public UUID getDeviceId() { return deviceId; }
    public String getEvent() { return event; }
    public String getDetails() { return details; }
    public Instant getCreatedAt() { return createdAt; }
}
