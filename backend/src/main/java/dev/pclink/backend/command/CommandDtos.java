package dev.pclink.backend.command;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import tools.jackson.databind.JsonNode;

public final class CommandDtos {
    private CommandDtos() {
    }

    public record CreateCommand(
            @NotBlank String type,
            Map<String, Object> params,
            @NotBlank @Pattern(regexp = "^[A-Za-z0-9_-]{16,64}$") String nonce) {
    }

    public record CommandDto(UUID id, UUID deviceId, String type, JsonNode params, String status, JsonNode result,
                             String error, Instant createdAt, Instant expiresAt, Instant completedAt) {
    }
}
