package dev.pclink.backend.auth;

import dev.pclink.backend.user.UserDto;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.UUID;

public final class AuthDtos {
    private AuthDtos() {
    }

    public static final String LOCALE_REGEX = "^[a-z]{2,3}(-[A-Za-z0-9]{2,8})?$";

    public record RegisterRequest(
            @NotBlank @Email @Size(max = 320) String email,
            @NotBlank @Size(min = 10, max = 128) String password,
            @NotBlank @Size(min = 1, max = 64) String displayName,
            @Pattern(regexp = LOCALE_REGEX, message = "must be a language tag like en or pt-BR") String locale) {
    }

    public record RegisterResponse(UUID userId) {
    }

    public record TokenRequest(@NotBlank @Size(max = 256) String token) {
    }

    public record EmailRequest(@NotBlank @Email @Size(max = 320) String email) {
    }

    public record LoginRequest(
            @NotBlank @Size(max = 320) String email,
            @NotBlank @Size(max = 128) String password,
            @Size(max = 128) String deviceName,
            @Size(max = 32) String platform) {
    }

    public record RefreshRequest(@NotBlank @Size(max = 256) String refreshToken) {
    }

    public record LogoutRequest(@Size(max = 256) String refreshToken) {
    }

    public record ResetPasswordRequest(@NotBlank @Size(max = 256) String token,
                                       @NotBlank @Size(min = 10, max = 128) String newPassword) {
    }

    public record TokenPair(String accessToken, Instant accessTokenExpiresAt, String refreshToken,
                            Instant refreshTokenExpiresAt, UUID sessionId, UserDto user) {
    }
}
