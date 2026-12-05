package dev.pclink.backend.command;

import dev.pclink.backend.common.BaseEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

/** A command for a PC (PROTOCOL.md §1 Commands). Short-lived: it expires 60 s after creation unless it completed. */
@Entity
@Table(name = "command_requests")
public class CommandRequest extends BaseEntity {
    @Column(name = "user_id", nullable = false)
    private UUID userId;
    @Column(name = "device_id", nullable = false)
    private UUID deviceId;
    /** The PC that runs it (the target itself for power commands). */
    @Column(name = "executor_device_id", nullable = false)
    private UUID executorDeviceId;
    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 32)
    private CommandType type;
    @Column(nullable = false)
    private String params;
    @Column(nullable = false, length = 64)
    private String nonce;
    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    private CommandStatus status;
    @Column(name = "created_at", nullable = false)
    private Instant createdAt;
    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;
    @Column(name = "expires_at", nullable = false)
    private Instant expiresAt;
    @Column(name = "completed_at")
    private Instant completedAt;

    protected CommandRequest() {
    }

    public CommandRequest(UUID userId, UUID deviceId, CommandType type, String params, String nonce, Instant now,
                          Instant expiresAt) {
        this.userId = userId;
        this.deviceId = deviceId;
        this.executorDeviceId = deviceId;
        this.type = type;
        this.params = params;
        this.nonce = nonce;
        this.status = CommandStatus.PENDING;
        this.createdAt = now;
        this.updatedAt = now;
        this.expiresAt = expiresAt;
    }

    public void moveTo(CommandStatus next, Instant now) {
        this.status = next;
        this.updatedAt = now;
        if (next.terminal()) {
            this.completedAt = now;
        }
    }

    public UUID getUserId() { return userId; }
    public UUID getDeviceId() { return deviceId; }
    public UUID getExecutorDeviceId() { return executorDeviceId; }
    public CommandType getType() { return type; }
    public String getParams() { return params; }
    public CommandStatus getStatus() { return status; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getExpiresAt() { return expiresAt; }
    public Instant getCompletedAt() { return completedAt; }
}
