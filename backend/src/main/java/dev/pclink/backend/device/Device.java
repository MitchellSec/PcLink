package dev.pclink.backend.device;

import dev.pclink.backend.common.BaseEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;

@Entity
@Table(name = "devices")
public class Device extends BaseEntity {
    @Column(name = "owner_id", nullable = false)
    private UUID ownerId;
    @Column(nullable = false, length = 64)
    private String name;
    @Column(nullable = false)
    private String hostname;
    @Column(name = "os_version")
    private String osVersion;
    private String manufacturer;
    private String model;
    @Column(name = "agent_version", length = 64)
    private String agentVersion;
    @Column(nullable = false, length = 64)
    private String fingerprint;
    @Column(name = "unattended_access", nullable = false)
    private boolean unattendedAccess;
    @Column(name = "mac_addresses", length = 1024)
    private String macAddresses;
    @Column(name = "tailscale_ip", length = 64)
    private String tailscaleIp;
    @Column(name = "paired_at", nullable = false)
    private Instant pairedAt;
    @Column(name = "last_seen_at")
    private Instant lastSeenAt;

    protected Device() {
    }

    public Device(UUID ownerId, String name, String hostname, String osVersion, String manufacturer, String model,
                  String agentVersion, String fingerprint, boolean unattendedAccess, Instant now) {
        this.ownerId = ownerId;
        this.name = name;
        this.hostname = hostname;
        this.osVersion = osVersion;
        this.manufacturer = manufacturer;
        this.model = model;
        this.agentVersion = agentVersion;
        this.fingerprint = fingerprint;
        this.unattendedAccess = unattendedAccess;
        this.pairedAt = now;
    }

    public UUID getOwnerId() { return ownerId; }
    public String getName() { return name; }
    public String getHostname() { return hostname; }
    public String getOsVersion() { return osVersion; }
    public String getManufacturer() { return manufacturer; }
    public String getModel() { return model; }
    public String getAgentVersion() { return agentVersion; }
    public String getFingerprint() { return fingerprint; }
    public boolean isUnattendedAccess() { return unattendedAccess; }
    public String getTailscaleIp() { return tailscaleIp; }
    public Instant getPairedAt() { return pairedAt; }
    public Instant getLastSeenAt() { return lastSeenAt; }

    public List<String> getMacAddressList() {
        if (macAddresses == null || macAddresses.isBlank()) {
            return List.of();
        }
        return Arrays.stream(macAddresses.split(",")).map(String::trim).filter(s -> !s.isEmpty()).toList();
    }

    public void rename(String name) { this.name = name; }
    public void setUnattendedAccess(boolean v) { this.unattendedAccess = v; }
    public void setLastSeenAt(Instant t) { this.lastSeenAt = t; }
    public void setMacAddresses(List<String> macs) {
        this.macAddresses = macs == null || macs.isEmpty() ? null : String.join(",", macs);
    }
    public void setTailscaleIp(String ip) { this.tailscaleIp = ip; }
    public void setAgentVersion(String v) { this.agentVersion = v; }
    public void setOsVersion(String v) { this.osVersion = v; }
}
