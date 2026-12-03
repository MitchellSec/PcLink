package dev.pclink.backend.device;

import dev.pclink.backend.common.BaseEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

/** ECDSA P-256 public key (base64 SPKI DER) of a paired PC. */
@Entity
@Table(name = "device_credentials")
public class DeviceCredential extends BaseEntity {
    @Column(name = "device_id", nullable = false)
    private UUID deviceId;
    @Column(name = "public_key", nullable = false, length = 512)
    private String publicKey;
    @Column(nullable = false, length = 64)
    private String fingerprint;
    @Column(name = "created_at", nullable = false)
    private Instant createdAt;
    @Column(name = "revoked_at")
    private Instant revokedAt;

    protected DeviceCredential() {
    }

    public DeviceCredential(UUID deviceId, String publicKey, String fingerprint, Instant now) {
        this.deviceId = deviceId;
        this.publicKey = publicKey;
        this.fingerprint = fingerprint;
        this.createdAt = now;
    }

    public UUID getDeviceId() { return deviceId; }
    public String getPublicKey() { return publicKey; }
    public String getFingerprint() { return fingerprint; }
    public Instant getRevokedAt() { return revokedAt; }

    public void revoke(Instant now) {
        if (revokedAt == null) {
            revokedAt = now;
        }
    }
}
