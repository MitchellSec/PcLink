package dev.pclink.backend.device;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

public final class DeviceDtos {
    private DeviceDtos() {
    }

    public record DeviceDto(UUID id, String name, String hostname, String osVersion, String manufacturer,
                            String model, String agentVersion, String fingerprint, boolean online,
                            Instant lastSeenAt, Instant pairedAt, List<Permission> permissions,
                            boolean unattendedAccess, List<String> macAddresses, String tailscaleIp,
                            boolean paused, boolean locked, List<String> addresses,
                            dev.pclink.backend.ws.DeviceFacts.Tailscale tailscale) {
    }

    public record RenameRequest(@NotBlank @Size(min = 1, max = 64) String name) {
    }

    public record PermissionsRequest(@NotNull @Size(max = 16) List<Permission> permissions,
                                     Boolean unattendedAccess) {
        public boolean unattended() {
            return Boolean.TRUE.equals(unattendedAccess);
        }
    }

    public record ChallengeRequest(@NotNull UUID deviceId) {
    }

    public record ChallengeResponse(String challenge, Instant expiresAt) {
    }

    public record TokenRequest(@NotNull UUID deviceId, @NotBlank @Size(max = 128) String challenge,
                               @NotBlank @Size(max = 256) String signature) {
    }

    public record TokenResponse(String accessToken, Instant expiresAt) {
    }
}
