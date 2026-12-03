package dev.pclink.backend.pairing;

import dev.pclink.backend.common.BaseEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

/** A short-lived, single-use code shown by an unpaired agent (PROTOCOL.md §1 Pairing). */
@Entity
@Table(name = "pairing_codes")
public class PairingCode extends BaseEntity {
    public enum Status { PENDING, CONFIRMED, EXPIRED, LOCKED }

    @Column(nullable = false, length = 16)
    private String code;
    @Column(name = "poll_secret_hash", nullable = false, length = 64)
    private String pollSecretHash;
    @Column(name = "public_key", nullable = false, length = 512)
    private String publicKey;
    @Column(nullable = false, length = 64)
    private String fingerprint;
    @Column(nullable = false)
    private String hostname;
    @Column(name = "os_version")
    private String osVersion;
    private String manufacturer;
    private String model;
    @Column(name = "agent_version", length = 64)
    private String agentVersion;
    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    private Status status;
    @Column(name = "failed_attempts", nullable = false)
    private int failedAttempts;
    @Column(name = "created_ip", length = 64)
    private String createdIp;
    @Column(name = "created_at", nullable = false)
    private Instant createdAt;
    @Column(name = "expires_at", nullable = false)
    private Instant expiresAt;
    @Column(name = "confirmed_at")
    private Instant confirmedAt;
    @Column(name = "confirmed_by")
    private UUID confirmedBy;
    @Column(name = "device_id")
    private UUID deviceId;

    protected PairingCode() {
    }

    public PairingCode(String code, String pollSecretHash, String publicKey, String fingerprint, String hostname,
                       String osVersion, String manufacturer, String model, String agentVersion, String createdIp,
                       Instant now, Instant expiresAt) {
        this.code = code;
        this.pollSecretHash = pollSecretHash;
        this.publicKey = publicKey;
        this.fingerprint = fingerprint;
        this.hostname = hostname;
        this.osVersion = osVersion;
        this.manufacturer = manufacturer;
        this.model = model;
        this.agentVersion = agentVersion;
        this.createdIp = createdIp;
        this.status = Status.PENDING;
        this.createdAt = now;
        this.expiresAt = expiresAt;
    }

    public String getCode() { return code; }
    public String getPollSecretHash() { return pollSecretHash; }
    public String getPublicKey() { return publicKey; }
    public String getFingerprint() { return fingerprint; }
    public String getHostname() { return hostname; }
    public String getOsVersion() { return osVersion; }
    public String getManufacturer() { return manufacturer; }
    public String getModel() { return model; }
    public String getAgentVersion() { return agentVersion; }
    public int getFailedAttempts() { return failedAttempts; }
    public Instant getExpiresAt() { return expiresAt; }
    public UUID getDeviceId() { return deviceId; }

    /** Status as seen at {@code now}: a pending code past its expiry reads as EXPIRED. */
    public Status effectiveStatus(Instant now) {
        if (status == Status.PENDING && !now.isBefore(expiresAt)) {
            return Status.EXPIRED;
        }
        return status;
    }

    /** @return true when this failure locked the code. */
    public boolean recordFailure(int maxAttempts) {
        failedAttempts++;
        if (failedAttempts >= maxAttempts && status == Status.PENDING) {
            status = Status.LOCKED;
            return true;
        }
        return false;
    }

    public void confirm(UUID userId, UUID deviceId, Instant now) {
        this.status = Status.CONFIRMED;
        this.confirmedBy = userId;
        this.deviceId = deviceId;
        this.confirmedAt = now;
    }
}
