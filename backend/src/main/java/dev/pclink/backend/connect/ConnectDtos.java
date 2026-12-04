package dev.pclink.backend.connect;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.time.Instant;

public final class ConnectDtos {
    private ConnectDtos() {
    }

    public record CodeRequest(@NotBlank @Size(max = 32) String code) {
    }

    public record PreviewResponse(String hostname, String osVersion, String manufacturer, String model,
                                  String fingerprint, Instant expiresAt, boolean paired) {
    }

    public record ConfirmRequest(@NotBlank @Size(max = 32) String code,
                                 @Size(max = 128) String deviceName,
                                 @Size(max = 16) String platform,
                                 @Size(max = 16) String locale) {
    }

    public record LinkCodeResponse(String code, Instant expiresAt) {
    }
}
