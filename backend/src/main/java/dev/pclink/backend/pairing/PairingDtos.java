package dev.pclink.backend.pairing;

import dev.pclink.backend.device.Permission;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

public final class PairingDtos {
    private PairingDtos() {
    }

    public record DeviceInfo(
            @NotBlank @Size(max = 255) String hostname,
            @Size(max = 255) String osVersion,
            @Size(max = 255) String manufacturer,
            @Size(max = 255) String model,
            @Size(max = 64) String agentVersion) {
    }

    public record CreateCodeRequest(@NotBlank @Size(max = 512) String publicKey,
                                    @NotNull @Valid DeviceInfo deviceInfo) {
    }

    public record CreateCodeResponse(UUID pairingId, String code, String pollSecret, Instant expiresAt,
                                     String fingerprint) {
    }

    public record StatusResponse(PairingCode.Status status, UUID deviceId) {
    }

    public record PreviewRequest(@NotBlank @Size(max = 32) String code) {
    }

    public record PreviewResponse(UUID pairingId, String hostname, String osVersion, String manufacturer,
                                  String model, String fingerprint, Instant expiresAt) {
    }

    public record ConfirmRequest(@NotBlank @Size(max = 32) String code,
                                 @NotBlank @Size(min = 1, max = 64) String name,
                                 @NotNull @Size(max = 16) List<Permission> permissions,
                                 Boolean unattendedAccess) {
        public boolean unattended() {
            return Boolean.TRUE.equals(unattendedAccess);
        }
    }
}
